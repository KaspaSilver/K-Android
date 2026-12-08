package com.kachat.app.services.invites

import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.kachat.app.services.covenants.CovenantKeys
import com.kachat.app.services.kachatnames.KachatNamesService
import com.kachat.app.util.KaspaAddress
import java.util.Base64

// Invites (owner, 2026-12-04, INVITES.md; iOS 7e0a520b Invites.swift): whoever owns a .kachat username can give someone new
// about 0.2 KAS to start with, one a week, up to five saved. It comes out of a pot anyone can add to and nobody can take
// from. The network holds every rule (contracts/invite_pot.sil, invite_book.sil, invite_link.sil in the iPhone repository);
// no server and no indexer has a part in it.
//
// Three contracts: the pot; what a username took from it and hasn't given away yet (the book); and one invite behind a
// link. A username's own age is the only memory: taking invites spends it back to its owner, which starts the count over.
// The contracts' bytes, numbers and transactions are [InviteContracts].

/**
 * What opens an invite: a one-time key made from what the link carries after its `#`, which no browser sends, and who
 * it's from. It looks like a gift's link and opens the same page, so someone without K is told how to get it
 * (iOS 7e0a520b `InviteLink`). Never logged, saved or shown in a list, a quote or a banner.
 */
class InviteLink private constructor(
    private val secretBytes: ByteArray,
    /** The chatting address's key of whoever made it. */
    private val inviterBytes: ByteArray,
    private val claimKeyBytes: ByteArray,
    /** X-only. */
    private val keyBytes: ByteArray,
) {
    val secret: ByteArray get() = secretBytes.copyOf()
    val inviter: ByteArray get() = inviterBytes.copyOf()
    internal val claimKey: ByteArray get() = claimKeyBytes.copyOf()
    val key: ByteArray get() = keyBytes.copyOf()

    /** iOS `id` (the secret): what tells two apart. */
    val id: String get() = com.kachat.app.services.kachatnames.KachatNames.hex(secretBytes)

    val inviterAddress: String get() = KaspaAddress.encode(KachatNamesService.addressPrefix, 0x00, inviterBytes)
    val address: String? get() = KachatNamesService.p2shAddress(InviteContracts.current.linkScript(keyBytes))

    // The link: version (the network; gifts have 1 and 2), secret, inviter, in URL-safe base64

    /** The link itself, also what the QR code holds. */
    val url: String
        get() {
            val code = Base64.getUrlEncoder().withoutPadding().encodeToString(byteArrayOf(version) + secretBytes + inviterBytes)
            return "https://$HOST/gift/open#$code"
        }

    override fun equals(other: Any?): Boolean = this === other ||
        (other is InviteLink && secretBytes.contentEquals(other.secretBytes) && inviterBytes.contentEquals(other.inviterBytes))

    override fun hashCode(): Int = 31 * secretBytes.contentHashCode() + inviterBytes.contentHashCode()

    /** Never the link: it opens the invite. */
    override fun toString(): String = "InviteLink"

    companion object {
        /** iOS `KaChatInternalLink.universalLinkHost`. */
        private const val HOST = "share.kdigitalfreedom.app"
        private const val MARK = "/gift/open#"

        private val version: Byte get() = if (KachatNamesService.addressPrefix == "kaspa") 3 else 4

        /** iOS `init?(secret:inviter:)`. */
        fun of(secret: ByteArray, inviter: ByteArray): InviteLink? {
            if (secret.size != 16 || inviter.size != 32) return null
            // who it's from has a part in it: nobody can put another name on someone's link
            val claimKey = CovenantKeys.derive(secret + inviter, "kachat-invite-claim-v1", 32)
            val key = CovenantKeys.xOnly(claimKey) ?: return null
            return InviteLink(secret.copyOf(), inviter.copyOf(), claimKey, key)
        }

        /** One's own, from the words and the saved coin ("txid:index") it was made from: a coin is spent once, so no link
         *  is ever made twice, and the words find every one again in the book's own history (iOS `init?(root:coin:inviter:)`). */
        fun of(root: ByteArray, coin: String, inviter: ByteArray): InviteLink? =
            of(CovenantKeys.derive(root, "invite:link:$coin", 16), inviter)

        /** What's after the `#` (iOS `init?(code:)`). */
        fun fromCode(code: String): InviteLink? {
            if (code.length >= 100) return null
            var text = code.replace('-', '+').replace('_', '/')
            while (text.length % 4 != 0) text += "="
            val bytes = runCatching { Base64.getDecoder().decode(text) }.getOrNull() ?: return null
            if (bytes.size != 49 || bytes[0] != version) return null
            return of(secret = bytes.copyOfRange(1, 17), inviter = bytes.copyOfRange(17, 49))
        }

        /** Whether a text's gift link is an invite: the first two characters of its code hold the version. */
        fun isIn(text: String): Boolean {
            val at = text.indexOf(MARK, ignoreCase = true)
            // Audit 2026-12-05 L6: else the code of any link the card parser reads as one
            val code = (if (at >= 0) text.substring(at + MARK.length) else com.kachat.app.ui.screens.KaChatLink.giftLinkCode(text) ?: return false).take(2)
            if (code.length != 2) return false
            val first = code[0]
            val second = code[1]
            return if (first == 'A') second in "wxyz0123456789-_" else first == 'B' && second in "ABCDEFGHIJKLMNOP"
        }
    }
}

/**
 * This phone opened an invite (iOS 7e0a520b `InviteOpenedHere`). The iPhone keeps it in the Keychain, which outlives K
 * being deleted; Android has nothing that does without a server or a backup (K's are off), so here it's in K's own
 * storage and goes with K. The network can't tell who's new: this is what keeps one person from opening them all.
 */
object InviteOpenedHere {
    data class Mark(
        /** The link's address, and whose it was opened to. */
        val link: String,
        val opener: String,
        val at: Long = System.currentTimeMillis(),
        /** The chain shows it: until then someone else may have been faster, or the network dropped it. */
        val isSure: Boolean = false,
        /** Whose invite it was: their chat gets "Invited you to K." once the chain says it came (iOS 7d3fc478, audit
         *  2026-12-07-2 L2). Null for a mark from before. */
        val inviter: String? = null,
        /** That note is filed. */
        val noted: Boolean = false,
    )

    private const val PREFS = "kachat_invite_opened"
    private const val KEY = "opened"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun mark(context: Context): Mark? {
        // testnet is there to try it, again and again
        if (KachatNamesService.addressPrefix != "kaspa") return null
        val text = prefs(context).getString(KEY, null) ?: return null
        return runCatching {
            val o = JsonParser.parseString(text).asJsonObject
            Mark(
                link = o.get("link").asString, opener = o.get("opener").asString,
                at = o.get("at").asLong, isSure = o.get("isSure")?.asBoolean ?: false,
                inviter = o.get("inviter")?.takeIf { it.isJsonPrimitive }?.asString,
                noted = o.get("noted")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false,
            )
        }.getOrNull()
    }

    fun setMark(context: Context, mark: Mark?) {
        if (KachatNamesService.addressPrefix != "kaspa") return
        val editor = prefs(context).edit()
        if (mark == null) {
            editor.remove(KEY)
        } else {
            val o = JsonObject().apply {
                addProperty("link", mark.link)
                addProperty("opener", mark.opener)
                addProperty("at", mark.at)
                addProperty("isSure", mark.isSure)
                mark.inviter?.let { addProperty("inviter", it) }
                if (mark.noted) addProperty("noted", true)
            }
            editor.putString(KEY, o.toString())
        }
        editor.commit()
    }
}
