package com.kachat.app.services

import com.kachat.app.services.kachatnames.KachatNames
import com.kachat.app.services.quantumsafe.QuantumSafeCipher

/** When a gift request push nothing can check may ring (iOS 75f61141 NotificationService, audit 2026-12-20 M6). Pure. */
internal object GiftRequestPushRules {
    const val RANG_AT = "gift_request_box_rang_at_v1"
    private const val EVERY_MS = 30 * 60_000L

    private val prefix: ByteArray = "kchat:1:giftask:".toByteArray(Charsets.UTF_8) + QuantumSafeCipher.MAGIC + byteArrayOf(4)
    private val prefixHex = KachatNames.hex(prefix)

    /** A version 2 pot's sealed note. */
    fun isBox(payloadHex: String?): Boolean = payloadHex?.lowercase()?.startsWith(prefixHex) == true

    /** The prefix, the signed note's JSON (at least about 150 bytes) and the box's 1,156 bytes, at most version 2's 1,900. */
    fun isPlausible(payloadHex: String?): Boolean =
        payloadHex != null && payloadHex.length % 2 == 0 && payloadHex.length / 2 in (16 + 150 + 1_156)..1_900

    fun mayRing(payloadHex: String?, rangAt: Long, now: Long): Boolean =
        isPlausible(payloadHex) && (now - rangAt >= EVERY_MS || rangAt > now)
}
