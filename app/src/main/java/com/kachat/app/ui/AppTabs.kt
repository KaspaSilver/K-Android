package com.kachat.app.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.ViewModel
import com.kachat.app.R
import com.kachat.app.ui.screens.AllNotificationsBadge
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

/**
 * Every tab KaChat has (iOS `AppTab`). Since 2026-11-21 KaChat is the all-in-one app again: the
 * dock is fixed (iOS 1de489f0, owner 2026-12-03: Kaspa Hub, Wallet, Chats, Posts, Profile), and every
 * other tab is a section of Kaspa Hub's menu, where it opens full screen ([DockLayout]). A tab's screen is the
 * same in either place, and routes open a tab wherever it lives (`MainShell.show`). A new feature
 * is a new case; it lands in Kaspa Hub.
 *
 * [key] is iOS's raw value, which is what the saved Hub order holds. [route] is the tab's own
 * navigation route when it sits in the dock. [dockIcon] is drawn on the dock (filled, as the
 * iPhone's tab bar fills its symbols), [hubIcon] in Kaspa Hub (outlined).
 */
enum class AppTab(
    val key: String,
    val route: String,
    @StringRes val labelRes: Int,
    val dockIcon: ImageVector,
    val hubIcon: ImageVector,
) {
    CHATS("chats", "chats", R.string.tab_chats, com.kachat.app.ui.theme.IosSymbols.BubbleLeftAndBubbleRightFill, com.kachat.app.ui.theme.IosSymbols.BubbleLeftAndBubbleRight),
    // iOS "wallet.bifold" (KaPay's Wallet tab): drawn to the same shape (owner, 2026-12-07)
    WALLET("wallet", "wallet", R.string.wallet_title, com.kachat.app.ui.theme.IosSymbols.WalletBifoldFill, com.kachat.app.ui.theme.IosSymbols.WalletBifold),
    // "Contacts" (iOS bc3e1ff3); the route keeps its old name.
    ADDRESS_BOOK("addressBook", "address_book", R.string.ab_address_book, com.kachat.app.ui.screens.ContactsFilledIcon, com.kachat.app.ui.screens.ContactsFilledIcon),
    // Your KaPost profile since 2026-11-21 (iOS `KaPostsView(rootMode: .myProfile)`).
    PROFILE("profile", "profile", R.string.profile, Icons.Default.AccountCircle, Icons.Outlined.AccountCircle),
    // Behind Profile's gear at the top right (iOS 1de489f0, owner 2026-12-03; its own tab before).
    SETTINGS("settings", "settings", R.string.settings_title, Icons.Default.Settings, Icons.Outlined.Settings),
    // Drawn as the Kaspa mark (iOS `KaspaDockIcon` / `AppTabIcon`); the vectors are fallbacks.
    HUB("hub", "kaspa_hub", R.string.shell_kaspa_hub, Icons.Default.GridView, Icons.Default.GridView),
    PORTFOLIO("portfolio", "portfolio", R.string.portfolio, Icons.Filled.PieChart, Icons.Outlined.PieChart),
    COLD_STORAGE("coldStorage", "cold_storage", R.string.cold_storage, com.kachat.app.ui.theme.IosSymbols.LockShield, com.kachat.app.ui.theme.IosSymbols.LockShield),
    // "Usernames"; its Hub icon is the "@" symbol (owner, iOS 522fd9f4; the .kachat wordmark
    // until then).
    KACHAT_NAMES("kachatNames", "kachat_names", R.string.shell54_usernames, Icons.Filled.AlternateEmail, Icons.Filled.AlternateEmail),
    // iOS square.text.square (KaPost's Feed tab). On the dock since iOS 1de489f0 (owner 2026-12-03; a
    // Kaspa Hub section before).
    KAPOSTS("kaposts", "kaposts", R.string.tab_posts, com.kachat.app.ui.theme.IosSymbols.SquareTextSquareFill, com.kachat.app.ui.theme.IosSymbols.SquareTextSquare),
    // KaPlay's Play tab. Its leaderboards are inside KaPlay > Chess since iOS 428a797b (owner's
    // call 2026-11-22): the old "leaderboard" tab is gone, and a saved arrangement naming it drops
    // it as it is read ([fromKey] knows no such key), as iOS's `AppTab(rawValue:)` does.
    GAMES("games", "games", R.string.tab_arcade, Icons.Filled.SportsEsports, Icons.Outlined.SportsEsports),
    // KaChat Stats left again on 2026-11-25 (iOS 961fc05a): the Explorer's K Activity card
    // replaces it. A saved Hub order naming "kachatStats" drops it as it is read ([fromKey]).
    APPS("apps", "kaspa_websites", R.string.shell_tab_websites, Icons.Filled.Public, Icons.Outlined.Language),
    // K's own block explorer (iOS 961fc05a `.explorer`, "cube.transparent").
    EXPLORER("explorer", "explorer", R.string.explorer, com.kachat.app.ui.screens.explorer.ExplorerSymbols.CubeTransparent, com.kachat.app.ui.screens.explorer.ExplorerSymbols.CubeTransparent),
    // Kasshi (iOS 35b112ce `.kasshi`, owner 2026-11-26): kasshi.io, pay-per-view video and music in
    // KAS, in the in-app browser. Its own card, no longer one of the Websites. iOS "play.rectangle.fill".
    KASSHI("kasshi", "kasshi", R.string.kasshi, Icons.Filled.SmartDisplay, Icons.Filled.SmartDisplay),
    // Covenants (iOS 52d9b709 `.covenants`): rules for your Kaspa that the network itself keeps, Kaspa Gifts first. A
    // Wallet square again since iOS 63daa3ed (owner 2026-12-10; a Kaspa Hub section from 2026-12-07). iOS "checkmark.seal".
    COVENANTS("covenants", "covenants", R.string.covuibb_covenants, com.kachat.app.ui.theme.IosSymbols.CheckmarkSealFill, com.kachat.app.ui.theme.IosSymbols.CheckmarkSeal),
    // Trestly (iOS 62f2b6ae `.trestly`, owner 2026-12-17): Trestly's own kUSDT website in K's browser, one of your addresses
    // connected. K's only way to it since the native kUSDT swap, card buying and ChangeNOW left (App Review 3.1.5(iii)).
    // Not where Trestly may not operate ([DockLayout.offeredHere]). iOS "dollarsign.arrow.circlepath".
    TRESTLY("trestly", "trestly", R.string.connection_trestly, com.kachat.app.ui.theme.IosSymbols.DollarsignArrowCirclepath, com.kachat.app.ui.theme.IosSymbols.DollarsignArrowCirclepath),
    // Every notification, as a tab: a wallet-only account's dock (iOS 5.6 `.notifications`, owner 2026-12-16). Behind
    // Profile's bell otherwise. iOS "bell".
    NOTIFICATIONS("notifications", "notifications_tab", R.string.notifications, Icons.Filled.Notifications, Icons.Outlined.Notifications);

    /** Its name on a wallet-only account's dock (iOS 5.6 `walletOnlyDockLabel`): five tabs leave no room for the
     *  longest ones in some languages (German, Russian, Spanish). */
    @get:StringRes
    val walletOnlyDockLabelRes: Int
        get() = when (this) {
            KACHAT_NAMES -> R.string.wo56_dock_usernames
            NOTIFICATIONS -> R.string.wo56_dock_notifications
            else -> labelRes
        }

    /** Its name on the signed-in account's dock (iOS 5.7 `dockLabel`). */
    @get:StringRes
    val dockLabelRes: Int
        get() = if (com.kachat.app.services.AccountKind.isWhole) labelRes else walletOnlyDockLabelRes

    /** Where a route goes on an account of [kind] (iOS 5.7 `onThisAccount`); null for what it doesn't have. A wallet-only
     *  one's Settings has what Profile had; a chat-only one has Chats for what a notifications screen would list. Pure. */
    fun onAccount(kind: com.kachat.app.services.AccountKind): AppTab? = when (kind) {
        com.kachat.app.services.AccountKind.SOCIAL -> this
        com.kachat.app.services.AccountKind.WALLET_ONLY -> when (this) {
            CHATS, KAPOSTS, HUB, GAMES, APPS, KASSHI -> null
            PROFILE -> SETTINGS
            else -> this
        }
        com.kachat.app.services.AccountKind.CHAT_ONLY -> when (this) {
            WALLET, PORTFOLIO, COLD_STORAGE, COVENANTS, KAPOSTS, HUB, GAMES, APPS, KASSHI, TRESTLY -> null
            NOTIFICATIONS -> CHATS
            else -> this
        }
    }

    /** [onAccount] for the signed-in account. */
    val onThisAccount: AppTab? get() = onAccount(com.kachat.app.services.AccountKind.current)

    /** Where a screen lives: its dock tab (itself, when it is one), else Kaspa Hub (iOS a512e744 `home`). */
    val home: AppTab get() = INSIDE_TABS[this] ?: if (this in DEFAULT_DOCK) this else HUB

    /** What a link's card says above its name: where it lives (iOS 1de489f0 `homeName`). */
    @get:StringRes
    val homeNameRes: Int get() = if (home == this) R.string.app_name else home.labelRes

    /** The page a screen inside a dock tab is pushed as there; null for any other tab. */
    val insideRoute: String?
        get() = when (this) {
            PORTFOLIO -> "wallet_portfolio"
            COLD_STORAGE -> "wallet_cold_storage"
            COVENANTS -> "wallet_covenants"
            ADDRESS_BOOK -> CONTACTS_ROUTE
            SETTINGS -> SETTINGS_ROUTE
            else -> null
        }

    companion object {
        /** Contacts, pushed from Chats' top left. */
        const val CONTACTS_ROUTE = "chats_contacts"

        /** Settings, pushed from Profile's top right. */
        const val SETTINGS_ROUTE = "profile_settings"

        /** The most tabs the dock shows (iOS `AppTab.maxDockItems`). */
        const val MAX_DOCK_ITEMS = 5

        /** Always in the dock: Kaspa Hub (the way to everything else) and Profile (iOS
         *  `AppTab.pinnedToDock`, owner's call 2026-11-21). */
        val PINNED_TO_DOCK: List<AppTab> = listOf(HUB, PROFILE)

        /** The dock, in this order (iOS 1de489f0 `AppTab.defaultDock`, owner 2026-12-03: Posts in,
         *  Profile far right, Settings behind Profile). New features land in Kaspa Hub, never here. */
        val DEFAULT_DOCK: List<AppTab> = listOf(HUB, WALLET, CHATS, KAPOSTS, PROFILE)

        /** Screens reached from inside a dock tab (iOS a512e744 `insideTabs`, owner 2026-12-02), so
         *  neither in the dock nor in Kaspa Hub: Portfolio and Cold Storage on Wallet, Contacts on
         *  Chats, Settings on Profile. A link to one (`.../hub/portfolio`) opens it there. Covenants is a Wallet square
         *  again (iOS 63daa3ed, owner 2026-12-10; a Kaspa Hub section from 2026-12-07). */
        val INSIDE_TABS: Map<AppTab, AppTab> =
            mapOf(PORTFOLIO to WALLET, COLD_STORAGE to WALLET, COVENANTS to WALLET, ADDRESS_BOOK to CHATS, SETTINGS to PROFILE,
                // Profile's bell; a tab of its own on a wallet-only account's dock (iOS 5.6)
                NOTIFICATIONS to PROFILE)

        /** A wallet-only account's dock: Wallet in the middle (iOS 5.6 `AppTab.walletOnlyDock`, owner 2026-12-16). */
        val WALLET_ONLY_DOCK: List<AppTab> = listOf(KACHAT_NAMES, ADDRESS_BOOK, WALLET, NOTIFICATIONS, SETTINGS)

        /** A chat-only account's dock: Chats in the middle, Settings and Profile a tab each, no notifications screen (iOS
         *  5.7 `chatOnlyDock`, owner 2026-12-31). */
        val CHAT_ONLY_DOCK: List<AppTab> = listOf(KACHAT_NAMES, ADDRESS_BOOK, CHATS, SETTINGS, PROFILE)

        /** The tab the signed-in account opens on (iOS 5.7 `landing`). */
        val landing: AppTab get() = if (com.kachat.app.services.WalletOnly.isOn) WALLET else CHATS

        fun fromKey(key: String): AppTab? = entries.firstOrNull { it.key == key }
        fun fromRoute(route: String?): AppTab? = route?.let { r -> entries.firstOrNull { it.route == r } }
    }
}

/**
 * What the dock holds and the order of Kaspa Hub's grid, on this device (iOS `DockLayout`). The
 * dock is fixed (owner's call, iOS 518fdc8c, 2026-11-23: no Customize Dock): Kaspa Hub, Wallet,
 * Chats, Posts, Profile ([AppTab.DEFAULT_DOCK]). An arrangement saved before keeps only its Hub order (`kachat_hub_tabs_v2`); the saved
 * dock (`kachat_dock_tabs_v2`) is dropped as it is read.
 */
object DockLayout {
    private const val PREFS = "kachat_dock_layout"
    private const val DOCK_KEY = "kachat_dock_tabs_v2"
    private const val HUB_KEY = "kachat_hub_tabs_v2"

    private var prefs: android.content.SharedPreferences? = null

    private val _dock = MutableStateFlow(normalized(AppTab.DEFAULT_DOCK, emptyList()).first)
    /** The dock, in order: [AppTab.DEFAULT_DOCK], without Kaspa Hub when every section is off. */
    val dock: StateFlow<List<AppTab>> = _dock.asStateFlow()

    private val _hub = MutableStateFlow(normalized(AppTab.DEFAULT_DOCK, emptyList()).second)
    /** Kaspa Hub's grid, in order: every other tab. */
    val hub: StateFlow<List<AppTab>> = _hub.asStateFlow()

    /** Sections switched off in Settings > Appearance > Kaspa Hub (iOS 09c9e601
     *  `DockLayout.hidden`, owner 2026-11-28), comma-separated keys: left out of the menu. Never
     *  Posts: it can't be turned off (iOS 345a03c3, owner 2026-12-03). */
    private const val HIDDEN_KEY = "kachat_hub_hidden_sections"
    /** The menu's order as set in Settings > Appearance > Kaspa Hub (iOS `kachat_hub_order_v1`).
     *  Absent until someone reorders: alphabetical by the name shown, as before. */
    private const val ORDER_KEY = "kachat_hub_order_v1"
    /** Settings > Appearance > Show Profile Badge (iOS `AppTabBadge.profileBadgeKey`). */
    private const val PROFILE_BADGE_KEY = "kachat_dock_profile_badge_shown"

    private val _hidden = MutableStateFlow<Set<AppTab>>(emptySet())
    /** The sections switched off (iOS `DockLayout.hidden`). */
    val hidden: StateFlow<Set<AppTab>> = _hidden.asStateFlow()

    private val _order = MutableStateFlow<List<AppTab>?>(null)
    /** The menu's saved order; null until reordered (the menu is alphabetical then). */
    val order: StateFlow<List<AppTab>?> = _order.asStateFlow()

    private val _profileBadgeShown = MutableStateFlow(true)
    /** Off: Profile's dock icon shows no number (iOS 09c9e601 `AppTabBadge.profileBadgeShown`,
     *  owner 2026-11-28). The bell inside Profile and the app icon still count. */
    val profileBadgeShown: StateFlow<Boolean> = _profileBadgeShown.asStateFlow()

    /** Reads the saved Hub order once (the app and the shell call it as they start). */
    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        val storedHub = p.getString(HUB_KEY, null).orEmpty().split(',').mapNotNull { AppTab.fromKey(it.trim()) }
        val (d, h) = arrangement(storedHub)
        var hiddenTabs = hiddenSet(p.getString(HIDDEN_KEY, null).orEmpty())
        // A section new in an update lands in the Hub, except for someone who switched all but one section off: their dock
        // stays as they set it, and the new one waits, off, in Settings > Appearance > Kaspa Hub (iOS 7d3fc478, audit
        // 2026-12-07-2 L15). Before the sections seen were kept, Covenants is the new one.
        val savedKnown = p.getString(KNOWN_KEY, null)?.split(',')?.mapNotNull { AppTab.fromKey(it.trim()) }?.toSet()
        val known = savedKnown ?: (h.toSet() - AppTab.COVENANTS)
        val withNewOff = withNewSectionsOff(h, hiddenTabs, known)
        if (withNewOff != hiddenTabs) {
            hiddenTabs = withNewOff
            p.edit().putString(HIDDEN_KEY, hiddenRaw(hiddenTabs)).apply()
        }
        if (savedKnown == null || (h.toSet() - known).isNotEmpty()) p.edit().putString(KNOWN_KEY, h.joinToString(",") { it.key }).apply()
        _hidden.value = hiddenTabs
        _order.value = p.getString(ORDER_KEY, null)?.let { raw -> raw.split(',').mapNotNull { AppTab.fromKey(it.trim()) } }
        _profileBadgeShown.value = p.getBoolean(PROFILE_BADGE_KEY, true)
        _hub.value = h
        _dock.value = dockFor(d, h, hiddenTabs)
        // The dock Customize Dock saved is gone for good (iOS removes `dockKey` as it loads).
        if (p.contains(DOCK_KEY)) p.edit().remove(DOCK_KEY).apply()
    }

    /** The sections the menu lists, in the Hub's stored order (iOS `visibleHub`). One: a Kaspa
     *  Hub tap opens it, no menu. None: no Kaspa Hub on the dock. */
    fun visibleHub(): List<AppTab> = visible(_hub.value, _hidden.value)

    /** Settings > Appearance > Kaspa Hub's Save: the menu's new order (iOS `setHubOrder`). */
    fun setHubOrder(order: List<AppTab>) {
        if (order.toSet() != _hub.value.toSet() || order == _order.value) return
        _order.value = order
        prefs?.edit()?.putString(ORDER_KEY, order.joinToString(",") { it.key })?.apply()
    }

    /**
     * Settings > Appearance > Kaspa Hub's Save: every section's switch at once, so the dock
     * changes only then (iOS 09c9e601 `setHidden`, owner 2026-11-28). A section switched off
     * while it's open closes (audit 2026-11-28 M1); the Hub drops its kept copy as it next draws.
     */
    fun setHidden(updated: Set<AppTab>) {
        if (updated == _hidden.value) return
        _hidden.value = updated
        prefs?.edit()?.putString(HIDDEN_KEY, hiddenRaw(updated))?.apply()
        val newDock = dockFor(AppTab.DEFAULT_DOCK, _hub.value, updated)
        if (newDock != _dock.value) _dock.value = newDock
        HubRouter.openSection.value?.let { if (it in updated) HubRouter.close() }
    }

    /** Settings > Appearance > Show Profile Badge. */
    fun setProfileBadgeShown(shown: Boolean) {
        if (shown == _profileBadgeShown.value) return
        _profileBadgeShown.value = shown
        prefs?.edit()?.putBoolean(PROFILE_BADGE_KEY, shown)?.apply()
    }

    /** The hidden sections from their saved form (unknown keys dropped), without Posts: it was switched
     *  off here before 2026-12-03, and is on for everyone since (iOS 345a03c3). Pure. */
    internal fun hiddenSet(raw: String): Set<AppTab> =
        raw.split(',').mapNotNull { AppTab.fromKey(it.trim()) }.toSet() - AppTab.KAPOSTS

    /** Every section this phone has had, so one an update adds is known as new (iOS 7d3fc478 `kachat_hub_known_sections_v1`). */
    private const val KNOWN_KEY = "kachat_hub_known_sections_v1"

    /**
     * [hidden] with the sections new since [known] switched off too, for someone who had at most one old section on: their
     * dock stays as they set it (iOS 7d3fc478, audit 2026-12-07-2 L15). Never down to no section at all: someone with
     * nothing on but a new one keeps it (iOS's audit 2026-12-07-3 L18), and someone with every section off gets the new one
     * (2026-12-07-4 L19, kept by the owner). Pure.
     */
    internal fun withNewSectionsOff(hub: List<AppTab>, hidden: Set<AppTab>, known: Set<AppTab>): Set<AppTab> {
        val arrived = hub.toSet() - known
        if (arrived.isEmpty() || hidden.isEmpty()) return hidden
        val oldOn = hub.count { it in known && it !in hidden }
        val anotherOn = hub.any { it !in hidden && it !in arrived }
        return if (oldOn <= 1 && anotherOn) hidden + arrived else hidden
    }

    /** The hidden sections' saved form: their keys, sorted, comma-separated (as iOS). Pure. */
    internal fun hiddenRaw(hidden: Set<AppTab>): String = hidden.map { it.key }.sorted().joinToString(",")

    /** [hub] without the switched-off sections, nor one not offered here ([offeredHere]). */
    internal fun visible(hub: List<AppTab>, hidden: Set<AppTab>): List<AppTab> = hub.filter { it !in hidden && offeredHere(it) }

    /** Trestly's site only where Trestly may operate (iOS 62f2b6ae `visibleHub`, App Review 3.1.5(iii), owner
     *  2026-12-17); every other section everywhere. */
    fun offeredHere(tab: AppTab): Boolean =
        tab != AppTab.TRESTLY ||
            com.kachat.app.services.ExchangeAvailability.allows(com.kachat.app.services.ExchangeAvailability.Feature.TRESTLY_SITE)

    /** Every section switched off: Kaspa Hub leaves the dock (iOS `DockLayout.dock(_:hub:hidden:)`). Pure. */
    internal fun dockFor(dock: List<AppTab>, hub: List<AppTab>, hidden: Set<AppTab>): List<AppTab> =
        // a wallet-only account has its own (iOS 5.6, owner 2026-12-16), and so has a chat-only one (5.7, 2026-12-31)
        when (com.kachat.app.services.AccountKind.current) {
            com.kachat.app.services.AccountKind.WALLET_ONLY -> AppTab.WALLET_ONLY_DOCK
            com.kachat.app.services.AccountKind.CHAT_ONLY -> AppTab.CHAT_ONLY_DOCK
            // a section not offered here is no reason for a Kaspa Hub, which opened empty (iOS 3404f8b7, audit 2026-12-29)
            com.kachat.app.services.AccountKind.SOCIAL ->
                dock.filter { tab -> tab != AppTab.HUB || hub.any { it !in hidden && offeredHere(it) } }
        }

    /** Another kind of account signed in: its dock (iOS 5.6 `accountKindChanged`). */
    fun accountKindChanged() {
        KaPostsFeature.accountKindChanged()
        refreshDock()
    }

    /** The country is known or changed: Kaspa Hub may have a section to show now, or none (iOS 3404f8b7). */
    fun offeredHereChanged() {
        // not read yet: [init] works it out
        if (prefs != null) refreshDock()
    }

    private fun refreshDock() {
        val newDock = dockFor(AppTab.DEFAULT_DOCK, _hub.value, _hidden.value)
        if (newDock != _dock.value) _dock.value = newDock
    }

    /** The sections in the saved order (any not in it at the end, in [alphabetical]'s order), or
     *  [alphabetical] when none is saved (iOS `DockLayout.ordered`). Pure. */
    internal fun ordered(alphabetical: List<AppTab>, saved: List<AppTab>?): List<AppTab> {
        if (saved == null) return alphabetical
        val inOrder = saved.filter { it in alphabetical }.distinct()
        return inOrder + alphabetical.filter { it !in inOrder }
    }

    /** The fixed dock and the Hub in [storedHub]'s order, every other tab after it. */
    internal fun arrangement(storedHub: List<AppTab>): Pair<List<AppTab>, List<AppTab>> =
        normalized(AppTab.DEFAULT_DOCK, storedHub)

    /**
     * A stored arrangement made whole: the pinned tabs in the dock, no tab twice, at most five in
     * the dock, and every tab neither in the dock nor inside one of its tabs in the Hub (a feature
     * added in an update lands at the end of the Hub).
     */
    private fun normalized(dock: List<AppTab>, hub: List<AppTab>): Pair<List<AppTab>, List<AppTab>> {
        val seen = mutableSetOf<AppTab>()
        val newDock = dock.filter { seen.add(it) }.toMutableList()
        // A pinned tab missing from an older arrangement goes back where the default dock has it.
        for (pinned in AppTab.PINNED_TO_DOCK) {
            if (pinned !in newDock) {
                val at = AppTab.DEFAULT_DOCK.indexOf(pinned).takeIf { it >= 0 } ?: newDock.size
                newDock.add(minOf(at, newDock.size), pinned)
                seen.add(pinned)
            }
        }
        while (newDock.size > AppTab.MAX_DOCK_ITEMS) {
            val drop = newDock.indexOfLast { it !in AppTab.PINNED_TO_DOCK }
            if (drop < 0) break
            seen.remove(newDock.removeAt(drop))
        }
        val elsewhere = newDock.toSet() + AppTab.INSIDE_TABS.keys
        val newHub = hub.filter { it !in elsewhere && seen.add(it) }.toMutableList()
        for (tab in AppTab.entries) if (tab !in elsewhere && tab !in newHub) newHub.add(tab)
        return newDock to newHub
    }
}

/**
 * Which Hub section is open (iOS `HubRouter`). Shared, so a link or a notification for a tab that
 * lives in the Hub can open it there. Reset at sign-out and on an account switch ([reset]).
 */
object HubRouter {
    private val _openSection = MutableStateFlow<AppTab?>(null)
    val openSection: StateFlow<AppTab?> = _openSection.asStateFlow()

    /** Bumped when the remembered section is forgotten for being left too long: the Hub drops
     *  its kept-alive sections too, so the next one picked starts fresh (iOS `forgetCount`). */
    private val _forgetCount = MutableStateFlow(0)
    val forgetCount: StateFlow<Int> = _forgetCount.asStateFlow()

    /** When you left the Hub's tab for another (null while you're on it), elapsedRealtime ms. */
    private var leftAt: Long? = null

    /** How long Kaspa Hub remembers the section you left (iOS `rememberFor`, owner 2026-11-27):
     *  after a minute on other tabs, Kaspa Hub's first tap shows its page (iOS 63daa3ed; the menu before). */
    const val REMEMBER_FOR_MS = 60_000L

    /** The clock, replaceable in tests. */
    internal var now: () -> Long = { android.os.SystemClock.elapsedRealtime() }

    /** The Kaspa Hub tab is the one showing (set with [noteEntered] / [noteLeft]). */
    @Volatile var hubOnScreen: Boolean = false
        private set

    fun open(tab: AppTab) {
        if (tab == AppTab.HUB) return
        _openSection.value = tab
        // Opened while another tab shows (a link, a push): its clock starts now, so it can still
        // be forgotten; going to the Hub clears it (iOS d88891ea, audit 2026-11-27 L15).
        leftAt = if (hubOnScreen) null else now()
    }

    /** A sign-out or an account switch: nothing of the last account's Hub is kept (iOS
     *  d88891ea, audit 2026-11-27 L15). The kept sections go with it ([forgetCount]). */
    fun reset() {
        _openSection.value = null
        leftAt = null
        _forgetCount.value = _forgetCount.value + 1
        dropAllParkedPages()
    }

    fun close() {
        _openSection.value = null
    }

    /** The Hub's tab was left for another; [noteEntered] when it's back on screen. */
    fun noteLeft() {
        hubOnScreen = false
        if (_openSection.value != null && leftAt == null) leftAt = now()
    }

    fun noteEntered() {
        hubOnScreen = true
        leftAt = null
    }

    /** The section was left more than [REMEMBER_FOR_MS] ago. */
    val isStale: Boolean
        get() {
            if (_openSection.value == null) return false
            val left = leftAt ?: return false
            return now() - left > REMEMBER_FOR_MS
        }

    /** Forgets a stale section: Kaspa Hub reverts to nothing, and its next tap shows its page. */
    fun forgetIfStale(): Boolean {
        // a section with no clock while the Hub isn't showing counts as left now (audit
        // 2026-11-27 L15): it can be forgotten a minute from here
        if (_openSection.value != null && leftAt == null && !hubOnScreen) leftAt = now()
        if (!isStale) return false
        _openSection.value = null
        leftAt = null
        _forgetCount.value = _forgetCount.value + 1
        // the kept sections go (iOS `forgetCount`), and with them the pages they had pushed
        dropAllParkedPages()
        return true
    }

    // The pages a kept-alive section pushed over Kaspa Hub (KaPlay's: a game's page, Chess's pages), parked while the
    // section is hidden. On iOS they are the section's own NavigationStack, kept alive with it while Kaspa Hub's page or
    // another section shows (`KaspaHubView.keptAlive`, 63daa3ed `hubTapped`); on Android they are the shell's routes, so
    // the shell pops them with their state saved and pushes them back when the section opens again. By section: the
    // navigation destination id of the lowest parked page, under which the back stack's saved state is kept.
    private val parked = LinkedHashMap<AppTab, Int>()

    /** A parked page's saved state the shell should clear ([androidx.navigation.NavController.clearBackStack]): its
     *  section was forgotten, switched off or dropped. */
    private val _droppedPages = kotlinx.coroutines.flow.MutableSharedFlow<Int>(extraBufferCapacity = 16)
    val droppedPages: kotlinx.coroutines.flow.SharedFlow<Int> = _droppedPages

    @Synchronized fun parkPages(section: AppTab, firstPageId: Int) {
        parked.remove(section)?.takeIf { it != firstPageId }?.let { _droppedPages.tryEmit(it) }
        parked[section] = firstPageId
    }

    /** The parked pages of [section], taken: the shell pushes them back. */
    @Synchronized fun takeParkedPages(section: AppTab): Int? = parked.remove(section)

    @Synchronized fun hasParkedPages(section: AppTab): Boolean = section in parked

    /** Some section's pages are parked under [pageId]. */
    @Synchronized fun isParked(pageId: Int): Boolean = pageId in parked.values

    /** [sections] were dropped from Kaspa Hub's kept ones (moved to the dock, switched off, short of memory): their
     *  pages go with them. */
    @Synchronized fun dropParkedPages(sections: Collection<AppTab>) {
        for (section in sections) parked.remove(section)?.let { _droppedPages.tryEmit(it) }
    }

    @Synchronized private fun dropAllParkedPages() = dropParkedPages(parked.keys.toList())
}

/**
 * Posts can't be turned off (iOS 345a03c3, owner 2026-12-03; it could from 2026-11-28), so this is
 * always true: [DockLayout.hiddenSet] never holds Posts. The paths that asked still ask, and refuse if
 * it were off.
 */
object KaPostsFeature {
    private val _enabled = MutableStateFlow(true)
    // off on a wallet-only or chat-only account (iOS 5.7 `KaPostsFeature.isEnabled`)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    /** Another kind of account signed in ([DockLayout.accountKindChanged]). */
    internal fun accountKindChanged() {
        _enabled.value = com.kachat.app.services.AccountKind.isWhole
    }

    val isEnabled: Boolean get() = enabled.value

    /** Posts switched off, or a Posts target arriving while it's off: nothing waits to open
     *  (iOS `KaPostsDeepLink.clearPending`, audit 2026-11-28 M2). */
    fun clearPending() {
        val deepLink = com.kachat.app.ui.screens.KaPostsDeepLink
        deepLink.pendingPostTxId.value = null
        deepLink.pendingFocusReplyTxId.value = null
        deepLink.pendingOpenScheduled.value = false
        deepLink.pendingProfileAddress.value = null
        deepLink.pendingComposeText.value = null
    }
}

/**
 * The app icon's badge (iOS `AppTabBadge.appIconCount`, 961fc05a): the Chats tab's count (chats
 * and groups), plus public rooms with their bell on, plus KaPost's unseen activity. The shell keeps
 * it current while it is on screen; whoever posts the launcher badge collects [count].
 */
object AppIconBadge {
    private val _count = MutableStateFlow(0)
    val count: StateFlow<Int> = _count.asStateFlow()
    fun update(value: Int) {
        // nothing social to count on a wallet-only account (iOS 5.6 `appIconCount`)
        _count.value = if (com.kachat.app.services.WalletOnly.isOn) 0 else value.coerceAtLeast(0)
    }
}

/** The dock's badge sources outside the chat view model (iOS `AppTabBadge`, `DockBadgeSync`). */
@HiltViewModel
class ShellBadgesViewModel @Inject constructor(
    allNotifications: AllNotificationsBadge,
    publicChats: com.kachat.app.services.publicchats.PublicChatUnreadBadge,
    kaPostsUnseen: com.kachat.app.services.KaPostsUnseenStore,
) : ViewModel() {
    /** Profile: every notification behind its bell, KaPost's and the wallet's. */
    val profileCount: StateFlow<Int> = allNotifications.count
    /** Unread in the public rooms with their bell on: the app icon adds it in, the dock doesn't
     *  (iOS 961fc05a badge split). */
    val roomsCount: StateFlow<Int> = publicChats.bellOnUnreadCount
    /** KaPost's unseen activity, for the app icon. */
    val kaPostsUnseen: StateFlow<Int> = kaPostsUnseen.unseenCount
}

