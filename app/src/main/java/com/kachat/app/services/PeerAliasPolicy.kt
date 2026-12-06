package com.kachat.app.services

/**
 * Which handshake/peer aliases are kept (audit 2026-12-05 M3). Every alias kept is queried on
 * every sync, so a stranger sending many handshakes - or one with a multi-KB alias - must not be
 * able to grow that set or the indexer URLs without limit.
 *
 * K and Kasia write 6 random bytes as 12 hex characters (KasiaCipher.deriveDeterministicAlias, the
 * legacy WalletService.generateAlias, Kasia web, iOS). As the iPhone now checks it (iOS f5def5c8
 * `isPlausibleConversationAlias`): up to 32 letters, digits, '-' or '_', so nothing long or odd is
 * planted and then sent to the indexer on every sync.
 */
internal object PeerAliasPolicy {
    /** Kept per chat, accepted or not (iOS f5def5c8 `maxIncomingAliasesPerConversation`). Real
     *  contacts have one or two (a reinstall makes a new one). */
    const val MAX_PER_CHAT = 16

    private val FORMAT = Regex("^[0-9A-Za-z_-]{1,32}$")

    fun isValid(alias: String?): Boolean = alias != null && FORMAT.matches(alias)

    /**
     * The aliases to keep, oldest first: [legacy] (an older store with no order, taken as oldest,
     * in a fixed order) then [ordered] (oldest first). Anything not in the real format is dropped,
     * a repeat keeps its newest place, and only the newest [max] stay.
     */
    fun heal(legacy: Collection<String>, ordered: List<String>, max: Int): List<String> {
        val newestFirst = LinkedHashSet<String>()
        for (alias in (legacy.sorted() + ordered).asReversed()) {
            if (isValid(alias)) newestFirst.add(alias)
        }
        return newestFirst.toList().asReversed().takeLast(max.coerceAtLeast(0))
    }
}
