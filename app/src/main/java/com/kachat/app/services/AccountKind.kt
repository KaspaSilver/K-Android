package com.kachat.app.services

import android.content.Context
import androidx.annotation.StringRes
import com.kachat.app.R
import com.kachat.app.util.KaspaNetwork
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What kind of account this phone has (iOS 5.6 `AccountKind`, owner 2026-12-16), picked when it's made or imported and
 * changed in Settings > Appearance (iOS 5.7, owner 2026-12-31). The words say nothing of it: the same ones imported again
 * can be another kind.
 */
enum class AccountKind {
    /** Everything: chats, posts, rooms, games, the whole wallet. Shown as All Features. */
    SOCIAL,

    /** Chats alone (iOS 5.7 `chatOnly`, owner 2026-12-31): private, group and public chats and bots, on one Chatting
     *  Address, with Kaspa and Kaspa Gifts to send. No Posts, Arcade, Websites, Wallet tab, kUSDT, other addresses or
     *  notifications screen. */
    CHAT_ONLY,

    /** The wallet alone: its own dock ([com.kachat.app.ui.AppTab.WALLET_ONLY_DOCK]), no Chatting Address, nothing
     *  social read, shown or pushed. */
    WALLET_ONLY;

    /** Its name, as people see it. */
    @get:StringRes
    val titleRes: Int
        get() = when (this) {
            SOCIAL -> R.string.s57_all_features
            CHAT_ONLY -> R.string.s57_chat_only
            WALLET_ONLY -> R.string.wo56_wallet_only_tag
        }

    /** What it has, in a line. */
    @get:StringRes
    val summaryRes: Int
        get() = when (this) {
            SOCIAL -> R.string.wo56_social_account_detail
            CHAT_ONLY -> R.string.s57_chat_only_summary
            WALLET_ONLY -> R.string.wo56_wallet_only_hint
        }

    /** What Settings > Appearance says before switching to it. */
    @get:StringRes
    val switchNoteRes: Int
        get() = when (this) {
            SOCIAL -> R.string.wo56_social_account_detail
            CHAT_ONLY -> R.string.s57_kind_note_chat
            WALLET_ONLY -> R.string.s57_kind_note_wallet
        }

    /**
     * Saved per account, by every network encoding of its address (`kachat_wallet_only_accounts`,
     * `kachat_chat_only_accounts`). iOS keeps a second copy in the Keychain so a reinstall keeps it (audit 2026-12-17 R2);
     * an Android uninstall takes the Keystore's keys and the saved accounts with it, so there is nothing to sign back in
     * to and the one copy is enough.
     */
    companion object {
        private const val PREFS = "kachat_account_kinds"
        private const val WALLET_ONLY_KEY = "kachat_wallet_only_accounts"
        private const val CHAT_ONLY_KEY = "kachat_chat_only_accounts"

        @Volatile private var prefs: android.content.SharedPreferences? = null
        @Volatile private var active: String? = null

        private val _kind = MutableStateFlow(SOCIAL)

        /** Observable [current], for the dock and screens that change with it. */
        val flow: StateFlow<AccountKind> = _kind.asStateFlow()

        /** The signed-in account's, from any thread. */
        val current: AccountKind get() = _kind.value

        /** Neither kind but All Features has Posts, Arcade, Websites and the rest of Kaspa Hub (iOS `isWhole`). */
        val isWhole: Boolean get() = current == SOCIAL

        /** Signed out (WalletManager's Log Out): a link waits for a sign-in as ever, never refused (iOS 5.6
         *  `KaChatLinkRouter.open`, `currentWallet != nil`). */
        @Volatile var signedOut: Boolean = false

        /** An account that isn't All Features is signed in: what it doesn't have is refused now. */
        val refuses: Boolean get() = !isWhole && !signedOut

        /** Reads the saved kinds once (WalletManager's start calls it). */
        @Synchronized
        fun init(context: Context) {
            if (prefs != null) return
            prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        }

        private fun names(address: String): Set<String> =
            runCatching { KaspaNetwork.accountAddressVariants(address) }.getOrDefault(listOf(address)).map { it.lowercase() }.toSet()

        private fun saved(key: String): Set<String> = prefs?.getStringSet(key, null)?.toSet() ?: emptySet()

        fun of(address: String): AccountKind =
            kindOf(names(address), walletOnly = saved(WALLET_ONLY_KEY), chatOnly = saved(CHAT_ONLY_KEY))

        /** Pure: wallet only first, as iOS. */
        internal fun kindOf(names: Set<String>, walletOnly: Set<String>, chatOnly: Set<String>): AccountKind = when {
            names.any { it in walletOnly } -> WALLET_ONLY
            names.any { it in chatOnly } -> CHAT_ONLY
            else -> SOCIAL
        }

        /** Kept before the account goes live: its tabs are built from it. */
        @Synchronized
        fun set(kind: AccountKind, address: String) {
            val names = names(address)
            prefs?.edit()
                ?.putStringSet(WALLET_ONLY_KEY, if (kind == WALLET_ONLY) saved(WALLET_ONLY_KEY) + names else saved(WALLET_ONLY_KEY) - names)
                ?.putStringSet(CHAT_ONLY_KEY, if (kind == CHAT_ONLY) saved(CHAT_ONLY_KEY) + names else saved(CHAT_ONLY_KEY) - names)
                ?.commit()
            val current = active
            if (current != null && KaspaNetwork.isSameAccount(current, address)) activate(current, again = true)
        }

        /** Every network encoding of [address] forgotten: the account was deleted. */
        fun forget(address: String) = set(SOCIAL, address)

        /**
         * The signed-in account, as the active account changes (WalletManager). Signed out, the last one's stays: its
         * screens are still on their way out.
         */
        @Synchronized
        fun activate(address: String?, again: Boolean = false) {
            if (address == null) return
            if (address == active && !again) return
            active = address
            OutgoingEdits.shared.clear()
            val now = of(address)
            val changed = _kind.value != now
            _kind.value = now
            WalletOnly.follow(now)
            ChatOnly.follow(now)
            if (changed || again) com.kachat.app.ui.DockLayout.accountKindChanged()
        }

        /** What a link or a notification to something this kind doesn't have says (iOS `sayNotHere`). */
        fun sayNotHere() {
            val context = runCatching { com.kachat.app.util.AppText.context() }.getOrNull() ?: return
            com.kachat.app.ui.screens.IosToasts.show(
                context.getString(if (current == WALLET_ONLY) R.string.wo56_cant_open else R.string.s57_cant_open_chat),
            )
        }
    }
}

/**
 * Whether the signed-in account is chat only (iOS 5.7 `ChatOnly`). Anything about Posts, the wallet's other addresses,
 * kUSDT or Kaspa Hub asks this.
 */
object ChatOnly {
    private val _on = MutableStateFlow(false)

    /** Observable [isOn]. */
    val on: StateFlow<Boolean> = _on.asStateFlow()

    /** From any thread. */
    val isOn: Boolean get() = _on.value

    internal fun follow(kind: AccountKind) {
        _on.value = kind == AccountKind.CHAT_ONLY
    }

    /** What a chat's + can send: the Chatting Address and every spending address, or the Chatting Address alone when that's all
     *  the account has (iOS `lookUpKaspaTotal`). Null while what counts isn't read yet. */
    fun sendable(chatting: Long?, spending: Long?, chatOnly: Boolean = isOn): Long? = when {
        chatting == null -> null
        chatOnly -> chatting
        else -> spending?.let { chatting + it }
    }
}

/**
 * Whether the signed-in account is wallet only (iOS 5.6 `WalletOnly`). Anything social asks this before it reads,
 * shows, files or registers.
 *
 * Its first address (the one other wallets open these words with, the Chatting Address of a social account) is just
 * its Main Address: [word] swaps the wording, for any string resource that names the Chatting Address
 * ([accountString] in Compose).
 */
object WalletOnly {
    private val _on = MutableStateFlow(false)

    /** Observable [isOn], for the dock and screens that change with it. */
    val on: StateFlow<Boolean> = _on.asStateFlow()

    /** From any thread. */
    val isOn: Boolean get() = _on.value

    /** A wallet-only account is signed in: what's social is refused now. */
    val refusesSocial: Boolean get() = isOn && !AccountKind.signedOut

    internal fun follow(kind: AccountKind) {
        _on.value = kind == AccountKind.WALLET_ONLY
    }

    /** What a wallet-only account reads in place of a text about the Chatting Address, and a chat-only one in place of
     *  a text naming a place it doesn't have (iOS `WalletOnly.word`). */
    @StringRes
    fun word(@StringRes id: Int): Int = wordFor(AccountKind.current, id)

    /** Pure: what an account of [kind] reads for [id]. */
    @StringRes
    internal fun wordFor(kind: AccountKind, @StringRes id: Int): Int = when (kind) {
        AccountKind.SOCIAL -> id
        AccountKind.WALLET_ONLY -> WORDS[id] ?: id
        AccountKind.CHAT_ONLY -> CHAT_WORDS[id] ?: id
    }

    /** Pure: the pair a wallet-only account reads, or [id]. */
    @StringRes
    internal fun walletOnlyWord(@StringRes id: Int): Int = WORDS[id] ?: id

    private val CHAT_WORDS: Map<Int, Int> = mapOf(
        R.string.a7db734_find_gift_again to R.string.s57_find_gift_profile,
        R.string.a7dchat_send_kaspa_kusdt_or_gift to R.string.s57_send_kaspa_or_gift,
        R.string.s561_chatting_address_1 to R.string.s57_chatting_address_1_chat,
        R.string.s561_chatting_address_4 to R.string.s57_chatting_address_4_chat,
        R.string.kg_keep_body to R.string.s57_names_in_usernames,
    )

    private val WORDS: Map<Int, Int> = mapOf(
        R.string.chatting_address to R.string.wo56_main_address,
        R.string.welcome_your_chatting_address to R.string.wo56_your_main_address,
        R.string.ex_your_chatting_address to R.string.wo56_your_main_address,
        R.string.generate_one_below_to_start_sending_payments to R.string.wo56_add_one_below,
        R.string.kn_chatting_balance to R.string.wo56_main_address_balance,
        R.string.send_to_chatting_address to R.string.wo56_send_to_main_address,
        R.string.dock12_use_my_chatting_address to R.string.wo56_use_my_main_address,
        R.string.pr_paid_to_your_chatting to R.string.wo56_paid_to_main,
        R.string.moves_kaspa_to_your_chatting_address to R.string.wo56_moves_kaspa_to_main,
        R.string.token_send_to_chatting_subtitle to R.string.wo56_moves_kusdt_to_main,
        R.string.hide_all_addresses_message to R.string.wo56_hide_all_main,
        R.string.token_hide_all_message to R.string.wo56_token_hide_all_main,
        R.string.covuibb_take_back_note to R.string.wo56_take_back_main,
        R.string.covuibb_its_yours to R.string.wo56_its_yours_main,
        R.string.invui7e_its_yours to R.string.wo56_its_yours_main,
        R.string.swapbb_another_wallet_note to R.string.wo56_swap_note_main,
        R.string.kn_not_enough to R.string.wo56_not_enough_name_main,
        R.string.kn_not_enough_to_combine to R.string.wo56_not_enough_main,
        R.string.kn_not_enough_funds_send_1_kas to R.string.wo56_not_enough_funds_main,
        R.string.kn_saved_on_chain_note to R.string.wo56_saved_on_chain_main,
        R.string.kg_how_body to R.string.wo56_name_lives_main,
        R.string.receive_note_chatting_address to R.string.wo56_receive_note_main,
        R.string.kp_kusdt_guide_where_it_lives_detail to R.string.wo56_kusdt_guide_main,
        R.string.pl_pr_anyone_note to R.string.wo56_pr_anyone_main,
        R.string.faucet_address_copied_notice to R.string.wo56_faucet_copied_main,
        R.string.this_is_the_public_half_of_your to R.string.wo56_public_half_main,
        R.string.wo56_kpub_chatting_blurb to R.string.wo56_kpub_main_blurb,
        R.string.seed_phrase_explainer_master_key to R.string.wo56_master_key_main,
        R.string.portfolio_fees_empty_hint to R.string.wo56_fees_empty_main,
        R.string.when_a_spending_address_receives_kaspa_from to R.string.wo56_notify_receive_main,
        R.string.kpui_notif_empty_all to R.string.wo56_notif_empty_main,
        R.string.buykaspa_fresh_note to R.string.wo56_fresh_note_main,
        R.string.buysell_fresh_note to R.string.wo56_fresh_note_main,
        R.string.names54_qr_chatting_address_subtitle to R.string.wo56_use_it_for_main,
        R.string.nc_contact_backup_footer to R.string.wo56_contact_backup_main,
        R.string.pr_chatting_footer to R.string.pr_memo_shows_note,
        R.string.signs_out_of_this_account_wallet_and to R.string.wo56_signs_out_main,
        R.string.inh56_you_need_around to R.string.wo56_need_around_n_main,
        R.string.vault56_need_fifteen to R.string.wo56_need_around_15_main,
        R.string.vault56_need_one to R.string.wo56_need_around_1_main,
        R.string.w56_receive_kaspa_sub to R.string.wo56_receive_new_each_time,
    )
}

/** A string resource that may name the Chatting Address, as this account reads it (iOS `accountWord`). Recomposes
 *  when the account's kind changes. */
@androidx.compose.runtime.Composable
fun accountString(@StringRes id: Int, vararg args: Any): String {
    val kind = AccountKind.flow.collectAsState().value
    val resolved = WalletOnly.wordFor(kind, id)
    return if (args.isEmpty()) androidx.compose.ui.res.stringResource(resolved)
    else androidx.compose.ui.res.stringResource(resolved, *args)
}

/**
 * A link, notification, share or shortcut to something the account's kind doesn't have (iOS 5.6 `MainTabView.show`):
 * said in a toast, and whatever waited for it is dropped. Only that: a sign-out's
 * [com.kachat.app.ui.PendingRoutes.clearForSignOut] also drops payment requests and the Explorer, which every kind keeps
 * (iOS audit 2026-12-17-2).
 */
object AccountRoutes {
    /** [asked] is a tab this account doesn't have. */
    fun refuse(asked: com.kachat.app.ui.AppTab? = null) {
        com.kachat.app.ui.KaPostsFeature.clearPending()
        com.kachat.app.ui.screens.KaPostsDeepLink.pendingOpenNotifications.value = false
        if (ChatOnly.isOn) {
            // its chats, groups and public chats keep what waits for them (iOS 5.7 `show`)
            com.kachat.app.ui.screens.covenants.VaultRoutes.vaults.value = false
            com.kachat.app.ui.screens.covenants.VaultRoutes.inheritance.value = false
            com.kachat.app.ui.screens.covenants.VaultRoutes.manageAddresses.value = false
        } else {
            com.kachat.app.ui.screens.PublicChatJumpRoute.pending.value = null
            com.kachat.app.ui.screens.MentionGroupRoute.pending.value = null
            com.kachat.app.ui.screens.AddPublicChatRoute.pending.value = false
            com.kachat.app.ui.screens.MessageRequestsDeepLink.consumePending()
            com.kachat.app.ui.screens.ProfileDeepLink.consumePending()
            com.kachat.app.ui.screens.BroadcastDeepLink.consumePending()
            com.kachat.app.services.covenants.GiftRequestChatRoute.pending.value = null
            com.kachat.app.services.covenants.GiftOpenedChatRoute.pending.value = null
            com.kachat.app.services.covenants.InvitesRoute.pending.value = false
        }
        com.kachat.app.services.arcade.ArcadeLinkRouter.challenge.value = null
        com.kachat.app.services.chess.ChessBotLinkRouter.challenge.value = null
        if (asked == com.kachat.app.ui.AppTab.KASSHI) com.kachat.app.ui.KasshiRoute.clearForSignOut()
        AccountKind.sayNotHere()
    }
}

/**
 * Everything the account holds in Kaspa: a wallet-only account's top bar (iOS 5.6 `TotalKaspa`, owner 2026-12-16). The
 * Wallet tab, which reads every address, hands it the part that isn't on the Main Address ([noteOthers]); until then
 * the last list read says it. One part alone is never shown as the whole.
 */
object TotalKaspa {
    private val _others = MutableStateFlow<Pair<String, Long>?>(null)

    /** The other addresses' Kaspa, by account. */
    val others: StateFlow<Pair<String, Long>?> = _others.asStateFlow()

    /** What the Wallet tab read on the account's other addresses (not the Main Address). */
    fun noteOthers(sompi: Long?, account: String?) {
        if (sompi == null || account == null) return
        _others.value = account to sompi
    }

    /** [main] plus the others (noted for [account], else [cachedOthers]); null when either part isn't known. Pure. */
    fun total(account: String?, main: Long?, noted: Pair<String, Long>?, cachedOthers: Long?): Long? {
        if (main == null) return null
        val others = noted?.takeIf { account != null && KaspaNetwork.isSameAccount(it.first, account) }?.second ?: cachedOthers ?: return null
        return if (Long.MAX_VALUE - main < others) Long.MAX_VALUE else main + others
    }
}
