package com.kachat.app.services.covenants

import kotlinx.coroutines.flow.MutableStateFlow

/** Gift Requests asked for (a request's notification or bell row) before Wallet was there to open it (iOS b4ca4a7b
 *  `GiftRequestRoute`). The shell shows Wallet; Wallet opens Gift Requests and sets this back to false. */
object GiftRequestRoute {
    val pending = MutableStateFlow(false)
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
