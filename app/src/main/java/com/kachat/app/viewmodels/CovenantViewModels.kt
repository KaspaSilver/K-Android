package com.kachat.app.viewmodels

import androidx.lifecycle.ViewModel
import com.kachat.app.services.covenants.KaspaGiftManager
import com.kachat.app.services.covenants.WaitingPeriodManager
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/** The screens' way to the Kaspa Gifts of the account signed in (iOS bbb15042 `KaspaGiftManager.shared`). */
@HiltViewModel
class KaspaGiftViewModel @Inject constructor(
    val manager: KaspaGiftManager,
    private val giftLinkWatch: dagger.Lazy<com.kachat.app.services.covenants.GiftLinkWatch>,
) : ViewModel() {
    /** Who gave a gift, for its link screen (iOS 68c27b0d `KaspaGiftLinkView.giverName`): your name for them, else "@name"
     *  once confirmed on chain; null otherwise. */
    suspend fun giverName(address: String): String? = giftLinkWatch.get().giverName(address)
}

/** The screens' way to its waiting periods (iOS bbb15042 `WaitingPeriodManager.shared`). */
@HiltViewModel
class WaitingPeriodViewModel @Inject constructor(val manager: WaitingPeriodManager) : ViewModel()

/** The screens' way to the invites of the account signed in (iOS 7e0a520b `InviteManager.shared`). */
@HiltViewModel
class InviteViewModel @Inject constructor(val manager: com.kachat.app.services.invites.InviteManager) : ViewModel()

/** The screens' way to Gift Requests (iOS b4ca4a7b `GiftRequestManager.shared`, `GiftRequestAsker`): the owner's requests,
 *  asking someone, and the asked one's verified username. A request waiting its turn goes on in [viewModelScope]. */
@HiltViewModel
class GiftRequestViewModel @Inject constructor(
    val manager: com.kachat.app.services.covenants.GiftRequestManager,
    val asker: com.kachat.app.services.covenants.GiftRequestAsker,
    val names: com.kachat.app.services.kachatnames.KachatNamesRegistry,
    /** A request waiting for its turn, counted down on its message in the owner's chat (iOS 1e8a5e22
     *  `GiftRequestCountdown.shared`, cbf88b2d). */
    val countdown: com.kachat.app.services.covenants.GiftRequestCountdown,
) : ViewModel()

/** The shell's way to the gift request countdown, for the haptic as it goes out (iOS 1e8a5e22; its toast went in
 *  cbf88b2d), without building Gift Requests' own store. */
@HiltViewModel
class GiftRequestCountdownViewModel @Inject constructor(
    val countdown: com.kachat.app.services.covenants.GiftRequestCountdown,
) : ViewModel()

/** A 1:1 chat's way to its gift requests (iOS cbf88b2d `GiftRequestChat`, ChatDetailView's `giftRequests` and
 *  `giftCountdown`): which rows are requests, their answers, and your own one's countdown. */
@HiltViewModel
class GiftRequestChatViewModel @Inject constructor(
    val chat: com.kachat.app.services.covenants.GiftRequestChat,
    val manager: com.kachat.app.services.covenants.GiftRequestManager,
    val countdown: com.kachat.app.services.covenants.GiftRequestCountdown,
) : ViewModel()
