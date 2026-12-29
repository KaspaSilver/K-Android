package com.kachat.app.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kachat.app.repository.AppSettingsRepository
import com.kachat.app.repository.KaPostsTipAsset
import com.kachat.app.repository.KasPriceRepository
import com.kachat.app.services.WalletManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Posts' own settings (Settings > Chats & Posts: Tip In, the instant tip, Tips From, cool down, who's
 * muted or blocked; Settings > Notifications: which activity notifies) and the few wallet reads its tip needs. KaPost kept these on its
 * SettingsViewModel and WalletViewModel; here they are KaPost's own, so KaChat's stay as they are.
 */
@HiltViewModel
class KaPostsSettingsViewModel @Inject constructor(
    private val settings: AppSettingsRepository,
    private val walletManager: WalletManager,
    private val priceRepository: KasPriceRepository,
    private val chatRepository: com.kachat.app.repository.ChatRepository,
) : ViewModel() {

    /** The KaPost indexer the app runs on (KaChat's own indexer): null while it loads, blank on
     *  testnet, where KaPost is off (iOS `KaPostsUnavailableView`). */
    val kapostIndexerUrl: StateFlow<String?> =
        settings.kapostIndexerUrl.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val kaPostsNotifyLikes = settings.kaPostsNotifyLikes
    val kaPostsNotifyReposts = settings.kaPostsNotifyReposts
    val kaPostsNotifyFollows = settings.kaPostsNotifyFollows
    val kaPostsNotifyDislikes = settings.kaPostsNotifyDislikes
    val kaPostsNotifyComments = settings.kaPostsNotifyComments
    val kaPostsNotifyMentions = settings.kaPostsNotifyMentions

    val kaPostsDefaultTipSompi: StateFlow<Long?> =
        settings.kaPostsDefaultTipSompi.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val kaPostsDefaultTipFiat: StateFlow<Pair<Double, String>?> =
        settings.kaPostsDefaultTipFiat.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val kaPostsCooldownEnabled: StateFlow<Boolean> =
        settings.kaPostsCooldownEnabled.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Tip In as it applies: the choice, or Kaspa while an instant tip is set (iOS `kaPostsTipAssetInUse`). */
    val kaPostsTipAssetInUse: StateFlow<KaPostsTipAsset> = combine(
        settings.kaPostsTipAsset, settings.kaPostsDefaultTipSompi, settings.kaPostsDefaultTipFiat,
    ) { asset, sompi, fiat -> KaPostsTipAsset.inUse(asset, sompi, fiat) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, KaPostsTipAsset.ASK)

    /** How many accounts are muted and blocked in Posts, for Settings > Chats & Posts' two rows (iOS
     *  a512e744 `PostsSettingsSections`): read here so the page doesn't start a whole Posts view model. */
    val kaPostsMutedCount: StateFlow<Int> = moderationCount(settings::kapostsMuted)
    /** The rejected of private chats among them: one list (iOS 38e3570e `blockedAddresses`, audit 2026-12-28 M2). */
    val kaPostsBlockedCount: StateFlow<Int> = chatRepository.chatRequestStateFlow().map { it.blocked.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun moderationCount(read: (String) -> Flow<Set<String>>): StateFlow<Int> =
        walletManager.activeAddressFlow
            .flatMapLatest { address ->
                if (address == null) flowOf(0) else {
                    settings.migrateLegacyKapostsModeration(address, singleAccount = walletManager.getAllAccounts().size <= 1)
                    read(address).map { it.size }
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    suspend fun loadKaPostsTipAssetInUse(): KaPostsTipAsset = KaPostsTipAsset.inUse(
        settings.kaPostsTipAsset.first(),
        settings.kaPostsDefaultTipSompi.first(),
        settings.kaPostsDefaultTipFiat.first(),
    )

    /** Tip In; anything but Kaspa turns the instant tip off. */
    fun setKaPostsTipAsset(asset: KaPostsTipAsset) = viewModelScope.launch {
        settings.setKaPostsTipAsset(asset)
        if (asset != KaPostsTipAsset.KASPA) settings.setKaPostsDefaultTipSompi(null)
    }

    fun setKaPostsNotifyLikes(value: Boolean) = viewModelScope.launch { settings.setKaPostsNotifyLikes(value) }
    fun setKaPostsNotifyReposts(value: Boolean) = viewModelScope.launch { settings.setKaPostsNotifyReposts(value) }
    fun setKaPostsNotifyFollows(value: Boolean) = viewModelScope.launch { settings.setKaPostsNotifyFollows(value) }
    fun setKaPostsNotifyDislikes(value: Boolean) = viewModelScope.launch { settings.setKaPostsNotifyDislikes(value) }
    fun setKaPostsNotifyComments(value: Boolean) = viewModelScope.launch { settings.setKaPostsNotifyComments(value) }
    fun setKaPostsNotifyMentions(value: Boolean) = viewModelScope.launch { settings.setKaPostsNotifyMentions(value) }
    fun setKaPostsDefaultTipSompi(value: Long?) = viewModelScope.launch { settings.setKaPostsDefaultTipSompi(value) }

    /** The instant tip switched off: Tip In kept on Kaspa when it read Kaspa ([shownAsset]) with nothing saved (iOS
     *  7612c310, audit 2026-12-08-6 L35). */
    fun turnOffInstantTip(shownAsset: KaPostsTipAsset) = viewModelScope.launch {
        KaPostsTipAsset.keptAfterInstantTipOff(settings.kaPostsTipAsset.first(), shownAsset)?.let { settings.setKaPostsTipAsset(it) }
        settings.setKaPostsDefaultTipSompi(null)
    }
    fun setKaPostsDefaultTipFiat(amount: Double, currency: String) = viewModelScope.launch { settings.setKaPostsDefaultTipFiat(amount, currency) }
    fun setKaPostsCooldownEnabled(value: Boolean) = viewModelScope.launch { settings.setKaPostsCooldownEnabled(value) }

    // MARK: - Tips From (per account, iOS ee5ec98 `KaPostsTipSourceStore`)

    /** The active account's Tips From: a spending index, or null for the chatting address. */
    suspend fun kaPostsTipSourceIndex(): Int? {
        val account = walletManager.getActiveAccount()?.address ?: return null
        return settings.kaPostsTipSourceIndex(account).first()
    }

    /** [walletAddress]'s Tips From, for the Settings row. */
    fun kaPostsTipSourceFlow(walletAddress: String?): Flow<Int?> =
        if (walletAddress == null) flowOf(null) else settings.kaPostsTipSourceIndex(walletAddress)

    fun setKaPostsTipSourceIndex(index: Int?) {
        val account = walletManager.getActiveAccount()?.address ?: return
        viewModelScope.launch { settings.setKaPostsTipSourceIndex(account, index) }
    }

    /** Whether [index] is one of the active account's revealed spending slots: Tips From reads as
     *  not available otherwise, never quietly as the chatting address (iOS `SendSource.defaultTip`). */
    fun isRevealedSpendingIndex(index: Int): Boolean {
        if (index < 0) return false
        val account = walletManager.getActiveAccount() ?: return false
        return if (WalletManager.isQuantumIndex(index)) {
            index - WalletManager.QUANTUM_INDEX_BASE <= WalletManager.maxQuantumIndex(account)
        } else {
            index <= WalletManager.legacyMaxSpendingIndex(account)
        }
    }

    // MARK: - KAS price in a currency (iOS `KasPriceModel.freshPrice(in:)`)

    /** The last price known in [currencyCode], however old. */
    fun priceIn(currencyCode: String): Double? = priceRepository.readPersisted(currencyCode)?.price

    /** A price fetched in the last [maxAgeMillis] only: what a tip sends without asking can't rest
     *  on a price days old. Otherwise a fetch starts, so a moment later there is one. */
    fun freshPriceIn(currencyCode: String, maxAgeMillis: Long = 10 * 60 * 1000L): Double? {
        savedFreshPrice(currencyCode, maxAgeMillis)?.let { return it }
        priceRepository.fetchShared(currencyCode)
        return null
    }

    /** [freshPriceIn], waiting for the fetch it starts when there's no recent price: for a tip
     *  that sends without asking, so the first one in a new currency doesn't fail (iOS audit
     *  2026-11-29 `loadFreshPrice(in:)`). */
    suspend fun loadFreshPriceIn(currencyCode: String, maxAgeMillis: Long = 10 * 60 * 1000L): Double? {
        savedFreshPrice(currencyCode, maxAgeMillis)?.let { return it }
        return runCatching { priceRepository.fetchShared(currencyCode).await() }
            .getOrElse { e -> if (e is kotlinx.coroutines.CancellationException) throw e else null }
            ?.takeIf { it > 0 }
    }

    private fun savedFreshPrice(currencyCode: String, maxAgeMillis: Long): Double? {
        val saved = priceRepository.readPersisted(currencyCode) ?: return null
        return saved.price.takeIf { System.currentTimeMillis() - saved.fetchedAtMillis <= maxAgeMillis }
    }

    /** Changes whenever a price lands: a screen reading [freshPriceIn] or [priceIn] collects it
     *  to redraw then (iOS `otherCurrencyPriceRevision`). */
    val priceRevision: StateFlow<Int> = priceRepository.savedRevision

    /** The account open now, to tell whether a tip waiting on a price is still that account's. */
    fun activeAccountAddress(): String? = walletManager.getActiveAccount()?.address
}
