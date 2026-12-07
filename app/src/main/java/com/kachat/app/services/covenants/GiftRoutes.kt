package com.kachat.app.services.covenants

import kotlinx.coroutines.flow.MutableStateFlow

/** Gift Requests asked for (a request's notification or bell row) before Wallet was there to open it (iOS b4ca4a7b
 *  `GiftRequestRoute`). The shell shows Wallet; Wallet opens Gift Requests and sets this back to false. */
object GiftRequestRoute {
    val pending = MutableStateFlow(false)
}

/**
 * A gift request's notification tapped (iOS bf7867f7 `didReceive`, audit 2026-12-07 L11): a request is a chat now, so the pot
 * is read and the asker's chat opens, else Chats. The asker is named by K's own notification ([asker]) or found by opening
 * the push's sealed note ([payloadHex] to [pot]) with the account's key. Memory only.
 */
object GiftRequestChatRoute {
    data class Target(val asker: String?, val payloadHex: String?, val pot: String?)

    val pending = MutableStateFlow<Target?>(null)

    /** The intent extra K's own notification names the asker by. */
    const val EXTRA_ASKER = "gift_request_asker"

    /** From a tapped notification's extras (any app can send them: only well-formed values are kept). */
    fun target(asker: String?, payloadHex: String?, pot: String?): Target = Target(
        asker = asker?.trim()?.lowercase()?.takeIf { com.kachat.app.util.KaspaAddress.isValid(it) },
        payloadHex = payloadHex?.trim()?.takeIf { it.length <= GiftRequestNote.MAX_PAYLOAD_BYTES * 4 && it.all { c -> c in HEX } },
        pot = pot?.trim()?.lowercase()?.takeIf { com.kachat.app.util.KaspaAddress.isValid(it) },
    )

    private const val HEX = "0123456789abcdefABCDEF"
}

/** Kaspa Gifts asked for (a gift or invite of yours opened: its notification or bell row) before Wallet was there to open it
 *  (iOS b4ca4a7b `GiftsRoute`, audit 2026-12-05-2 M2, L8). */
object GiftsRoute {
    val pending = MutableStateFlow(false)

    /** A bell row's target that opens Kaspa Gifts (iOS `GiftLinkWatch.bellTarget`). */
    const val BELL_TARGET = "route:gifts"
}

/** An invite opened in the Welcome Guide whose Say Hi was tapped: the inviter's chat opens once the guide is done (iOS
 *  b4ca4a7b `InviteSayHi`, audit 2026-12-05-2 M14). Memory only. */
object InviteSayHi {
    @Volatile
    var pending: String? = null
}
