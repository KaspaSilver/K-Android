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
    /** [txId]: the request's transaction, read until the pot's history has it (iOS deca63f2 `waitForRequest`). */
    data class Target(val asker: String?, val payloadHex: String?, val pot: String?, val txId: String? = null)

    val pending = MutableStateFlow<Target?>(null)

    /** The intent extra K's own notification names the asker by. */
    const val EXTRA_ASKER = "gift_request_asker"

    /** From a tapped notification's extras (any app can send them: only well-formed values are kept). */
    fun target(asker: String?, payloadHex: String?, pot: String?, txId: String? = null): Target = Target(
        asker = asker?.trim()?.lowercase()?.takeIf { com.kachat.app.util.KaspaAddress.isValid(it) },
        payloadHex = payloadHex?.trim()?.takeIf { it.length <= GiftRequestNote.MAX_PAYLOAD_BYTES_V2 * 4 && it.all { c -> c in HEX } },
        pot = pot?.trim()?.lowercase()?.takeIf { com.kachat.app.util.KaspaAddress.isValid(it) },
        txId = txId?.trim()?.lowercase()?.takeIf { it.length == 64 && it.all { c -> c in HEX } },
    )

    /** The intent extra K's own notification names the request's transaction by (iOS deca63f2 `tx_id`). */
    const val EXTRA_TX = "gift_request_tx"

    private const val HEX = "0123456789abcdefABCDEF"
}

/**
 * A gift or invite of yours someone opened, tapped (its notification or bell row; iOS 46d49917, owner 2026-12-07): the chat
 * holding the opening's row, where Accept or Reject is; a gift come back, or no chat yet, still opens Kaspa Gifts. The
 * opening's transaction id.
 */
object GiftOpenedChatRoute {
    /**
     * The opening's transaction ([txId]) and, when the push's outputs said, whoever opened it ([opener]): the chat is found
     * by either, waited for up to 25 s while the reads that file its row go on (iOS 7d3fc478 `openOpenersChat`, audit
     * 2026-12-07-2 M1). At least one is set.
     */
    data class Target(
        val txId: String?,
        val opener: String? = null,
        /** An invite's opening: with no chat to open, Chats' Invites lists it, Kaspa Gifts doesn't (iOS 7d3fc478, audit
         *  2026-12-07-4 L4). */
        val isInvite: Boolean = false,
    )

    val pending = MutableStateFlow<Target?>(null)

    /** The intent extra K's own notification names the opening's transaction by. */
    const val EXTRA_TX = "gift_opened_tx"

    /** The intent extra saying what the notification is about (iOS 7d3fc478 `gift_event`, audit 2026-12-07-3 M1): [EVENT_RETURNED]
     *  (a gift come home: Kaspa Gifts at once, no opener to wait for), [EVENT_INVITE_OPENED] or [EVENT_INVITE_RETURNED] (an
     *  invite back in the shared pot: Chats' Invites, iOS 03fbc59c); absent for a gift opened. */
    const val EXTRA_EVENT = "gift_event"
    const val EVENT_RETURNED = "returned"
    const val EVENT_INVITE_OPENED = "invite_opened"
    const val EVENT_INVITE_RETURNED = "invite_returned"

    /** The intent extra naming whoever opened it, from the push's outputs (iOS 7d3fc478, audit 2026-12-07-2 M1). */
    const val EXTRA_OPENER = "gift_opened_opener"

    /** A transaction id as the chain writes one, lowercase; null for anything else (any app can send the extras). */
    fun txId(raw: String?): String? = raw?.trim()?.lowercase()?.takeIf { id -> id.length == 64 && id.all { it in HEX_LOWER } }

    /** A Kaspa address, lowercase; null for anything else (any app can send the extras). */
    fun opener(raw: String?): String? = raw?.trim()?.lowercase()?.takeIf { com.kachat.app.util.KaspaAddress.isValid(it) }

    /** The route for a tap, or null when it names nothing (Kaspa Gifts then). */
    fun target(txId: String?, opener: String?): Target? =
        if (txId == null && opener == null) null else Target(txId, opener)

    private const val HEX_LOWER = "0123456789abcdef"
}

/** Kaspa Gifts asked for (a gift or invite of yours opened: its notification or bell row) before Wallet was there to open it
 *  (iOS b4ca4a7b `GiftsRoute`, audit 2026-12-05-2 M2, L8). */
object GiftsRoute {
    val pending = MutableStateFlow(false)

    /** A bell row's target that opens Kaspa Gifts (iOS `GiftLinkWatch.bellTarget`). */
    const val BELL_TARGET = "route:gifts"
}

/** Chats' Invites asked for (an invite of yours opened, its notification or bell row, with no opener's chat to show: iOS
 *  7d3fc478 `InvitesRoute`, audit 2026-12-07-4 L4). Chats shows its Invites and sets this back to false. Cleared at sign-out
 *  ([com.kachat.app.ui.PendingRoutes]). */
object InvitesRoute {
    val pending = MutableStateFlow(false)
}

/** An invite opened in the Welcome Guide whose Say Hi was tapped: the inviter's chat opens once the guide is done (iOS
 *  b4ca4a7b `InviteSayHi`, audit 2026-12-05-2 M14). Memory only. */
object InviteSayHi {
    @Volatile
    var pending: String? = null
}
