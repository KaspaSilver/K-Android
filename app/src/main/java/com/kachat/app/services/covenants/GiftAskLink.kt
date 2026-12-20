package com.kachat.app.services.covenants

import com.kachat.app.util.KaspaAddress

/**
 * A gift request link: whose it is (iOS b4ca4a7b `GiftAskLink`). `https://share.kdigitalfreedom.app/ask/<address>`,
 * `kachat://ask/<address>`. The pot's address comes from it alone (`GiftRequestPot.fromOwnerAddress`). Make one with [of]
 * or [fromRawAddress], which lowercase the address as iOS's initializers do.
 */
data class GiftAskLink(val address: String) {
    /** The https link a share writes, the address without its `kaspa:` (iOS `url`). */
    val url: String get() = "https://${KACHAT_WEB_HOST}/ask/${address.removePrefix("kaspa:")}"

    companion object {
        private const val KACHAT_WEB_HOST = "share.kdigitalfreedom.app"

        /** iOS `init(address:)`: an address already known to be good (the signed-in account's, a saved request's). */
        fun of(address: String): GiftAskLink = GiftAskLink(address.trim().lowercase())

        /** The address in a link, checked: a valid address, at most 100 characters, on the network K runs on (another
         *  network's is re-encoded); null otherwise (iOS `init?(rawAddress:)`). */
        fun fromRawAddress(rawAddress: String): GiftAskLink? {
            val raw = rawAddress.trim()
            if (raw.length > 100) return null
            val address = runCatching { KaspaAddress.onActiveNetwork(raw) }.getOrNull() ?: return null
            return GiftAskLink(address.lowercase())
        }
    }
}

/** Gift Requests' one switch (iOS b4ca4a7b `GiftRequests`): on in every build since 2026-12-05 (owner: "we do mainnet cause
 *  we are still in TestFlight"; audit 2026-12-05-2 L24: never "Debug only"), should it ever need to come back out. */
object GiftRequests {
    const val IS_PREVIEW = true

    /** About what a request costs the pot, for "About N requests": a note of a few words is 0.0011 KAS at the network's
     *  least, a full one about 0.002. */
    const val USUAL_FEE_SOMPI = 150_000L

    /** Version 2's note is a quantum-safe box, about 1,160 bytes more: about 0.0037 KAS a request (iOS 5.6). */
    fun usualFeeSompi(version: Int): Long = if (version == 2) 375_000L else USUAL_FEE_SOMPI

    /** An address shortened for a title: six characters, "…", six, without `kaspa:`. */
    fun short(address: String): String {
        val bare = address.removePrefix("kaspa:")
        if (bare.length <= 14) return bare
        return "${bare.take(6)}…${bare.takeLast(6)}"
    }
}
