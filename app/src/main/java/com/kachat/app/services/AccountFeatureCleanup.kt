package com.kachat.app.services

import android.content.Context
import android.util.Log
import com.kachat.app.services.database.KaChatDatabase
import com.kachat.app.util.KaspaNetwork
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What Delete Account also removes for the features KaChat took back from KaPost, KaPay and KaPlay
 * (iOS 148a5331 `WalletManager.removeLocalData`): KaPost's drafts, unseen activity, follows, mutes,
 * blocks, tips from, held posts, bookmarks and scheduled posts; the account's Public Chats rooms,
 * hidden senders and unsent rows (the rooms' messages too when no account is left); its bot
 * games' records; the arena's rows still waiting for the chain; and what Trestly's code kept for
 * its key. Since iOS 428a797b (audit 2026-11-21 #9) every ported store too: Cold Storage,
 * Portfolio, KaPost's watched authors and last-seen mark, the rooms' read marks, and .kachat's
 * claims in progress, profile copy, market addresses, notifier record and owned-name caches.
 *
 * Called by `WalletViewModel.wipeDeletedAccountData` for each of the account's addresses, after
 * the account's record is marked for wiping, so a wipe the app is closed in the middle of is
 * finished on the next launch. Every step is on its own: one that fails is logged, the rest go on.
 * Everything is reached through [dagger.Lazy], so nothing here is built until an account goes.
 */
@Singleton
class AccountFeatureCleanup @Inject constructor(
    @ApplicationContext private val context: Context,
    private val walletManager: WalletManager,
    private val database: KaChatDatabase,
    private val kaPostsAccountCleanup: dagger.Lazy<KaPostsAccountCleanup>,
    private val broadcastRepository: dagger.Lazy<com.kachat.app.repository.BroadcastRepository>,
    private val chessBotProgress: dagger.Lazy<com.kachat.app.services.chess.ChessBotProgress>,
    private val kusdtStoreRelay: dagger.Lazy<com.kachat.app.services.tokens.KusdtStoreRelay>,
    // Every ported store goes too (iOS 428a797b `removeLocalData`, audit 2026-11-21 #9).
    private val coldStorageManager: dagger.Lazy<ColdStorageManager>,
    private val multisigManager: dagger.Lazy<MultisigManager>,
    private val kaspaGiftManager: dagger.Lazy<com.kachat.app.services.covenants.KaspaGiftManager>,
    private val waitingPeriodManager: dagger.Lazy<com.kachat.app.services.covenants.WaitingPeriodManager>,
    // Invites (iOS 7e0a520b `InviteManager.madeKey` ... `lookedKey`)
    private val inviteManager: dagger.Lazy<com.kachat.app.services.invites.InviteManager>,
    // Gift Requests (iOS b4ca4a7b `GiftRequestManager.key`, `potKey`, `GiftRequestAsker.pending`)
    private val giftRequestManager: dagger.Lazy<com.kachat.app.services.covenants.GiftRequestManager>,
    private val giftRequestAsker: dagger.Lazy<com.kachat.app.services.covenants.GiftRequestAsker>,
    // which chat rows were gift requests (`kachat_gift_request_rows_v1_<wallet>`, audit 2026-12-07 L5)
    private val giftRequestChat: dagger.Lazy<com.kachat.app.services.covenants.GiftRequestChat>,
    private val portfolioLedgerStore: dagger.Lazy<PortfolioLedgerStore>,
    private val kaPostsNotificationPoller: dagger.Lazy<KaPostsNotificationPoller>,
    // KaPlay's arcade (iOS 518fdc8c `ArcadeProgress.removeAll(forAddress:)`).
    private val arcadeProgress: dagger.Lazy<com.kachat.app.services.arcade.ArcadeProgress>,
    private val shareShortcuts: dagger.Lazy<ShareShortcutsManager>,
    // each room's own indexer, per account (iOS bf7867f7 `removeIndexerOverrides(forWallet:)`, audit 2026-12-07 L3)
    private val publicChatSettings: dagger.Lazy<com.kachat.app.services.publicchats.PublicChatSettings>,
    private val slowSends: dagger.Lazy<SlowSends>,
    private val unreadReactions: dagger.Lazy<UnreadReactions>,
) {
    /**
     * [variant] is one of the deleted account's addresses (any network's form). [allDeleted] is
     * every address being deleted with it, to tell whether any other account is left.
     */
    suspend fun removeAccount(variant: String, allDeleted: Collection<String>) {
        step("KaPost") { kaPostsAccountCleanup.get().removeAccount(variant) }
        // the Diagnostics records: crash reports and any export left behind (iOS 1c54aa68 `CrashCapture.removeAll`,
        // audit 2026-12-10-4 L3)
        step("Diagnostics") { CrashRecorder.removeAll(context) }
        // who it wrote to, as the share sheet suggests them (iOS 7d1617b9, audit 2026-12-04 L23)
        step("share targets") { shareShortcuts.get().forgetAccount(variant) }
        // its bot games' records and stamped wins (both networks' addresses, any case)
        step("chess bot records") { chessBotProgress.get().removeAll(variant) }
        // its arcade scores, stamped and waiting (Snake, 2048, Blocks; iOS 518fdc8c WalletManager)
        step("arcade records") { arcadeProgress.get().removeAll(variant) }
        // reactions to its messages it hadn't looked at (iOS 5455cd09 `UnreadReactions.key`)
        step("unread reactions") { unreadReactions.get().removeAll(variant) }
        // which bots it had in Chats (iOS 1e5ef6ca `AddedBots`)
        step("added bots") { AddedBots.forget(context, variant) }
        // Public Chats (iOS `PublicChatStore.destroyLocalStore`): the rooms it joined, the senders
        // it hid, the rows it never got out; then rows of rooms no account is in any more.
        step("public chat rooms") {
            val dao = database.broadcastDao()
            dao.deleteChannelsForWallet(variant)
            dao.deleteHiddenSendersForWallet(variant)
            dao.deleteUnsentMessagesFrom(variant)
            dao.deleteMessagesOfUnjoinedChannels()
            val othersLeft = walletManager.getAllAccounts().any { account ->
                allDeleted.none { KaspaNetwork.isSameAccount(it, account.address) }
            }
            if (!othersLeft) {
                dao.deleteAllMessages()
                broadcastRepository.get().resetAfterRoomWipe()
            }
        }
        // The arena's rows it sent and is still waiting to see on chain (iOS
        // `publicChatLocalStampSentAt.<address>`, filed under the lowercased address too).
        step("arena stamps") {
            context.getSharedPreferences(LOCAL_STAMPS_PREFS, Context.MODE_PRIVATE).edit()
                .remove("$LOCAL_STAMPS_KEY.$variant")
                .remove("$LOCAL_STAMPS_KEY.${variant.lowercase()}")
                .apply()
        }
        // Trestly's stored data for the account's key (iOS `TokenWallet.forgetLocalData` ->
        // `KusdtStoreRelay.forget`).
        step("Trestly store") {
            com.kachat.app.services.tokens.Kusdt.schnorrOwner(variant)?.let {
                kusdtStoreRelay.get().forget(com.kachat.app.services.tokens.Kusdt.hex(it))
            }
        }
        // From KaPay (iOS 428a797b `removeLocalData`, audit #9): Cold Storage (kpubs, labels,
        // hidden addresses, snapshots) and Portfolio (portfolios, rows, fees). Importing the same
        // seed no longer brings them back.
        step("Cold Storage") { coldStorageManager.get().removeAllData(variant) }
        // KasSigner multisig wallets, the spends waiting and the keys it shared (iOS 345a03c3
        // `MultisigManager.removeAllData`)
        step("Multisig") { multisigManager.get().removeAllData(variant) }
        // Kaspa Gifts and Covenants: what's saved, and nothing kept in memory to be written back (iOS
        // bbb15042, audit 2026-12-04 M23, L20). The words bring both back, as they do the account.
        step("Kaspa Gifts") { kaspaGiftManager.get().removeAllData(variant) }
        step("Covenants") { waitingPeriodManager.get().removeAllData(variant) }
        // Inheritance Vaults, their reminders with them (iOS 0c5a227d `InheritanceManager.removeAllData`)
        step("Inheritance Vaults") { com.kachat.app.services.covenants.InheritanceManager.removeAllData(context, variant) }
        // payments still waiting and the coins sends held (iOS 47463893 `SlowSends.key`, `spentOutpointsKey`)
        step("slow sends") { slowSends.get().removeAllData(variant) }
        step("Invites") { inviteManager.get().removeAllData(variant) }
        // its requests and pot, and a request of its own still waiting its turn (iOS b4ca4a7b WalletManager)
        step("Gift Requests") {
            giftRequestManager.get().removeAllData(variant)
            giftRequestAsker.get().removeAllData(variant)
        }
        // which of its chats' rows were requests, and why asked ones couldn't go: the same words again find their requests
        // again (iOS bf7867f7 `removeLocalData`, audit 2026-12-07 M4; Android's L5)
        step("gift request rows") { giftRequestChat.get().removeAllData(variant) }
        // the push handler's list of gift and invite links (iOS b4ca4a7b `GiftLinkWatch.forget`, audit 2026-12-05-2 L11):
        // its own only, while another account is left (audit 2026-12-07 L12); the take-backs stay (iOS 65001a63)
        step("gift links") {
            val othersLeft = walletManager.getAllAccounts().any { account ->
                allDeleted.none { KaspaNetwork.isSameAccount(it, account.address) }
            }
            val active = walletManager.activeAddressFlow.value
            val wasActive = active != null && KaspaNetwork.isSameAccount(variant, active)
            com.kachat.app.services.covenants.GiftLinkWatch.forget(context, variant, everyone = !othersLeft, wasActive = wasActive)
        }
        step("Portfolio") { portfolioLedgerStore.get().removeAllData(variant) }
        // its rooms' own indexers, both networks (iOS bf7867f7, audit 2026-12-07 L3)
        step("room indexers") { publicChatSettings.get().removeIndexerOverrides(variant) }
        // KaPost: whose posts ring (`KaPostsWatchStore`) and the last notification already
        // surfaced (iOS `kachat_kaposts_watch_`, `kaposts_notifications_last_seen_`).
        step("KaPost watch and seen") {
            context.getSharedPreferences(KAPOSTS_WATCH_PREFS, Context.MODE_PRIVATE).edit()
                .remove("kachat_kaposts_watch_${variant.lowercase()}")
                .remove("kachat_kaposts_watch_$variant")
                .apply()
            kaPostsNotificationPoller.get().removeAllData(variant)
        }
        // Public rooms: read marks, rooms marked unread, hidden curated rooms, default bells (iOS
        // `kachat_broadcast_*_<address>`, filed under the lowercased address here too).
        step("public room marks") {
            val lowered = variant.lowercase()
            context.getSharedPreferences(ROOM_READ_STATE_PREFS, Context.MODE_PRIVATE).edit()
                .remove("last_read_$lowered")
                .remove("manual_unread_$lowered")
                .remove("hidden_curated_$lowered")
                // since when a switched-off indexer room has been missing (iOS 961fc05a)
                .remove("hidden_missing_$lowered")
                // this build's one-time silencing of the rooms (iOS ef760cfa)
                .remove("rooms_silenced_once_v1_$lowered")
                // the rooms K joined for the account (iOS 65f8a765), and since iOS 35b112ce the
                // joined rooms the indexer listed
                .remove("rooms_auto_joined_v1_$lowered")
                .remove("rooms_indexer_listed_v1_$lowered")
                // Public Chats' one-time clear of the rooms K had added (iOS 824a30bb)
                .remove("rooms_opt_in_v1_$lowered")
                .remove("featured_notify_default_$lowered")
                // rows served late, counted unread (iOS e0ecf6ec `kachat_broadcast_late_unread_<wallet>`)
                .remove(BroadcastReadStateStore.lateUnreadKey(lowered))
                .apply()
            // the listed rooms of each custom indexer too (`rooms_indexer_listed_v1_<wallet>@host`)
            context.getSharedPreferences(ROOM_READ_STATE_PREFS, Context.MODE_PRIVATE).let { prefs ->
                val perIndexer = prefs.all.keys.filter { it.startsWith("rooms_indexer_listed_v1_$lowered@") }
                if (perIndexer.isNotEmpty()) prefs.edit().apply { perIndexer.forEach { remove(it) } }.apply()
            }
            // rooms' deletes for everyone (iOS `kachat_room_deletes_<wallet>`, RoomDeleteStore)
            context.getSharedPreferences(com.kachat.app.services.publicchats.RoomDeleteStore.PREFS, Context.MODE_PRIVATE).edit()
                .remove("kachat_room_deletes_v2_$lowered")
                .apply()
            // the address each website in K's browser last connected (iOS 48f5c357
            // `kachat_site_connections_<wallet>`, KaChatSiteWallet)
            context.getSharedPreferences(KaChatSiteWallet.PREFS_NAME, Context.MODE_PRIVATE).edit()
                .remove(KaChatSiteWallet.pickKey(lowered))
                .apply()
        }
        // .kachat (iOS 428a797b `KachatNamesActions.removeAllLocalData`): claims in progress
        // (`pending-<wallet>.json`), the own-profile copy, the market's addresses, the names
        // notifier's record, the expired-names banner's dismissal and the owned-names caches of
        // the wallet and its spending addresses, on both networks.
        step(".kachat") { removeKachatLocalData(variant, walletManager.cachedSpendingAddresses(variant)) }
        // The pushes that reached the phone and the .kachat names a KaPost push is named by (iOS
        // 2026-11-22 `clearAllSharedData`: `push_arrivals_v1`, `shared_identity_names`).
        step("push arrivals and known names") {
            PushArrivalRecord.clear(context)
            RungPaymentNotices.clear(context)
            KnownKachatNames.clear(context)
            // the request senders Who Can Message You? silenced (iOS `chat_hidden_request_addresses`)
            HiddenRequestSenders.clear(context)
        }
        // Which chat payments were KaPost tips (iOS 2026-11-22 `KaPostTipLedger.clear`).
        // Shared by every account on the phone, so only with the last of them (iOS f5def5c8, audit
        // 2026-12-05 L22).
        step("KaPost tips") {
            val othersLeft = walletManager.getAllAccounts().any { account ->
                allDeleted.none { KaspaNetwork.isSameAccount(it, account.address) }
            }
            if (!othersLeft) KaPostTipLedger.clear(context)
        }
        // Swap: its history (ChangeNOW ids, payout addresses) and the accepted agreements, both
        // filed under the lowercased address (iOS 518fdc8c `SwapService.removeAllData`, audit
        // 2026-11-24 #5).
        step("Swap") { SwapService.removeAllData(context, variant) }
        // Buy Kaspa with Debit Card's order being followed (iOS bc0e6ba9 `CardBuyTracker.storagePrefix`)
        step("card buy") {
            context.getSharedPreferences(com.kachat.app.services.tokens.CardBuyTracker.PREFS_NAME, Context.MODE_PRIVATE).edit()
                .remove(com.kachat.app.services.tokens.CardBuyTracker.STORAGE_PREFIX + variant.lowercase())
                .apply()
        }
    }

    /** iOS 428a797b `KachatNamesActions.removeAllLocalData(forWallet:addresses:)`, in this app's
     *  file and key formats. Commit salts and reminders have their own removers (WalletManager). */
    private fun removeKachatLocalData(wallet: String, addresses: List<String>) {
        val lowered = wallet.lowercase()
        if (lowered.isEmpty()) return
        val market = context.getSharedPreferences(KACHAT_MARKET_PREFS, Context.MODE_PRIVATE)
        val marketKeys = listOf("kachat_market_addresses.$wallet", "kachat_market_addresses.$lowered")
        val marketAddresses = marketKeys.flatMap { key ->
            runCatching {
                market.getString(key, null)?.let { com.google.gson.JsonParser.parseString(it).asJsonArray.map { e -> e.asString } }
            }.getOrNull().orEmpty()
        }
        market.edit().apply { marketKeys.forEach { remove(it) } }.apply()
        context.getSharedPreferences(KACHAT_NOTIFIER_PREFS, Context.MODE_PRIVATE).edit()
            .remove("kachatNamesNotifier.$wallet").remove("kachatNamesNotifier.$lowered").apply()
        context.getSharedPreferences(KACHAT_EXPIRED_BANNER_PREFS, Context.MODE_PRIVATE).edit()
            .remove("kachatExpiredBannerDismissed.$wallet").remove("kachatExpiredBannerDismissed.$lowered")
            // whether it holds a username, for Chats' Invite (iOS 7e0a520b `KachatExpiredNamesModel.ownsKey`)
            .remove(com.kachat.app.services.kachatnames.KachatExpiredNamesModel.ownsKey(wallet))
            .apply()
        val owned = context.getSharedPreferences(KACHAT_OWNED_NAMES_PREFS, Context.MODE_PRIVATE).edit()
        for (address in (listOf(lowered) + (addresses + marketAddresses).map { it.lowercase() }).distinct()) {
            for (network in listOf("mainnet", "testnet")) owned.remove("kachat_owned_names_${network}_$address")
        }
        owned.apply()
        val suffix = com.kachat.app.services.kachatnames.KachatNamesRegistry.walletSuffix(lowered)
        for (network in listOf("mainnet", "testnet-10")) {
            val dir = java.io.File(java.io.File(context.filesDir, "KachatNames"), network)
            // the claims file set aside when unreadable goes too (iOS 1c54aa68)
            for (name in listOf("pending-$suffix.json", "pending-$suffix.json.unreadable", "profile-$suffix.json")) {
                runCatching { java.io.File(dir, name).delete() }
            }
        }
    }

    private suspend fun step(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "$what not removed for a deleted account", e)
        }
    }

    private companion object {
        const val TAG = "AccountFeatureCleanup"
        // BroadcastRepository's arena stamps (its LOCAL_STAMPS_PREFS / LOCAL_STAMPS_KEY).
        const val LOCAL_STAMPS_PREFS = "broadcast_local_stamps"
        const val LOCAL_STAMPS_KEY = "publicChatLocalStampSentAt"
        // BroadcastReadStateStore's file.
        const val ROOM_READ_STATE_PREFS = "kachat_broadcast_read_state"
        // KaPostsWatchStore's file.
        const val KAPOSTS_WATCH_PREFS = "kaposts_watch"
        // .kachat's files: KachatNamesActions' market addresses, KachatNamesNotifier's record,
        // the expired-names banner's dismissal, KachatOwnedNamesCache.
        const val KACHAT_MARKET_PREFS = "kachat_market_addresses"
        const val KACHAT_NOTIFIER_PREFS = "kachat_names_notifier"
        const val KACHAT_EXPIRED_BANNER_PREFS = "kachat_expired_banner"
        const val KACHAT_OWNED_NAMES_PREFS = "kachat_owned_names"
    }
}
