package com.kachat.app.models

/**
 * How a .kachat name is shown: always bare, "alice", never "alice.kachat" (owner, iOS 522fd9f4:
 * the ending is never shown, and the Show .kachat Endings switch is gone). Display only: typing,
 * copying and anything sent keep working with either form (the codec strips the ending).
 */
object KachatNameLabel {
    fun display(name: String): String = name

    /**
     * The bare username [name] claims to be, when it reads as one: "bob", "@bob", "bob.kachat"
     * (lowercase, as the registry writes names). Case-insensitively when it is the address's
     * identity label ([label]), so an indexer answering "Alice" is still checked. Null when it
     * isn't a username (iOS f5def5c8 `SendReviewParty.claimedUsername`).
     */
    fun claimedUsername(name: String, label: String?): String? {
        val bare = if (name.startsWith("@")) name.drop(1) else name
        val canonical = try {
            com.kachat.app.services.kachatnames.KachatNames.Codec.normalize(bare)
        } catch (_: Exception) {
            return null
        }
        if (!com.kachat.app.services.kachatnames.KachatNames.Codec.isValid(canonical)) return null
        if (bare == canonical || bare == "$canonical.kachat") return canonical
        if (label != null) {
            val normalizedLabel = try {
                com.kachat.app.services.kachatnames.KachatNames.Codec.normalize(label)
            } catch (_: Exception) {
                null
            }
            if (normalizedLabel == canonical) return canonical
        }
        return null
    }

    /**
     * What a send's Review names an address (iOS f5def5c8 `SendReviewParty.shownName`): a
     * confirmed [username] as "@name"; else [name] when it is your own [savedName] for the address,
     * or isn't a username and isn't waiting on the registry ([nameUnconfirmed]); else
     * [fallbackName]. A name that reads as a username is never shown on a claim alone.
     */
    fun reviewShownName(
        username: String?,
        name: String?,
        savedName: String?,
        nameUnconfirmed: Boolean,
        fallbackName: String?,
    ): String? {
        if (username != null) return "@" + display(username)
        val given = name?.trim()?.takeIf { it.isNotEmpty() }
        if (given != null) {
            val looksLikeUsername = given != savedName && claimedUsername(given, null) != null
            if (!nameUnconfirmed && !looksLikeUsername) return given
        }
        return fallbackName?.takeIf { it.isNotEmpty() }
    }
}
