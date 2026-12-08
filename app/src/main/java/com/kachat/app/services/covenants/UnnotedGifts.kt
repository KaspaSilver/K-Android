package com.kachat.app.services.covenants

import com.kachat.app.services.kachatnames.KachatNames

/**
 * Gifts this account opened whose note to the giver ("Sent you a gift") isn't filed yet (iOS 7d3fc478
 * `kachat_gifts_opened_unnoted_`, audit 2026-12-07-3 M8): kept from before the open's submit until [KaspaGiftManager]'s
 * read of the gift sees its spend (this account's: filed; someone else's: dropped), read again on every `run()`. A lost
 * answer, or K closed within seconds of Open, filed none before. Each entry is "recipient:sender:expiresAt" (keys in hex),
 * which makes the gift again; no key or secret. Pure.
 */
internal object UnnotedGifts {
    /** The most kept: the newest. */
    const val KEPT = 20

    /** Dropped this long past the gift's end: whatever happened, the chain has long said so. */
    const val GIVE_UP_MS: Long = 2 * 86_400_000L

    fun entry(gift: KaspaGift): String = "${KachatNames.hex(gift.recipient)}:${KachatNames.hex(gift.sender)}:${gift.expiresAt}"

    /** The gift an entry names, null for one that doesn't read. */
    fun gift(entry: String): KaspaGift? {
        val parts = entry.split(':')
        if (parts.size != 3) return null
        val recipient = runCatching { KachatNames.unhex(parts[0]) }.getOrNull() ?: return null
        val sender = runCatching { KachatNames.unhex(parts[1]) }.getOrNull() ?: return null
        val expires = parts[2].toLongOrNull() ?: return null
        return KaspaGift.of(recipient, sender, expires)
    }

    /** [list] with [entry], once, the newest [KEPT]. */
    fun adding(list: List<String>, entry: String): List<String> = if (entry in list) list else (list + entry).takeLast(KEPT)

    /** Whether the gift ending at [expiresAt] is past waiting for at [nowMs]. */
    fun givenUp(expiresAt: Long, nowMs: Long): Boolean = expiresAt < nowMs - GIVE_UP_MS
}
