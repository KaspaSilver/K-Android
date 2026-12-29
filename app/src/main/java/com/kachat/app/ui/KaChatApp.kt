package com.kachat.app.ui

import androidx.compose.ui.res.stringResource
import com.kachat.app.R
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild
import androidx.navigation.navArgument
import com.kachat.app.ui.screens.*
import com.kachat.app.ui.screens.chess.GamesScreen
import com.kachat.app.ui.screens.chess.KaPlayRoutes
import com.kachat.app.ui.screens.chess.kaPlayGraph
import com.kachat.app.ui.screens.chess.kaPlayShowsDock
import com.kachat.app.ui.screens.coldstorage.ColdStorageTab
import com.kachat.app.ui.screens.coldstorage.isOwnColdAddress
import com.kachat.app.ui.screens.portfolio.PortfolioPriceChartScreen
import com.kachat.app.ui.screens.portfolio.PortfolioRoutes
import com.kachat.app.ui.screens.portfolio.PortfolioTab
import com.kachat.app.ui.screens.portfolio.PortfolioValueChartScreen
import com.kachat.app.ui.screens.PublicChatRoutes
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.ui.screens.collectAsStateWhileStarted
import com.kachat.app.viewmodels.WalletViewModel
import com.kachat.app.viewmodels.ChatViewModel
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material.icons.filled.CheckCircle
import com.kachat.app.util.findFragmentActivity

/**
 * The routes of the five tabs the dock had before Kaspa Hub came back. The tabs themselves are
 * [AppTab] now (dock or Kaspa Hub, iOS 148a5331); these names stay for the screens that check
 * which route a reselect was for.
 */
sealed class Screen(val route: String, @androidx.annotation.StringRes val labelRes: Int, val icon: ImageVector) {
    object Chats       : Screen(AppTab.CHATS.route,        R.string.tab_chats,          com.kachat.app.ui.theme.IosSymbols.BubbleLeftAndBubbleRightFill)
    object Wallet      : Screen(AppTab.WALLET.route,       R.string.wallet_title,    com.kachat.app.ui.theme.IosSymbols.WalletBifoldFill)
    object AddressBook : Screen(AppTab.ADDRESS_BOOK.route, R.string.ab_address_book, ContactsFilledIcon)
    object Profile     : Screen(AppTab.PROFILE.route,      R.string.profile,         Icons.Default.AccountCircle)
}

/**
 * Settings, pushed from Profile's gear (iOS 1de489f0, owner 2026-12-03; a dock tab before), and the
 * pages inside it, each a NavigationLink in iOS's SettingsView, with its tab bar still showing. What
 * it presents as a sheet instead (the 12 or 24 words, the backup steps, the licenses) stays without
 * the dock.
 */
private val settingsPushedRoutes = setOf(
    AppTab.SETTINGS_ROUTE,
    "settings_section/{sectionKey}",
    "cache_settings",
    "connection_settings",
    "kaspa_explorer_settings",
    "quick_reaction_settings",
    // Settings > Chats & Posts > Who Can Message You? (iOS 2026-11-23)
    com.kachat.app.ui.screens.WhoCanMessageRoutes.SETTINGS,
    // Settings > Help & About > kUSDT Guide
    SettingsShellRoutes.TOKEN_GUIDE,
    // Settings > Account > Quantum-Safe Chats, and Help & About's row (iOS 5.6)
    SettingsShellRoutes.QUANTUM_SAFE_CHATS,
    // Settings > Help & About > Terms of Use
    SettingsShellRoutes.TERMS_OF_USE,
    // Settings > Appearance > Kaspa Hub (iOS 09c9e601)
    SettingsShellRoutes.KASPA_HUB,
    // Profile's Referral Link, a NavigationLink on Profile's stack (iOS cbf88b2d): Profile lit, the dock kept
    ProfileShellRoutes.REFERRAL_LINK,
)

/** Pages pushed on the Profile tab itself (iOS cbf88b2d). */
object ProfileShellRoutes {
    /** Profile's Referral Link button, under the banner: the gift request screen
     *  ([com.kachat.app.ui.screens.covenants.GiftRequestsScreen], iOS `GiftRequestsView`). */
    const val REFERRAL_LINK = "profile_referral_link"
    // (its Waiting / Gifted / Ignored lists are gone: requests are chats, iOS 1c54aa68)
}

/** Manage Addresses > an address's history (audit 2026-12-07 M3: one constant for the route and
 *  [walletPushedRoutes], which had kept a retired `?sendReceive=` form and so dropped the dock). */
internal const val SPENDING_ADDRESS_DETAIL_ROUTE = "spending_address_detail/{index}"

/** Routes the shell adds for Settings' new rows (iOS 148a5331 SettingsView). */
object SettingsShellRoutes {
    /** Settings > Help & About > kUSDT Guide ([com.kachat.app.ui.screens.tokens.TokenGuideScreen]). */
    const val TOKEN_GUIDE = "token_guide"
    /** Settings > Account > Quantum-Safe Chats ([com.kachat.app.ui.screens.QuantumSafeChatsScreen], iOS 5.6). */
    const val QUANTUM_SAFE_CHATS = "quantum_safe_chats"
    /** Settings > Help & About > .kachat Names Guide ([KachatSetupGuideScreen]), full screen. */
    const val KACHAT_NAMES_GUIDE = "kachat_names_guide"
    /** Settings > Help & About > Terms of Use ([TermsOfUseScreen]). */
    const val TERMS_OF_USE = "terms_of_use"
    /** Settings > Appearance > Kaspa Hub ([com.kachat.app.ui.screens.KaspaHubSettingsScreen],
     *  iOS 09c9e601): which sections the menu lists, and their order. */
    const val KASPA_HUB = "kaspa_hub_settings"
}

/** Wallet's pushed pages: Assets, Manage Addresses and its address pages, Portfolio, Cold Storage and
 *  the two charts (iOS a512e744, owner 2026-12-02: they left Kaspa Hub for here), Your Usernames. */
private val walletPushedRoutes = setOf(
    com.kachat.app.ui.screens.WalletRoutes.ASSETS,
    com.kachat.app.ui.screens.WalletRoutes.PORTFOLIO,
    com.kachat.app.ui.screens.WalletRoutes.COLD_STORAGE,
    com.kachat.app.ui.screens.WalletRoutes.GIFTS,
    // Kaspa Gifts' pages (iOS b4ca4a7b)
    com.kachat.app.ui.screens.WalletRoutes.GIFTS_GIVEN,
    com.kachat.app.ui.screens.WalletRoutes.GIFT_REQUESTS,
    // Covenants, a Wallet square again (iOS 63daa3ed); its own pages are [covenantsPushedRoutes]
    com.kachat.app.ui.screens.WalletRoutes.COVENANTS,
    PortfolioRoutes.PRICE_CHART, PortfolioRoutes.VALUE_CHART,
    "manage_addresses", "identity_address_detail", SPENDING_ADDRESS_DETAIL_ROUTE, "kns_domains",
)

/** A public room, its Room Info and its hidden users, pushed inside Chats with the dock kept (iOS). */
private val roomPushedRoutes = setOf(PublicChatRoutes.ROOM, PublicChatRoutes.ROOM_INFO, PublicChatRoutes.HIDDEN_USERS)

/** Contacts, pushed from Chats' top left (iOS a512e744, owner 2026-12-02; a Kaspa Hub section before). */
private val contactsPushedRoutes = setOf(AppTab.CONTACTS_ROUTE)

/** Covenants' pages, Kaspa Gifts and Waiting Period (iOS 52d9b709), the dock kept and Wallet lit (Covenants is a Wallet
 *  square again since iOS 63daa3ed; Kaspa Hub's from 52d9b709). */
private val covenantsPushedRoutes = com.kachat.app.ui.screens.covenants.CovenantsRoutes.ALL

/**
 * The tab a pushed route belongs to, for the dock to light while you are on it. Null for a route
 * no tab owns. When that tab lives in Kaspa Hub, the Hub lights instead.
 */
internal fun dockOwnerTab(route: String?): AppTab? = when (route) {
    null -> null
    "chat/{contactId}?paymentMode={paymentMode}", "group_chat/{groupId}",
    PublicChatRoutes.ROOM, PublicChatRoutes.ROOM_INFO, PublicChatRoutes.HIDDEN_USERS -> AppTab.CHATS
    in contactsPushedRoutes -> if (com.kachat.app.services.WalletOnly.isOn) AppTab.ADDRESS_BOOK else AppTab.CHATS
    in walletPushedRoutes -> AppTab.WALLET
    // a wallet-only account's Settings is on the dock itself (iOS 5.6)
    in settingsPushedRoutes -> if (com.kachat.app.services.WalletOnly.isOn) AppTab.SETTINGS else AppTab.PROFILE
    in KaPlayRoutes.DOCKED_ROUTES, in KaPlayRoutes.GAME_ROUTES -> AppTab.GAMES
    in covenantsPushedRoutes -> AppTab.WALLET
    else -> AppTab.fromRoute(route)
}

/**
 * Routes Android pushes for pages iOS presents over its tabs as a sheet or a full-screen cover, checked against iOS: Settings'
 * Seed Phrase and Account Backup (sheets), the backup check (a sheet), a chat's and a group's info
 * (sheets), Message Requests (a sheet), a chess game from a chat (a full-screen cover), Open Source Licenses (a sheet), Edit
 * KaChat Profile (a sheet), the .kachat guide from Help (a full-screen cover), the Welcome Guide replayed from Help (a
 * full-screen cover), KaPlay's player card (a sheet), and Language and Currency (iOS's pickers, a menu over the page). The
 * starter tips never come over them, as iOS's never come over a presented page ([com.kachat.app.ui.screens.StarterTipsRules.screenIsFree]).
 */
internal val iosPresentedRoutes: Set<String> = setOf(
    "seed_phrase", "account_backup", "backup_hygiene",
    "chat_info/{contactId}", "group_chat_info/{groupId}", "message_requests",
    "chess_game/{contactId}/{gameId}", "open_source_licenses", "edit_kachat_profile",
    SettingsShellRoutes.KACHAT_NAMES_GUIDE, "welcome_guide?onboarding={onboarding}",
    KaPlayRoutes.PLAYER, "language_settings", "currency_settings",
)

/** An open chat of any kind: a private one, a group's or a public room's (iOS 38e3570e `screenIsFree`). */
internal val openChatRoutes: Set<String> = setOf(
    "chat/{contactId}?paymentMode={paymentMode}", "group_chat/{groupId}", PublicChatRoutes.ROOM,
)

/**
 * Kaspa Hub's tab is in front: its route is on the back stack ([routes], bottom first) with no other tab's route over it,
 * only pages a section pushed there (KaPlay's), which iOS keeps inside the section on Kaspa Hub's tab.
 */
internal fun hubInFront(routes: List<String?>): Boolean {
    val hub = routes.indexOfLast { it == AppTab.HUB.route }
    return hub >= 0 && routes.drop(hub + 1).none { AppTab.fromRoute(it) != null }
}

/**
 * Whether going back to the tab at [route] leaves another tab of the [dock]: one's route is over it on the back stack
 * ([routes], bottom first; Settings under Profile is a page there, not a tab). Only then are the pages popped kept, for that tab to come back to. The tab tapped again pops its own
 * pages, and those are let go: Navigation would file them under the tab's own route, and the next visit from another tab
 * brought back the page without the tab under it - the wrong tab lit, and Back leading out of it.
 */
internal fun leavesAnotherTab(routes: List<String?>, route: String, dock: Collection<AppTab>): Boolean {
    val at = routes.indexOfLast { it == route }
    return at >= 0 && routes.drop(at + 1).any { AppTab.fromRoute(it) in dock }
}

/**
 * Switches to the tab at [route] the way a dock tap does: back to it when it is already on the
 * back stack (a navigate() + popUpTo to the start destination alone is a no-op for the start
 * destination in Navigation Compose), else a first visit that keeps each tab's own stack.
 */
fun navigateToTab(navController: NavController, route: String) {
    val keepsPages = leavesAnotherTab(navController.currentBackStack.value.map { it.destination.route }, route, DockLayout.dock.value)
    val poppedToExisting = navController.popBackStack(route = route, inclusive = false, saveState = keepsPages)
    if (!poppedToExisting) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
}

fun navigateToTab(navController: NavController, tab: Screen) = navigateToTab(navController, tab.route)

/**
 * Root composable: the Terms of Use until agreed (iOS 148a5331 `ContentView`), then onboarding
 * when no wallet exists, else the dock and its tabs.
 */
@Composable
fun KaChatApp(
    walletViewModel: WalletViewModel = hiltViewModel(),
    pendingContactId: String? = null,
    onPendingContactHandled: () -> Unit = {},
    pendingGroupId: String? = null,
    onPendingGroupHandled: () -> Unit = {},
    pendingOpenGroups: Boolean = false,
    onPendingOpenGroupsHandled: () -> Unit = {},
    pendingWalletActivityKind: String? = null,
    onPendingWalletActivityHandled: () -> Unit = {},
    pendingOwnAddress: String? = null,
    onPendingOwnAddressHandled: () -> Unit = {}
) {
    // The Terms of Use (KaPost and Public Chats are back: App Store guideline 1.2 on iOS): the
    // first screen until the current version is agreed to on this device, before any account.
    val termsContext = androidx.compose.ui.platform.LocalContext.current
    var termsAccepted by remember { mutableStateOf(KaChatTerms.isAccepted(termsContext)) }
    if (!termsAccepted) {
        TermsAcceptanceScreen(onAgree = {
            KaChatTerms.accept(termsContext)
            termsAccepted = true
        })
        return
    }

    val isLoggedIn by walletViewModel.isLoggedIn.collectAsState()
    val startupResolved by walletViewModel.startupResolved.collectAsState()
    val pendingAccountSwitch by walletViewModel.pendingAccountSwitch.collectAsState()

    // Log Out (an account switch is one too): the next account starts with Kaspa Hub's menu, not
    // the last one's section, and with none of its expired usernames (iOS d88891ea, audit
    // 2026-11-27 L15 and M5).
    val signOutExpiredNames: com.kachat.app.ui.screens.KachatExpiredNamesViewModel = hiltViewModel()
    var shellWasSignedIn by remember { mutableStateOf(false) }
    LaunchedEffect(isLoggedIn) {
        if (isLoggedIn) {
            shellWasSignedIn = true
        } else if (shellWasSignedIn) {
            shellWasSignedIn = false
            HubRouter.reset()
            signOutExpiredNames.model.reset()
            // posts still unsent are that account's drafts when it's back (audit 2026-12-03 L11)
            runCatching {
                dagger.hilt.android.EntryPointAccessors
                    .fromApplication(termsContext.applicationContext, com.kachat.app.services.KaPostsHeldPostStoreDeps::class.java)
                    .kaPostsHeldPostStore()
                    .signedOut()
            }
        }
    }

    if (!startupResolved) {
        // Cold start, routing decision still loading (the async biometrics-for-login read that
        // gates auto-login into the last-used account). Never the Onboarding/accounts screen as a
        // transient default, which flashed the account list for a few frames before jumping into
        // the account: the launch's K globe instead, where the splash screen drew it (iOS
        // 518fdc8c `LoadingView`).
        LaunchGlobeView()
    } else if (!isLoggedIn && pendingAccountSwitch != null) {
        // Between one account's Log Out and the next one's sign-in (Profile's account chip): the
        // globe, never the sign-in screen (iOS 961fc05a `isSwitchingAccount`, owner 2026-11-25:
        // "a seamless transfer to another profile"). The old account's tabs are gone here, so the
        // new one still gets new tabs; a failed sign-in ends on the sign-in screen with why.
        LaunchGlobeView()
        androidx.compose.runtime.LaunchedEffect(pendingAccountSwitch) {
            walletViewModel.finishPendingAccountSwitch()
        }
    } else if (!isLoggedIn) {
        OnboardingScreen(walletViewModel)
    } else {
        MainShell(
            walletViewModel = walletViewModel,
            pendingContactId = pendingContactId,
            onPendingContactHandled = onPendingContactHandled,
            pendingGroupId = pendingGroupId,
            onPendingGroupHandled = onPendingGroupHandled,
            pendingOpenGroups = pendingOpenGroups,
            onPendingOpenGroupsHandled = onPendingOpenGroupsHandled,
            pendingWalletActivityKind = pendingWalletActivityKind,
            onPendingWalletActivityHandled = onPendingWalletActivityHandled,
            pendingOwnAddress = pendingOwnAddress,
            onPendingOwnAddressHandled = onPendingOwnAddressHandled
        )
    }
}

/**
 * Portfolio and the two charts share the Wallet tab's [com.kachat.app.viewmodels.PortfolioViewModel],
 * the one its price card and Portfolio square read (iOS `PortfolioViewModel.shared`); with no Wallet
 * under them, Portfolio's own.
 */
@Composable
private fun sharedPortfolioViewModel(navController: NavController): com.kachat.app.viewmodels.PortfolioViewModel {
    val owner = remember(navController) {
        runCatching { navController.getBackStackEntry(AppTab.WALLET.route) }.getOrNull()
            ?: runCatching { navController.getBackStackEntry(com.kachat.app.ui.screens.WalletRoutes.PORTFOLIO) }.getOrNull()
    }
    return if (owner != null) hiltViewModel(owner) else hiltViewModel()
}

/** Cold Storage shares the Wallet tab's view model, so the count on its square is always right. */
@Composable
private fun sharedColdStorageViewModel(navController: NavController): com.kachat.app.viewmodels.ColdStorageViewModel {
    val owner = remember(navController) {
        runCatching { navController.getBackStackEntry(AppTab.WALLET.route) }.getOrNull()
    }
    return if (owner != null) hiltViewModel(owner) else hiltViewModel()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainShell(
    walletViewModel: WalletViewModel = hiltViewModel(),
    chatViewModel: ChatViewModel = hiltViewModel(),
    pendingContactId: String? = null,
    onPendingContactHandled: () -> Unit = {},
    pendingGroupId: String? = null,
    onPendingGroupHandled: () -> Unit = {},
    pendingOpenGroups: Boolean = false,
    onPendingOpenGroupsHandled: () -> Unit = {},
    pendingWalletActivityKind: String? = null,
    onPendingWalletActivityHandled: () -> Unit = {},
    pendingOwnAddress: String? = null,
    onPendingOwnAddressHandled: () -> Unit = {}
) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    // The whole stack, for the dock to light the tab a pushed screen sits in.
    val dockBackStack by navController.currentBackStack.collectAsState()
    val currentDestination = navBackStackEntry?.destination

    // The fixed dock and Kaspa Hub's grid (iOS `DockLayout`).
    val shellContext = androidx.compose.ui.platform.LocalContext.current
    remember { DockLayout.init(shellContext) }
    val dockTabs by DockLayout.dock.collectAsState()
    val hubTabs by DockLayout.hub.collectAsState()
    val hubOpenSection by HubRouter.openSection.collectAsState()
    // Settings > Customization > Kaspa Hub's switches (iOS 09c9e601): the menu, the Hub's badge
    // and a Kaspa Hub tap read the sections switched on; Posts off is the feature off.
    val hubHidden by DockLayout.hidden.collectAsState()
    val kaPostsOn by com.kachat.app.ui.KaPostsFeature.enabled.collectAsState()
    // The app opens on Chats (iOS `selectedTab = 1`): its dock slot, or open in Kaspa Hub.
    val startRoute = remember {
        // a wallet-only account's opens on Wallet (iOS 5.6 `selectedTab`)
        if (com.kachat.app.services.WalletOnly.isOn) {
            AppTab.WALLET.route
        } else if (AppTab.CHATS in DockLayout.dock.value) {
            AppTab.CHATS.route
        } else {
            HubRouter.open(AppTab.CHATS)
            AppTab.HUB.route
        }
    }
    val tabRoutes = remember { AppTab.entries.map { it.route }.toSet() }

    val onTabRoute = currentDestination?.hierarchy?.any { dest ->
        dest.route in tabRoutes ||
            // A chat keeps the tab bar too: iOS's ChatDetailView / GroupChatDetailView sit inside
            // the Chats tab with its bar showing, the composer above it. So do public rooms.
            dest.route == "chat/{contactId}?paymentMode={paymentMode}" ||
            dest.route == "group_chat/{groupId}" ||
            dest.route in roomPushedRoutes ||
            dest.route in contactsPushedRoutes ||
            // Wallet's pushed pages - NavigationLinks on iOS, all keeping the tab bar.
            dest.route in walletPushedRoutes ||
            // Kaspa Hub > Covenants' pages too (iOS 52d9b709)
            dest.route in covenantsPushedRoutes ||
            // KaPlay's pages keep it, but a board the player is locked into and a player's card.
            (dest.route in KaPlayRoutes.DOCKED_ROUTES) ||
            (dest.route in KaPlayRoutes.GAME_ROUTES && kaPlayShowsDock(dest.route)) ||
            // Settings' pushed pages keep the bar too. Connection Settings only from Settings: the
            // connection dot's sheet opens the same page, and on iOS that push stays in the sheet.
            (dest.route in settingsPushedRoutes && (
                dest.route != "connection_settings" ||
                    dockBackStack.dropLast(1).lastOrNull()?.destination?.route == "settings_section/{sectionKey}"
            ))
    } == true

    val hideBottomBar by walletViewModel.hideBottomBar.collectAsState()
    val localTabOrder = dockTabs
    val currentTopRoute = currentDestination?.route

    // (no Kaspa Hub menu: Kaspa Hub is its own page, and its hold is gone, iOS 1c54aa68, owner 2026-12-10)
    /** Profile held: the accounts saved on this phone, to slide into (iOS 1de489f0 `AccountMenu`, owner
     *  2026-12-03), and the finger sliding over them. */
    var showAccountMenu by remember { mutableStateOf(false) }
    /** Profile held on the dock's copy over Posts' screens (iOS 4ae506da `KaPostsDockCopy.heldProfile`). */
    val copyHold = remember { DockCopyProfileHold() }
    val accountSlide = remember { com.kachat.app.ui.screens.HubMenuSlide() }
    /** The dock tab you were on before a Hub section opened: where its close (Kasshi's X, Back)
     *  goes back (iOS `tabBeforeHub`). */
    var tabBeforeHub by remember { mutableStateOf(AppTab.CHATS) }
    /** The Hub section on screen when Kasshi was picked over it (Arcade, say): Kasshi's X goes
     *  back there, not to [tabBeforeHub] (release audit 2026-11-27 E5). */
    var sectionBeforeKasshi by remember { mutableStateOf<AppTab?>(null) }
    fun onHubRoute(): Boolean =
        navController.currentDestination?.hierarchy?.any { it.route == AppTab.HUB.route } == true
    /** The dock tab whose page is showing, a pushed page counting as its tab's. */
    fun currentDockTab(): AppTab? = navController.currentBackStack.value.asReversed()
        .firstNotNullOfOrNull { entry -> AppTab.fromRoute(entry.destination.route)?.takeIf { it in DockLayout.dock.value } }
    val onHubNow = currentDestination?.hierarchy?.any { it.route == AppTab.HUB.route } == true
    // The clock for forgetting the Hub's section (iOS `HubRouter.rememberFor`, owner 2026-11-27):
    // it starts when Kaspa Hub's tab is left for another and stops when it's back. A page a section pushed over Kaspa
    // Hub's route (a KaPlay game) is still Kaspa Hub's tab, as on iOS it's inside the section's own stack.
    val hubTabInFront = hubInFront(dockBackStack.map { it.destination.route })
    LaunchedEffect(hubTabInFront) {
        if (hubTabInFront) HubRouter.noteEntered() else HubRouter.noteLeft()
        // another tab came between: Kasshi's X goes back to that one (tabBeforeHub)
        if (!hubTabInFront) sectionBeforeKasshi = null
    }
    /** Leaving for a Hub section: remember where from. */
    fun noteTabBeforeHub() {
        if (onHubRoute()) return
        currentDockTab()?.takeIf { it != AppTab.HUB }?.let { tabBeforeHub = it }
    }

    /** The pages over Kaspa Hub's route (a section's: KaPlay's), lowest first; none when it isn't on the back stack. */
    fun pagesOverHub(): List<androidx.navigation.NavBackStackEntry> {
        val stack = navController.currentBackStack.value
        val hub = stack.indexOfLast { it.destination.route == AppTab.HUB.route }
        return if (hub < 0) emptyList() else stack.subList(hub + 1, stack.size).toList()
    }

    /**
     * [section] leaves the screen (Kaspa Hub tapped back to its page, another section picked, a link): the pages it pushed
     * over Kaspa Hub go with it ([com.kachat.app.ui.screens.HubPages]). A kept-alive section's are popped with their state
     * saved, under the lowest page's destination, and come back with it ([restoreHubPages]), as iOS keeps the section's
     * own NavigationStack hidden with it (63daa3ed `hubTapped`); any other's are popped for good. Popped by that page
     * inclusive, never "down to Kaspa Hub" with saving: that would file the pages under Kaspa Hub's own route, and a tab
     * switch would later bring them back without it.
     */
    fun parkHubPages(section: AppTab?) {
        val pages = pagesOverHub()
        val ids = pages.map { it.destination.id }
        when (com.kachat.app.ui.screens.HubPages.leave(section, ids, section != null && section in DockLayout.hub.value)) {
            com.kachat.app.ui.screens.HubPages.Leave.NONE -> {}
            com.kachat.app.ui.screens.HubPages.Leave.PARK -> {
                val first = ids.first()
                // a copy of the same pages saved earlier and never taken back would come back in their place
                navController.clearBackStack(first)
                navController.popBackStack(first, inclusive = true, saveState = true)
                HubRouter.parkPages(section!!, first)
            }
            com.kachat.app.ui.screens.HubPages.Leave.DROP ->
                navController.popBackStack(AppTab.HUB.route, inclusive = false, saveState = false)
        }
    }

    /** [section] shows on Kaspa Hub again: the pages it left there come back as they were ([parkHubPages]). Only straight
     *  over Kaspa Hub's route; anywhere else they're let go. */
    fun restoreHubPages(section: AppTab) {
        val id = HubRouter.takeParkedPages(section) ?: return
        if (navController.currentDestination?.route == AppTab.HUB.route) {
            navController.navigate(id, null, androidx.navigation.navOptions { restoreState = true })
        } else {
            navController.clearBackStack(id)
        }
    }

    /** [section] on screen in Kaspa Hub (iOS `openHubSection`'s move): the Kaspa Hub tab with it open. The section on
     *  screen before it leaves with its pages ([parkHubPages]); the same section again keeps what's open in it. */
    fun showHubSection(section: AppTab) {
        val previous = HubRouter.openSection.value
        if (previous != section) parkHubPages(previous)
        noteTabBeforeHub()
        HubRouter.open(section)
        if (pagesOverHub().isEmpty() && !onHubRoute()) {
            navigateToTab(navController, AppTab.HUB.route)
            // Kaspa Hub's route came back with what was over it: the pages of the section it was left on
            if (previous != section) parkHubPages(previous)
        }
        if (previous != section) restoreHubPages(section)
    }
    // A parked page's section was forgotten, switched off or dropped: its saved pages go (iOS drops the kept section).
    LaunchedEffect(navController) {
        HubRouter.droppedPages.collect { id -> if (!HubRouter.isParked(id)) navController.clearBackStack(id) }
    }
    // Any other way a section is opened again on Kaspa Hub: its pages come back with it too.
    LaunchedEffect(hubOpenSection, currentTopRoute) {
        val open = hubOpenSection ?: return@LaunchedEffect
        if (currentTopRoute == AppTab.HUB.route && HubRouter.hasParkedPages(open)) restoreHubPages(open)
    }

    /** A post, profile or Search open full screen over Posts or Profile closes before anything opened from
     *  outside shows, or the screen asked for could come up behind it (iOS 345a03c3 `closePostsScreens`,
     *  audit 2026-12-03 M8). A route out of Posts ([routesOut]) marks it, so a feed composer it closes drops what waited
     *  for it (iOS 7d3fc478 `KaPostsDeepLink.routeOut`, audit 2026-12-08 L29). */
    fun closePostsScreens(routesOut: Boolean = true) {
        if (routesOut) com.kachat.app.ui.screens.KaPostsDock.routeOut()
        else com.kachat.app.ui.screens.KaPostsDock.routeIn()
    }

    /** The shell's routes' waits: gone with the shell (a Log Out or switch rebuilds it). */
    val routeScope = rememberCoroutineScope()
    /** A route that would close or replace what's on screen: now, or, with a send under way there, once it's over; any
     *  later route or tab switch drops it (iOS 7612c310 `TabSheets.whenFree`, audit 2026-12-08-6 M7, M9, M10, M11, L32). */
    fun routeWhenFree(key: String, run: () -> Unit) = TabSheets.route(key, routeScope, run)

    /**
     * Puts [tab] on screen: its dock slot, or Kaspa Hub with it open there (iOS
     * `MainTabView.show`). Never a second tap on the dock: what's open on the tab already showing
     * stays (audit 2026-12-03 M9; a dock tap is [goToDockTab]). Reads the dock and the route as they
     * are now, so a collector started once can call it.
     */
    fun show(asked: AppTab) {
        // Trestly's site only where its terms let it operate, links included, as Kaspa Hub's own list (iOS audit 2026-12-19)
        if (!DockLayout.offeredHere(asked)) return
        var tab = asked
        if (com.kachat.app.services.WalletOnly.isOn) {
            // a link or a notification to something social: said, and whatever social waited for it is dropped (iOS 5.6
            // `MainTabView.show`, audit 2026-12-17-2)
            val there = asked.onWalletOnly
            if (there == null) {
                com.kachat.app.services.WalletOnlyRoutes.refuse(asked)
                return
            }
            tab = there
        } else if (asked == AppTab.NOTIFICATIONS) {
            // a social account's are behind Profile's bell (iOS 5.6 `showNotifications`)
            com.kachat.app.ui.screens.NotificationsRoute.pending.value = true
            tab = AppTab.PROFILE
        }
        // counted: a route waiting for a send is dropped once another tab shows (iOS 7612c310 `RouteTick`)
        TabSheets.noteRoute()
        // Posts switched off: nothing opens it, a cold-start push or a link included, and a target
        // left waiting for it is dropped (iOS 09c9e601, audit 2026-11-28 M2)
        if (tab == AppTab.KAPOSTS && !com.kachat.app.ui.KaPostsFeature.isEnabled) {
            com.kachat.app.ui.KaPostsFeature.clearPending()
            return
        }
        // Inside Wallet, Chats or Profile (iOS a512e744 `insideTabs`, owner 2026-12-02): that tab, with it pushed. On the
        // dock itself (a wallet-only account's Contacts and Settings), its own slot (iOS 5.6).
        tab.insideRoute?.takeIf { tab !in DockLayout.dock.value }?.let { page ->
            com.kachat.app.ui.screens.KaPostsDock.closeCovers.tryEmit(Unit)
            if (navController.currentDestination?.route != page) {
                if (navController.currentDestination?.route != tab.home.route) navigateToTab(navController, tab.home.route)
                navController.navigate(page) { launchSingleTop = true }
            }
            return
        }
        if (tab !in DockLayout.dock.value) {
            // a Hub section: Kaspa Hub with it open, the pages over it kept if it's the one already open (iOS show ->
            // `openHubSection`)
            showHubSection(tab)
            return
        }
        val onOwnRoute = navController.currentDestination?.hierarchy?.any { it.route == tab.route } == true
        if (!onOwnRoute) navigateToTab(navController, tab.route)
    }

    // No progress screen for the first sync any more (iOS 824a30bb, owner 2026-11-26): it runs
    // during the Welcome Guide, and chats and history fill in as they sync.

    // Tapping a notification for a message/handshake/payment jumps straight to that
    // conversation, matching what a real chat app does — otherwise you'd land on the
    // chat list and have to go find it yourself.
    LaunchedEffect(pendingContactId) {
        if (pendingContactId != null && com.kachat.app.services.WalletOnly.isOn) {
            // no chats on a wallet-only account (iOS 5.6 `openChat`)
            com.kachat.app.services.WalletOnlyRoutes.refuse(AppTab.CHATS)
            onPendingContactHandled()
        } else if (pendingContactId != null) {
            val contactId: String = pendingContactId
            // a send under way where the user is: the chat opens once it's over, never dropped (audit 2026-12-08-6 M9)
            routeWhenFree("openChat") {
                closePostsScreens()
                // Already in that chat: a second copy of it isn't pushed on top.
                val current = navController.currentBackStackEntry
                val inThatChat = com.kachat.app.util.ConversationOwnership.isChatWith(current?.destination?.route, current?.arguments?.getString("contactId"), contactId)
                if (!inThatChat) navController.navigate("chat/$contactId")
            }
            onPendingContactHandled()
        }
    }

    /** Chats, then the group on top of it. One already open is kept, with what's typed in it, never closed
     *  and opened afresh (iOS 345a03c3, audit 2026-12-03 M9). */
    fun openGroupChat(groupId: String) = if (com.kachat.app.services.WalletOnly.isOn) {
        // no groups on a wallet-only account (iOS 5.6)
        com.kachat.app.services.WalletOnlyRoutes.refuse(AppTab.CHATS)
    } else routeWhenFree("chatsRoute") {
        // never from under a send that's running: once it's over (audit 2026-12-08-6 M10)
        closePostsScreens()
        val current = navController.currentBackStackEntry
        if (current?.destination?.route == "group_chat/{groupId}" && current.arguments?.getString("groupId") == groupId) return@routeWhenFree
        show(AppTab.CHATS)
        navController.navigate("group_chat/$groupId")
    }

    // Same idea for a group chat notification: Chats, then the group on top of it (iOS d1844582 -
    // group notification taps land on the list the groups share with the chats).
    LaunchedEffect(pendingGroupId) {
        if (pendingGroupId != null) {
            openGroupChat(pendingGroupId)
            onPendingGroupHandled()
        }
    }

    // A group notification that names no local group (a "you were added" push, or a group push
    // this device could not resolve or ingest): the Chats list, where the new group appears once
    // the next sync lands - as specific as that tap can get (iOS d1844582). Better than a
    // group_chat/<blinded id> route that resolves to an empty, unusable thread.
    LaunchedEffect(pendingOpenGroups) {
        if (pendingOpenGroups) {
            routeWhenFree("chatsRoute") {
                closePostsScreens()
                show(AppTab.CHATS)
            }
            onPendingOpenGroupsHandled()
        }
    }

    // Wallet address-activity receipt ("Received X KAS" on a spending address) that names no one
    // address: Wallet, which shows the addresses and balances (iOS `.openProfile` -> show(.wallet)).
    LaunchedEffect(pendingWalletActivityKind) {
        val kind = pendingWalletActivityKind
        if (kind != null) {
            // "Received kUSDT": that token's Manage screen, on the Wallet tab (iOS 5b7c772c
            // TokenRoute / .openToken). The Wallet screen opens it once it is up.
            if (kind == com.kachat.app.services.tokens.TokenWallet.NOTIFICATION_KIND) {
                walletViewModel.openTokenRoute(com.kachat.app.services.tokens.WalletToken.KUSDT.id)
            }
            routeWhenFree("walletRoute") {
                closePostsScreens()
                show(AppTab.WALLET)
                // Portfolio, Cold Storage or Assets left open there makes room: the Wallet screen under it
                // opens the token (iOS 345a03c3, audit 2026-12-03 L9)
                if (kind == com.kachat.app.services.tokens.TokenWallet.NOTIFICATION_KIND) {
                    navController.popBackStack(AppTab.WALLET.route, inclusive = false)
                }
            }
            onPendingWalletActivityHandled()
        }
    }

    // A covenant's notification opens Covenants, on Wallet again since iOS 63daa3ed (Kaspa Hub's from 52d9b709):
    // MainActivity leaves it with [com.kachat.app.ui.screens.HubLinkRouter], taken below as a Hub card's link is, and
    // [show] pushes it on Wallet ([AppTab.insideRoute]).
    // A gift or invite of yours opened, or a gift request (iOS b4ca4a7b `GiftsRoute`, `GiftRequestRoute`; audit 2026-12-05-2
    // M2, L8): Wallet, which opens Kaspa Gifts or Gift Requests and takes the route. Whatever was pushed there makes room
    // (iOS `clearPushed`, audit 2026-12-05-2 L9).
    val pendingGifts by com.kachat.app.services.covenants.GiftsRoute.pending.collectAsState()
    val pendingGiftRequests by com.kachat.app.services.covenants.GiftRequestRoute.pending.collectAsState()
    // Only when one arrives with none waiting: with both pending, the one Wallet took first left the other set, and
    // popping again closed the first's screen (audit 2026-12-07 L31; Wallet now takes both in one pass too).
    val giftRouteWasPending = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    LaunchedEffect(pendingGiftRequests) {
        val anyPending = pendingGiftRequests
        val wasPending = giftRouteWasPending.getAndSet(anyPending)
        if (anyPending && !wasPending) {
            // Old Gift Requests rows: Gift Requests live on Profile's Referral Link now, so the row opens Profile, never
            // Wallet (iOS 1c54aa68, audit 2026-12-10-4 L6)
            routeWhenFree("walletRoute") {
                com.kachat.app.services.covenants.GiftRequestRoute.pending.value = false
                closePostsScreens()
                show(AppTab.PROFILE)
            }
        }
    }
    // Kaspa Gifts opens inside Covenants, where it lives (iOS 7d3fc478 `GiftsRoute.open()`, audit 2026-12-07-2 L14):
    // Wallet > Covenants since iOS 63daa3ed (`InsideTabRoute`). Taken here: Wallet leaves this route alone.
    LaunchedEffect(pendingGifts) {
        if (!pendingGifts) return@LaunchedEffect
        if (!com.kachat.app.services.covenants.GiftsRoute.pending.compareAndSet(true, false)) return@LaunchedEffect
        routeWhenFree("hubSection") {
            closePostsScreens()
            show(AppTab.COVENANTS)
            if (navController.currentDestination?.route != com.kachat.app.ui.screens.covenants.CovenantsRoutes.GIFTS) {
                navController.navigate(com.kachat.app.ui.screens.covenants.CovenantsRoutes.GIFTS) { launchSingleTop = true }
            }
        }
    }
    // The Kaspa Is on Hold banner tapped (iOS 0c5a227d `VaultsRoute`): Timed Vaults, on Wallet > Covenants
    val pendingVaults by com.kachat.app.ui.screens.covenants.VaultRoutes.vaults.collectAsState()
    LaunchedEffect(pendingVaults) {
        if (!pendingVaults) return@LaunchedEffect
        if (!com.kachat.app.ui.screens.covenants.VaultRoutes.vaults.compareAndSet(true, false)) return@LaunchedEffect
        routeWhenFree("hubSection") {
            closePostsScreens()
            show(AppTab.COVENANTS)
            if (navController.currentDestination?.route != com.kachat.app.ui.screens.covenants.CovenantsRoutes.WAITING_PERIODS) {
                navController.navigate(com.kachat.app.ui.screens.covenants.CovenantsRoutes.WAITING_PERIODS) { launchSingleTop = true }
            }
        }
    }
    // A reminder of an Inheritance Vault, or one left here that can be claimed (iOS 0c5a227d `InheritanceRoute`): Inheritance
    // Vaults, on Wallet > Covenants as Timed Vaults' route above
    val pendingInheritance by com.kachat.app.ui.screens.covenants.VaultRoutes.inheritance.collectAsState()
    LaunchedEffect(pendingInheritance) {
        if (!pendingInheritance) return@LaunchedEffect
        if (!com.kachat.app.ui.screens.covenants.VaultRoutes.inheritance.compareAndSet(true, false)) return@LaunchedEffect
        routeWhenFree("hubSection") {
            closePostsScreens()
            show(AppTab.COVENANTS)
            if (navController.currentDestination?.route != com.kachat.app.ui.screens.covenants.CovenantsRoutes.INHERITANCE) {
                navController.navigate(com.kachat.app.ui.screens.covenants.CovenantsRoutes.INHERITANCE) { launchSingleTop = true }
            }
        }
    }
    // A vault's payer with too little (iOS 0c5a227d `ManageAddressesRoute`): Manage Addresses, where Kaspa moves between them
    val pendingManageAddresses by com.kachat.app.ui.screens.covenants.VaultRoutes.manageAddresses.collectAsState()
    LaunchedEffect(pendingManageAddresses) {
        if (!pendingManageAddresses) return@LaunchedEffect
        if (!com.kachat.app.ui.screens.covenants.VaultRoutes.manageAddresses.compareAndSet(true, false)) return@LaunchedEffect
        routeWhenFree("walletRoute") {
            closePostsScreens()
            show(AppTab.WALLET)
            navController.navigate("manage_addresses") { launchSingleTop = true }
        }
    }
    // An invite of yours opened, with no opener's chat to show: Chats, whose Invite opens Invites, which lists it (iOS 7d3fc478
    // `InvitesRoute`, audit 2026-12-07-4 L4: Kaspa Gifts lists no invites). Chats takes the route.
    val pendingInvites by com.kachat.app.services.covenants.InvitesRoute.pending.collectAsState()
    LaunchedEffect(pendingInvites) {
        if (!pendingInvites) return@LaunchedEffect
        routeWhenFree("chatsRoute") {
            closePostsScreens()
            show(AppTab.CHATS)
            navController.popBackStack(AppTab.CHATS.route, inclusive = false)
        }
    }
    // A gift request's notification (iOS bf7867f7, audit 2026-12-07 L11): a request is a chat now, so the pot is read and
    // the asker's chat opens, else Chats. Cleared only once taken: clearing it first would cancel this effect.
    val pendingGiftRequestChat by com.kachat.app.services.covenants.GiftRequestChatRoute.pending.collectAsState()
    val giftRequestRouting: com.kachat.app.viewmodels.GiftRequestViewModel = androidx.hilt.navigation.compose.hiltViewModel()
    val giftRequestShellUpAt = remember { android.os.SystemClock.elapsedRealtime() }
    LaunchedEffect(pendingGiftRequestChat) {
        val target = pendingGiftRequestChat ?: return@LaunchedEffect
        // a cold start: the account's tabs settle first, then where the user is is taken (iOS 7612c310, audit 2026-12-08-6 L29)
        val sinceUp = android.os.SystemClock.elapsedRealtime() - giftRequestShellUpAt
        if (sinceUp in 0L until 1_000L) kotlinx.coroutines.delay(1_000L - sinceUp)
        fun place(): List<Any?> {
            val entry = navController.currentBackStackEntry
            return listOf(
                entry?.destination?.route, entry?.arguments?.getString("contactId"), entry?.arguments?.getString("groupId"),
                currentDockTab(), HubRouter.openSection.value,
            )
        }
        val here = place()
        val account = chatViewModel.activeAddress?.lowercase()
        val asker = runCatching { giftRequestRouting.manager.chatForPush(target) }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            .getOrNull()
        // somewhere else by now, or another account: left where they are (L29)
        if (chatViewModel.activeAddress?.lowercase() != account || place() != here) {
            com.kachat.app.services.covenants.GiftRequestChatRoute.pending.value = null
            return@LaunchedEffect
        }
        routeWhenFree("chatsRoute") {
            closePostsScreens()
            if (asker != null) {
                val current = navController.currentBackStackEntry
                val inThatChat = com.kachat.app.util.ConversationOwnership.isChatWith(current?.destination?.route, current?.arguments?.getString("contactId"), asker)
                if (!inThatChat) {
                    show(AppTab.CHATS)
                    navController.navigate("chat/$asker")
                }
            } else {
                show(AppTab.CHATS)
            }
        }
        com.kachat.app.services.covenants.GiftRequestChatRoute.pending.value = null
    }

    // ---------------------------------------------------------------------------------------
    // Links and pushes for the features back since iOS 148a5331: each shows its tab wherever it
    // lives, and the tab's screen consumes what is pending (iOS `KaPostsRoutes`,
    // `consumePendingNotificationRoute`).
    // ---------------------------------------------------------------------------------------

    // Who is signed in, for "your own @ opens the Profile tab" (iOS d089011f
    // `KaPostsDeepLink.openProfile`).
    val shellWalletAddress by walletViewModel.address.collectAsState()
    LaunchedEffect(shellWalletAddress) { com.kachat.app.ui.screens.KaPostsDeepLink.signedInAddress = shellWalletAddress }
    // A group @mention tapped in Profile's bell: Chats, then the group on top of it (iOS d089011f
    // `pendingGroupNavigation` + `.openGroup`).
    val pendingMentionGroup by com.kachat.app.ui.screens.MentionGroupRoute.pending.collectAsState()
    LaunchedEffect(pendingMentionGroup) {
        val groupId = pendingMentionGroup ?: return@LaunchedEffect
        com.kachat.app.ui.screens.MentionGroupRoute.pending.value = null
        openGroupChat(groupId)
    }

    // KaPost: a post, a profile, a pre-written post or the scheduled list opens the KaPost tab.
    val pendingKaPostTxId by com.kachat.app.ui.screens.KaPostsDeepLink.pendingPostTxId.collectAsState()
    val pendingKaPostProfile by com.kachat.app.ui.screens.KaPostsDeepLink.pendingProfileAddress.collectAsState()
    val pendingKaPostCompose by com.kachat.app.ui.screens.KaPostsDeepLink.pendingComposeText.collectAsState()
    val pendingKaPostScheduled by com.kachat.app.ui.screens.KaPostsDeepLink.pendingOpenScheduled.collectAsState()
    LaunchedEffect(pendingKaPostTxId, pendingKaPostProfile, pendingKaPostCompose, pendingKaPostScheduled, kaPostsOn) {
        // "" is the tab-only sentinel (a notification with no post): Profile's bell takes those.
        if (pendingKaPostTxId == "") com.kachat.app.ui.screens.KaPostsDeepLink.pendingPostTxId.value = null
        // Posts switched off: its links, pushes and @mentions don't open, and nothing waits to
        // open when it's turned back on (iOS 09c9e601, audit 2026-11-28 M2)
        if (!kaPostsOn) {
            com.kachat.app.ui.KaPostsFeature.clearPending()
            return@LaunchedEffect
        }
        val wantsKaPost = !pendingKaPostTxId.isNullOrEmpty() || pendingKaPostProfile != null ||
            pendingKaPostCompose != null || pendingKaPostScheduled
        if (wantsKaPost) {
            // Over another tab (your own post on Profile), a post open there closes first; over Posts itself
            // its screen decides, so a link inside a thread opens on top of it (iOS 345a03c3 `openPosts`,
            // audit 2026-12-03 M8).
            // a route into Posts: what it set waits for it, never dropped as a route out's (audit 2026-12-08 L29)
            routeWhenFree("postsRoute") {
                if (currentDockTab() != AppTab.KAPOSTS) closePostsScreens(routesOut = false)
                show(AppTab.KAPOSTS)
            }
        }
    }
    // A push naming no post, or a wallet row asking for the bell: Profile, whose bell opens.
    val pendingBell by com.kachat.app.ui.screens.NotificationsRoute.pending.collectAsState()
    val pendingKaPostBell by com.kachat.app.ui.screens.KaPostsDeepLink.pendingOpenNotifications.collectAsState()
    LaunchedEffect(pendingBell, pendingKaPostBell) {
        if (pendingBell || pendingKaPostBell) {
            // Settings over Profile holding something that can't be closed (a backup, a send): the bell waits for it,
            // never popping it (iOS 7612c310 `openBellFromRoute`, audit 2026-12-08-6 M11)
            routeWhenFree("bellRoute") {
                // the bell stays if it's up: it's where this goes (iOS bf7867f7, audit 2026-12-07 L16)
                com.kachat.app.ui.screens.KaPostsDock.closeCoversKeepingBell.tryEmit(Unit)
                // a wallet-only account's own tab (iOS 5.6 `showNotifications`)
                if (com.kachat.app.services.WalletOnly.isOn) {
                    com.kachat.app.ui.screens.NotificationsRoute.pending.value = false
                    com.kachat.app.ui.screens.KaPostsDeepLink.pendingOpenNotifications.value = false
                    show(AppTab.NOTIFICATIONS)
                } else show(AppTab.PROFILE)
            }
        }
    }
    // A public room from a link, a banner or a push: Chats, whose list joins it if need be and
    // opens it (`PublicRoomHandoffEffect`). Covers over KaPost close first (iOS `.openPublicChat`).
    val pendingRoom by BroadcastDeepLink.pendingChannel.collectAsState()
    LaunchedEffect(pendingRoom) {
        if (pendingRoom != null) {
            // a chat open under a send that's running isn't popped for it: once it's over (audit 2026-12-08-6 M10)
            routeWhenFree("chatsRoute") {
                com.kachat.app.ui.screens.KaPostsDock.closeCovers.tryEmit(Unit)
                show(AppTab.CHATS)
            }
        }
    }
    // A Kaspa Hub card's link (`.../hub/<slug>`, iOS 961fc05a `.openHubSection`): that
    // card, wherever it lives. A post or profile open over KaPost, where most card links are
    // tapped, closes first, or the card opened under it (audit 2026-11-25 L1).
    val pendingHubCard by com.kachat.app.ui.screens.HubLinkRouter.pending.collectAsState()
    LaunchedEffect(pendingHubCard) {
        val tab = pendingHubCard ?: return@LaunchedEffect
        com.kachat.app.ui.screens.HubLinkRouter.consume()
        // a section (or a chat) never swapped from under a send that's running: once it's over (iOS 7612c310
        // `openHubSection`, audit 2026-12-08-6 L32, M7)
        routeWhenFree("hubSection") {
            com.kachat.app.ui.screens.KaPostsDock.closeCovers.tryEmit(Unit)
            show(tab)
        }
    }
    // A bot challenge (a KaPost card, a kachatchess:// link): KaPlay, which opens Chess and the
    // bot. Covers over KaPost close first (iOS `.openGames`). A challenge waiting from a cold
    // start is taken the same way.
    LaunchedEffect(Unit) {
        if (com.kachat.app.services.chess.ChessBotLinkRouter.challenge.value != null) show(AppTab.GAMES)
        com.kachat.app.services.chess.ChessBotLinks.openGames.collect {
            routeWhenFree("hubSection") {
                com.kachat.app.ui.screens.KaPostsDock.closeCovers.tryEmit(Unit)
                show(AppTab.GAMES)
            }
        }
    }
    // An arcade score challenge (a KaPost card's Play, a kachatarcade:// link; iOS 518fdc8c
    // `ArcadeLinkRouter.open`): KaPlay, which opens the game. One waiting from a cold start too.
    LaunchedEffect(Unit) {
        if (com.kachat.app.services.arcade.ArcadeLinkRouter.challenge.value != null) show(AppTab.GAMES)
        com.kachat.app.services.arcade.ArcadeLinkRouter.openGames.collect {
            routeWhenFree("hubSection") {
                com.kachat.app.ui.screens.KaPostsDock.closeCovers.tryEmit(Unit)
                // Already on one of KaPlay's pages: going to the tab would pop them, a game included;
                // ArcadeChallengeRouting below takes it from there (audit 2026-11-24 #11).
                if (navController.currentDestination?.route !in com.kachat.app.ui.screens.arcade.ArcadeRoutes.kaPlayPages) show(AppTab.GAMES)
            }
        }
    }
    // A challenge past a page over KaPlay's tab: closes an arcade game's home or Chess's pages
    // for it, or holds it while a game is on (iOS 518fdc8c GamesView, audit 2026-11-24 #11).
    com.kachat.app.ui.screens.arcade.ArcadeChallengeRouting(navController)
    // The .kachat tab: Claim a Name / Get a .kachat name (the tab itself), kapay://market (its
    // Marketplace) and a name from a notification (its page). The screen takes the last two.
    val pendingKachatTab by KachatDeepLink.pendingTab.collectAsState()
    val pendingKachatMarket by KachatDeepLink.pendingMarketplace.collectAsState()
    val pendingKachatName by KachatDeepLink.pendingName.collectAsState()
    LaunchedEffect(pendingKachatTab, pendingKachatMarket, pendingKachatName) {
        if (pendingKachatTab) KachatDeepLink.pendingTab.value = false
        val wantsNames = pendingKachatTab || pendingKachatMarket ||
            (pendingKachatName != null && com.kachat.app.services.kachatnames.KachatNamesService.isLaunched)
        if (wantsNames) {
            routeWhenFree("hubSection") {
                com.kachat.app.ui.screens.KaPostsDock.closeCovers.tryEmit(Unit)
                show(AppTab.KACHAT_NAMES)
            }
        }
    }
    // A tab tapped on the dock copy over KaPost's full-screen screens (iOS `.kaPostsSelectDockTab`).
    LaunchedEffect(Unit) {
        com.kachat.app.ui.screens.KaPostsDock.tabRequests.collect { route ->
            AppTab.fromRoute(route)?.let { show(it) }
        }
    }
    // A gift or invite of yours someone opened, tapped (iOS 46d49917, owner 2026-12-07): the chat holding the opening's row,
    // where Accept or Reject is, once the gifts have been read (a few seconds at most); a gift come back, or no chat yet,
    // still opens Kaspa Gifts. Cleared only once taken, as the request's route is.
    val pendingGiftOpenedChat by com.kachat.app.services.covenants.GiftOpenedChatRoute.pending.collectAsState()
    // when this signed-in shell came up: a tap taken just after a sign-in lets the new tabs settle first, or where the user
    // "is" was taken before they did (iOS 7d3fc478 `openGiftNotification`, audit 2026-12-08 L27)
    val shellUpAt = remember { android.os.SystemClock.elapsedRealtime() }
    LaunchedEffect(pendingGiftOpenedChat) {
        val target = pendingGiftOpenedChat ?: return@LaunchedEffect
        val sinceUp = android.os.SystemClock.elapsedRealtime() - shellUpAt
        if (sinceUp in 0L until 1_000L) kotlinx.coroutines.delay(1_000L)
        // up to 25 s, by the opening's transaction or by whoever the push's outputs name: the reads that file its row may
        // still be going, and a few seconds sent the giver to Kaspa Gifts (iOS 7d3fc478 `openOpenersChat`, audit 2026-12-07-2
        // M1). Their chat deleted or blocked: Kaspa Gifts at once.
        // For this account only, and only while the user stays where they were when they tapped: going into another chat,
        // tab or Hub section ends the wait, never replaced 10 s later (iOS 7d3fc478 `GiftLinkWatch.Place`, audits 2026-12-07-3
        // M1, 2026-12-07-4 M5). With no opener named (a bell row, a push without outputs) it looks once and falls back at
        // once. An invite falls back to Chats' Invites, which lists it (L4).
        fun place(): List<Any?> {
            val entry = navController.currentBackStackEntry
            return listOf(
                entry?.destination?.route, entry?.arguments?.getString("contactId"), entry?.arguments?.getString("groupId"),
                currentDockTab(), HubRouter.openSection.value,
            )
        }
        val here = place()
        val account = chatViewModel.activeAddress?.lowercase()
        // a wallet-only account has no chat with the opener to wait for: Kaspa Gifts at once (iOS 8004db51, audit 2026-12-16 WO-9)
        val tries = if (com.kachat.app.services.WalletOnly.isOn) 0
            else if (target.opener == null) 1 else com.kachat.app.services.covenants.GiftLinkWatchRules.OPENER_CHAT_TRIES
        var chat: String? = null
        var leftOff = false
        for (attempt in 0 until tries) {
            if (chatViewModel.activeAddress?.lowercase() != account || place() != here) {
                leftOff = true
                break
            }
            val found = runCatching { chatViewModel.giftOpenersChat(target.txId, target.opener) }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                .getOrNull()
            if (found is com.kachat.app.repository.ChatRepository.OpenersChat.Found) chat = found.contactId
            if (chat != null || found == com.kachat.app.repository.ChatRepository.OpenersChat.Gone) break
            if (attempt + 1 < tries) kotlinx.coroutines.delay(500L)
        }
        // the user went elsewhere, or another account signed in, meanwhile: nothing opens over where they are now
        if (leftOff || chatViewModel.activeAddress?.lowercase() != account || place() != here) {
            com.kachat.app.services.covenants.GiftOpenedChatRoute.pending.value = null
            return@LaunchedEffect
        }
        val openersChat = chat
        if (openersChat != null) {
            // never from under a send that's running: once it's over (iOS 7612c310, audit 2026-12-08-6 M10)
            routeWhenFree("chatsRoute") {
                closePostsScreens()
                val current = navController.currentBackStackEntry
                val inThatChat = com.kachat.app.util.ConversationOwnership.isChatWith(current?.destination?.route, current?.arguments?.getString("contactId"), openersChat)
                if (!inThatChat) {
                    show(AppTab.CHATS)
                    navController.navigate("chat/$openersChat")
                }
            }
        } else if (target.isInvite) {
            com.kachat.app.services.covenants.InvitesRoute.pending.value = true
        } else {
            com.kachat.app.services.covenants.GiftsRoute.pending.value = true
        }
        com.kachat.app.services.covenants.GiftOpenedChatRoute.pending.value = null
    }

    // Done in Trestly: back to the top of the Wallet tab (iOS: Manage kUSDT, Manage Addresses and
    // the sheet close). WalletScreen closes its own; a page pushed over Wallet goes here.
    LaunchedEffect(Unit) {
        com.kachat.app.ui.screens.tokens.TrestlyRoute.done.collect {
            if (navController.currentDestination?.route in walletPushedRoutes) {
                val home = if (AppTab.WALLET in DockLayout.dock.value) AppTab.WALLET.route else AppTab.HUB.route
                navController.popBackStack(home, inclusive = false)
            }
        }
    }
    // KaPost is on screen (its dock slot, or open in Kaspa Hub): its background sweep pages only then.
    LaunchedEffect(currentTopRoute, hubOpenSection) {
        com.kachat.app.ui.screens.KaPostsDock.onScreen.value =
            currentTopRoute == AppTab.KAPOSTS.route ||
                (currentTopRoute == AppTab.HUB.route && hubOpenSection == AppTab.KAPOSTS)
    }
    // A game's Done falls back to the KaPlay tab, wherever it lives.
    SideEffect {
        KaPlayRoutes.gamesTabRoute = if (AppTab.GAMES in dockTabs) AppTab.GAMES.route else AppTab.HUB.route
    }
    // The tab on screen left the dock: Chats, as Kaspa Hub has no screen of its own (iOS `onChange(layout.dock)`).
    LaunchedEffect(dockTabs) {
        val onTab = AppTab.fromRoute(navController.currentDestination?.route) ?: return@LaunchedEffect
        if (onTab !in dockTabs) {
            // Kaspa Hub is a menu, with no screen of its own to land on: Chats (iOS bfb902b7); a wallet-only account's
            // Wallet (iOS 5.6)
            show(if (com.kachat.app.services.WalletOnly.isOn) AppTab.WALLET else AppTab.CHATS)
        }
    }
    // A section closed (Kasshi's X, Back): Kaspa Hub's own page shows (iOS 63daa3ed, owner 2026-12-10). Only a section
    // shown with Kaspa Hub off the dock (iOS's `sectionWithoutHub` cover) goes back to the tab you came from
    // (iOS bfb902b7 `tabBeforeHub`): there's no page to land on.
    LaunchedEffect(hubOpenSection) {
        if (hubOpenSection != null) return@LaunchedEffect
        if (navController.currentDestination?.route != AppTab.HUB.route) return@LaunchedEffect
        val dock = DockLayout.dock.value
        if (AppTab.HUB in dock) return@LaunchedEffect
        val back = tabBeforeHub.takeIf { it in dock && it != AppTab.HUB }
            ?: AppTab.CHATS.takeIf { it in dock }
            ?: dock.firstOrNull { it != AppTab.HUB }
            ?: return@LaunchedEffect
        navigateToTab(navController, back.route)
    }

    // A "Received" receipt that named one of your addresses: that address's History, in a sheet
    // over whatever tab is showing (iOS 13046ad). MainActivity holds the address until this shell
    // exists, so a cold start (still on the loading route when the tap arrived) lands here too -
    // iOS's OwnAddressRoute.pending.
    var ownAddressSheet by remember { mutableStateOf<String?>(null) }
    // A K Explorer link (iOS bfb902b7 `ExplorerDeepLink.open`): the sheets and KaPost's covers
    // close first, or the Explorer would open behind them, then the Explorer, wherever it lives,
    // takes the waiting page. One waiting from a cold start too.
    LaunchedEffect(Unit) {
        if (com.kachat.app.services.explorer.ExplorerDeepLink.pending.value != null) show(AppTab.EXPLORER)
        com.kachat.app.services.explorer.ExplorerDeepLink.opens.collect {
            // never from under a send that's running: once it's over (iOS 7612c310, audit 2026-12-08-6 L32)
            routeWhenFree("hubSection") {
                ownAddressSheet = null
                com.kachat.app.ui.screens.KaPostsDock.closeCovers.tryEmit(Unit)
                show(AppTab.EXPLORER)
            }
        }
    }
    // The Welcome Guide first: a Received notification tapped during it waits for it, as payment and gift links do, and
    // is taken once it's gone (iOS 7d3fc478, audit 2026-12-08-2 L26). The gift link's hold, read here.
    val ownAddressGuidePending by walletViewModel.pendingWelcomeGuide.collectAsState()
    val ownAddressGuideMarker by walletViewModel.onboardingWizardPending.collectAsState()
    val ownAddressHeld = ownAddressGuidePending || ownAddressGuideMarker != false ||
        currentTopRoute?.startsWith("welcome_guide") == true
    LaunchedEffect(pendingOwnAddress, ownAddressHeld) {
        val address = pendingOwnAddress
        if (address != null && !ownAddressHeld) {
            closePostsScreens()
            ownAddressSheet = address
            onPendingOwnAddressHandled()
        }
    }
    // A bell "Received" / "Balance increased" row that carries its address: the same sheet
    // (iOS 95e2cba, OwnAddressRoute.pending + .openOwnAddress).
    val pendingBellOwnAddress by OwnAddressRoute.pending.collectAsState()
    LaunchedEffect(pendingBellOwnAddress, ownAddressHeld) {
        val address = pendingBellOwnAddress ?: return@LaunchedEffect
        if (ownAddressHeld) return@LaunchedEffect
        closePostsScreens()
        ownAddressSheet = address
        OwnAddressRoute.pending.value = null
    }
    ownAddressSheet?.let { address ->
        // keyed so a second tap on another address resolves afresh rather than reusing the first
        key(address) {
            // One of a KasSigner account's addresses (Cold Storage, back from KaPay): its own
            // History sheet; the chatting and spending addresses keep theirs.
            val coldStorageVm: com.kachat.app.viewmodels.ColdStorageViewModel = hiltViewModel()
            var isCold by remember { mutableStateOf<Boolean?>(null) }
            LaunchedEffect(address) {
                isCold = runCatching { coldStorageVm.isOwnColdAddress(address) }.getOrDefault(false)
            }
            when (isCold) {
                true -> com.kachat.app.ui.screens.coldstorage.ColdStorageAddressHistorySheet(
                    address = address,
                    onDone = { ownAddressSheet = null },
                    viewModel = coldStorageVm,
                )
                false -> OwnAddressHistorySheet(
                    address = address,
                    walletViewModel = walletViewModel,
                    onOpenChat = { contact ->
                        ownAddressSheet = null
                        navController.navigate("chat/$contact")
                    },
                    onDismiss = { ownAddressSheet = null },
                )
                null -> Unit
            }
        }
    }

    // Incoming system-share (text/link/image shared from another app — see MainActivity.
    // handleShareIntent): a direct-share pick carries the chosen conversation and opens the
    // in-place compose sheet directly; a plain "KaChat" share target lands on the Chats list,
    // whose banner asks the user to pick the chat, and the thread they open hands the share to
    // the same sheet.
    val pendingShare by com.kachat.app.services.ShareIntake.pending.collectAsState()
    LaunchedEffect(pendingShare) {
        val share = pendingShare ?: return@LaunchedEffect
        // a wallet-only account has no chats: said, never taken for sent (iOS 5.6, audit 2026-12-16 WO-3)
        if (com.kachat.app.services.WalletOnly.isOn) {
            com.kachat.app.services.ShareIntake.pending.value = null
            com.kachat.app.services.WalletOnlyRoutes.sayCantOpen()
            return@LaunchedEffect
        }
        if (share.targetContactId != null) {
            // Direct-share pick: the conversation is already known, so go straight to the in-place
            // compose sheet (matching iOS's share extension) instead of dropping the user into the
            // chat with a silently pre-filled composer.
            com.kachat.app.services.ShareIntake.pending.value = null
            if (!share.isExpired()) {
                com.kachat.app.services.ShareIntake.compose.value = com.kachat.app.services.ShareCompose(
                    contactId = share.targetContactId,
                    text = share.text,
                    imageUris = share.imageUris
                )
            }
        } else {
            // Untargeted: surface the Chats list wherever the user currently is; whichever chat
            // the user opens next hands the share to the same compose sheet.
            routeWhenFree("chatsRoute") {
                closePostsScreens()
                show(AppTab.CHATS)
            }
        }
    }

    // The in-place share compose sheet, rendered above the whole shell so it survives whatever
    // screen is underneath (see ShareComposeSheet).
    val shareCompose by com.kachat.app.services.ShareIntake.compose.collectAsState()
    shareCompose?.let { compose ->
        ShareComposeSheet(
            share = compose,
            onOpenChat = { contactId -> navController.navigate("chat/$contactId") },
            onDismiss = { com.kachat.app.services.ShareIntake.compose.value = null },
            chatViewModel = chatViewModel
        )
    }

    // Someone's profile link (kachat://profile/<address>, https://share.kdigitalfreedom.app/u/<address>, or a
    // tapped KaChat Profile card). It opens User Info for anyone - contact or not - with Open Chat
    // one tap away and their name and avatar to check who the link is for before writing to them
    // (iOS 81df734). Your own shows your own card, and you are never added as your own contact
    // (iOS 95f50ca); a stranger's card or link saves nothing. A link from outside the app with
    // `chat=1` (KaPost's Chat button) opens the 1:1 chat itself, started if need be, the way the
    // Addresses screen's Chat does (iOS 724d477) - but not for your own address, which has no
    // chat with itself.
    val pendingProfile by com.kachat.app.ui.screens.ProfileDeepLink.pending.collectAsState()
    LaunchedEffect(pendingProfile) {
        val link = pendingProfile ?: return@LaunchedEffect
        com.kachat.app.ui.screens.ProfileDeepLink.consumePending()
        // KaPost's screens are full-screen covers: they close so the chat or card shows.
        com.kachat.app.ui.screens.KaPostsDock.closeCovers.tryEmit(Unit)
        val address = link.address
        val mine = walletViewModel.address.value
        // A link from outside may open (and so save) only someone already known: a saved
        // contact's first message rings as an ordinary chat, skipping Message Requests and Who
        // Can Message You?. A stranger's link opens User Info and saves nothing (iOS audit
        // 2026-11-24 #20); KaPost's own Chat button opens the chat as before.
        val known = chatViewModel.isKnownChatPartner(address)
        // A bot's link (its Share, iOS 63daa3ed, owner 2026-12-10) opens its chat: a bot has no profile to see first, and
        // starting it is safe (it's added to Chats, iOS 1e5ef6ca). One that can't be messaged here opens User Info, as anyone's.
        val bot = com.kachat.app.models.KaChatBot.bot(address)?.takeIf { it.unavailableReasonRes == null }
        val botName = bot?.let { com.kachat.app.models.KaChatBot.name(it.address) }
        // pushed over what's open (the chat it was tapped in stays under it), but never over a send that's running: once
        // it's over (iOS 7612c310, audit 2026-12-08-6 L34, M10)
        routeWhenFree("openChat") {
            when {
                mine != null && mine.equals(address, ignoreCase = true) ->
                    navController.navigate("chat_info/$mine")
                bot != null && botName != null ->
                    chatViewModel.openBotChat(bot, botName) { navController.navigate("chat/$it") }
                link.openChat && (known || !link.external) -> chatViewModel.openProfile(address) { navController.navigate("chat/$it") }
                known -> chatViewModel.openProfile(address) { navController.navigate("chat_info/$it") }
                else -> navController.navigate("chat_info/$address")
            }
        }
    }

    // Shows the Welcome Guide automatically the first time this shell renders after an account is
    // added — whether created or imported — see `WalletViewModel.pendingWelcomeGuide`. Always shown
    // on create/import, independent of the "show setup guides" setting.
    val pendingWelcomeGuide by walletViewModel.pendingWelcomeGuide.collectAsState()
    // Guards the interrupted-run re-presenter below against racing the auto-present:
    // markOnboardingWizardPending() persists BEFORE the navigation composes, so the marker
    // flow could re-fire that effect while the top route was still the old tab page - which
    // stacked a SECOND welcome_guide under the first and made a fresh import walk the whole
    // wizard twice. Once auto-presented, re-presenting is only ever a next-launch concern.
    var welcomeGuidePresentedThisSession by remember { mutableStateOf(false) }
    LaunchedEffect(pendingWelcomeGuide) {
        if (pendingWelcomeGuide) {
            welcomeGuidePresentedThisSession = true
            // Onboarding runs are unskippable end to end - a run only completes at Finish, and
            // this persisted marker re-presents an interrupted run at next launch.
            walletViewModel.markOnboardingWizardPending()
            // held until the guide is up: the flags above settle a moment later (iOS e15d1503)
            com.kachat.app.ui.screens.WelcomeGuideRun.isOnboardingRunPending = true
            // no starter tips in the guide's launch (iOS 63daa3ed `StarterTips.heldThisLaunch`)
            com.kachat.app.ui.screens.StarterTips.heldThisLaunch = true
            navController.navigate("welcome_guide?onboarding=true")
            walletViewModel.consumePendingWelcomeGuide()
        }
    }

    // Interrupted first run: the auto-present trigger above is in-memory only and lost on
    // relaunch, so the persisted marker re-presents the guide until it's genuinely finished,
    // replaying the whole onboarding run from the top (still unskippable).
    val onboardingWizardPendingMarker by walletViewModel.onboardingWizardPending.collectAsState()
    // A hold with no wizard behind it would strand the account unsynced forever. Once the guide
    // is neither pending nor on screen, lift it.
    LaunchedEffect(pendingWelcomeGuide, currentTopRoute) {
        if (!pendingWelcomeGuide && currentTopRoute?.startsWith("welcome_guide") != true) {
            chatViewModel.releaseOnboardingHoldIfIdle()
        }
    }

    LaunchedEffect(onboardingWizardPendingMarker, pendingWelcomeGuide, currentTopRoute) {
        if (pendingWelcomeGuide || welcomeGuidePresentedThisSession) return@LaunchedEffect
        if (currentTopRoute == null) return@LaunchedEffect
        // Finish clears the marker asynchronously and pops at once, so the marker can still read
        // true when the top route changes back: a guide this session has shown (re-presented
        // below, or restored with a killed app's back stack) must count, or Finish starts it again.
        if (currentTopRoute.startsWith("welcome_guide")) {
            if (onboardingWizardPendingMarker == true) welcomeGuidePresentedThisSession = true
            return@LaunchedEffect
        }
        if (onboardingWizardPendingMarker == true) {
            welcomeGuidePresentedThisSession = true
            com.kachat.app.ui.screens.WelcomeGuideRun.isOnboardingRunPending = true
            com.kachat.app.ui.screens.StarterTips.heldThisLaunch = true
            navController.navigate("welcome_guide?onboarding=true")
        }
    }

    // A wallet-only account has no Chats to ask for notifications from: asked here once the Welcome Guide is done (iOS 5.6
    // `askForNotificationsWhenWalletOnly`)
    val shellActivityContext = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(pendingWelcomeGuide, onboardingWizardPendingMarker, currentTopRoute) {
        if (!com.kachat.app.services.WalletOnly.isOn) return@LaunchedEffect
        if (pendingWelcomeGuide || onboardingWizardPendingMarker != false || currentTopRoute == null || currentTopRoute.startsWith("welcome_guide")) return@LaunchedEffect
        (shellActivityContext.findFragmentActivity() as? com.kachat.app.MainActivity)?.maybeRequestNotificationPermission()
    }

    // A gift link, from anywhere: a new account's waits for its Welcome Guide (iOS bbb15042
    // `KaspaGiftLinkPresenter`), and until it's known whether one is still to come.
    com.kachat.app.ui.screens.covenants.KaspaGiftLinkHost(
        isHeld = pendingWelcomeGuide || onboardingWizardPendingMarker != false || currentTopRoute?.startsWith("welcome_guide") == true,
        walletViewModel = walletViewModel,
    )

    // A payment request tapped, pasted or opened from outside the app (iOS c6851d6
    // PaymentRequestSheetPresenter): Send Kaspa with it filled in, or your own to copy or share.
    // A new account's waits for its Welcome Guide, as a gift link does (iOS 7d3fc478, audit 2026-12-08 L30).
    com.kachat.app.ui.screens.PaymentRequestSheetHost(
        walletViewModel = walletViewModel,
        chatViewModel = chatViewModel,
        isHeld = pendingWelcomeGuide || onboardingWizardPendingMarker != false || currentTopRoute?.startsWith("welcome_guide") == true,
    )

    // A payment still waiting, from its banner or its row in the bell: its Raise the Fee over whatever is up (iOS 47463893
    // `SlowSends.open`).
    com.kachat.app.ui.screens.SlowSendsHost()

    // Get a Username, then Find People to Talk To, when K opens (iOS 63daa3ed `StarterTipsPresenter`, owner 2026-12-10):
    // never in the Welcome Guide's launch, nor over anything iOS presents over its tabs - a sheet, a dialog, a full-screen
    // page (as a route or drawn in place), another panel or the accounts menu.
    val starterTipsView = androidx.compose.ui.platform.LocalView.current
    val opensAreHeld = pendingWelcomeGuide || onboardingWizardPendingMarker != false || currentTopRoute?.startsWith("welcome_guide") == true
    val nothingOverTabs: () -> Boolean = {
        val routes = navController.currentBackStack.value.map { it.destination.route }
        com.kachat.app.ui.screens.StarterTipsRules.screenIsFree(
            windowFocused = starterTipsView.hasWindowFocus(),
            panelUp = com.kachat.app.ui.components.PanelPresence.isAnyUp,
            accountMenuUp = showAccountMenu,
            presentedRoute = navController.currentDestination?.route.let { it in iosPresentedRoutes || it?.startsWith("welcome_guide") == true },
            presentedCover = com.kachat.app.ui.screens.DockCover.presented ||
                com.kachat.app.ui.screens.KaPostsDock.threadOpen ||
                // a section full screen with Kaspa Hub off the dock (iOS `NoHubSectionCover`, a full-screen cover)
                (hubInFront(routes) && AppTab.HUB !in DockLayout.dock.value),
            chatOpen = navController.currentDestination?.route in openChatRoutes,
            typing = androidx.core.view.ViewCompat.getRootWindowInsets(starterTipsView)
                ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true,
        )
    }
    // Before them, the backup while it's owed, each time K opens (iOS f4e704f4 `BackupReminderPresenter`, owner 2026-12-25)
    com.kachat.app.ui.screens.BackupReminderHost(
        viewModel = walletViewModel,
        isHeld = opensAreHeld,
        currentRoute = currentTopRoute,
        screenIsFree = nothingOverTabs,
        onBackUp = { navController.navigate("account_backup") },
        onCheck = { navController.navigate("backup_hygiene") },
    )
    // Kaspa found on another wallet's addresses of the same words, offered (iOS 79dc29e8 `OtherWalletPresenter`)
    com.kachat.app.ui.screens.OtherWalletHost(
        viewModel = walletViewModel,
        isHeld = opensAreHeld,
        currentRoute = currentTopRoute,
        screenIsFree = nothingOverTabs,
    )
    com.kachat.app.ui.screens.StarterTipsHost(
        isHeld = opensAreHeld,
        screenIsFree = nothingOverTabs,
        onClaimUsername = { KachatDeepLink.pendingTab.value = true },
        onFindPublicChats = {
            com.kachat.app.ui.screens.AddPublicChatRoute.pending.value = true
            routeWhenFree("chatsRoute") {
                closePostsScreens()
                show(AppTab.CHATS)
            }
        },
    )

    // ---------------------------------------------------------------------------------------
    // Badges (iOS `AppTabBadge`): Profile adds up every notification behind its bell (KaPost's
    // and the wallet's), Chats its chats' and groups' unread messages (not the rooms': their count
    // is on the Chats / Public Chats button beside KaChat's title, iOS 961fc05a, owner
    // 2026-11-25), and Kaspa Hub what the tabs inside it hold. The rest show none. The app icon is
    // Chats' count plus bell-on rooms plus KaPost's unseen activity (iOS `AppTabBadge.appIconCount`).
    // ---------------------------------------------------------------------------------------
    val badgesVm: ShellBadgesViewModel = hiltViewModel()
    val profileBadge by badgesVm.profileCount.collectAsState()
    val roomsBadge by badgesVm.roomsCount.collectAsState()
    val kaPostsUnseen by badgesVm.kaPostsUnseen.collectAsState()
    // Not in the background: these re-run the whole chat and group lists on every database
    // write, for a dock nobody sees (audit 2026-11-25 R6). Nothing else reads the icon count.
    val dockChatsUnread by chatViewModel.chatListUnreadCount.collectAsStateWhileStarted()
    val dockGroupsUnread by chatViewModel.groupsUnreadCount.collectAsStateWhileStarted()
    // The wallet's notification store is a singleton keyed per wallet internally; reload whenever
    // the active account changes so a switch never leaves the previous account's count showing.
    val dockNotifVm: com.kachat.app.viewmodels.NotificationCenterViewModel = hiltViewModel()
    val dockNotifAddress by walletViewModel.address.collectAsState()
    LaunchedEffect(dockNotifAddress) {
        dockNotifVm.store.reloadIfNeeded()
    }
    // Wallet's dot: your usernames in grace (iOS b49a021d `DockBadgeSync`, owner 2026-11-27),
    // loaded here so it shows from any tab - on appear (each sign-in rebuilds the shell), on every
    // registry change, and when the app comes back.
    val expiredNamesVm: com.kachat.app.ui.screens.KachatExpiredNamesViewModel = hiltViewModel()
    val expiredNames by expiredNamesVm.model.expired.collectAsState()
    val kachatNamesRevision by expiredNamesVm.model.revision.collectAsState()
    // bumped each time the app comes back to the foreground
    var expiredNamesComeBacks by remember { mutableIntStateOf(0) }
    LaunchedEffect(dockNotifAddress, kachatNamesRevision, expiredNamesComeBacks) { expiredNamesVm.model.load() }
    val expiredNamesLifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(expiredNamesLifecycle) {
        var started = false
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_START) {
                // the first start is the appear above; later ones are the app coming back
                if (started) expiredNamesComeBacks++
                started = true
            }
        }
        expiredNamesLifecycle.lifecycle.addObserver(observer)
        onDispose { expiredNamesLifecycle.lifecycle.removeObserver(observer) }
    }
    // Settings > Customization > Show Profile Badge (iOS 09c9e601, owner 2026-11-28): off,
    // Profile's dock icon shows no number; the bell inside Profile and the app icon still count.
    val profileBadgeShown by DockLayout.profileBadgeShown.collectAsState()
    val vaultManager = hiltViewModel<com.kachat.app.viewmodels.WaitingPeriodViewModel>().manager
    val vaultHoldCount = com.kachat.app.ui.screens.covenants.rememberVaultHoldCount(vaultManager)
    // an Inheritance Vault that's over, theirs or left to them (iOS 0c5a227d `AppTabBadge`, audit 2026-12-17 I2)
    val inheritanceReadyCount = com.kachat.app.ui.screens.covenants.rememberInheritanceReadyCount()
    fun badgeCount(tab: AppTab): Int = when (tab) {
        AppTab.PROFILE -> if (profileBadgeShown) profileBadge else 0
        // a wallet-only account has them on the dock (iOS 5.6 `AppTabBadge`)
        AppTab.NOTIFICATIONS -> profileBadge
        AppTab.CHATS -> dockChatsUnread + dockGroupsUnread
        // a name of yours expired and is in grace: a red dot until it's renewed or lapses; and Kaspa on hold to send from a
        // Timed Vault, until it leaves or is cancelled (iOS 0c5a227d `AppTabBadge`)
        AppTab.WALLET -> expiredNames.size + vaultHoldCount + inheritanceReadyCount
        // the sections switched on only (iOS 09c9e601 `visibleHub`)
        AppTab.HUB -> hubTabs.sumOf { if (it == AppTab.HUB || it in hubHidden) 0 else badgeCount(it) }
        else -> 0
    }
    val chatsBadgeTotal = dockChatsUnread + dockGroupsUnread
    LaunchedEffect(chatsBadgeTotal, roomsBadge, kaPostsUnseen, kaPostsOn) {
        // Posts switched off: its activity doesn't count (iOS 09c9e601 `appIconCount`)
        AppIconBadge.update(chatsBadgeTotal + roomsBadge + if (kaPostsOn) kaPostsUnseen else 0)
    }

    // Which tab the glass pill sits under. The tab you are IN, the way iOS's tab bar keeps the tab
    // that pushed a screen lit: a dock tab's own route lights itself; a pushed screen lights the
    // nearest dock tab under it on the stack, else the tab it belongs to - and when that tab lives
    // in Kaspa Hub, the Hub.
    val selectedDockIndex = run {
        val direct = localTabOrder.indexOfFirst { tab ->
            currentDestination?.hierarchy?.any { it.route == tab.route } == true
        }
        if (direct >= 0) return@run direct
        val underneath = dockBackStack.asReversed().drop(1).firstNotNullOfOrNull { entry ->
            localTabOrder.indexOfFirst { it.route == entry.destination.route }.takeIf { it >= 0 }
        }
        if (underneath != null) return@run underneath
        val owner = dockOwnerTab(currentTopRoute) ?: return@run -1
        localTabOrder.indexOf(owner).takeIf { it >= 0 } ?: localTabOrder.indexOf(AppTab.HUB)
    }

    val shellHaptic = com.kachat.app.util.rememberHaptics()

    /**
     * A Hub section on screen as a Hub section: the Kaspa Hub tab, lit on the dock, with it open
     * (iOS bfb902b7 `openHubSection`): a card on Kaspa Hub's page, the held menu, a link.
     */
    fun openHubSection(tab: AppTab) {
        if (!DockLayout.offeredHere(tab)) return
        // a section switch: a route waiting for a send is dropped (iOS 7612c310 `RouteTick`)
        TabSheets.noteRoute()
        // Posts switched off: not opened from anywhere (audit 2026-11-28 M2)
        if (tab == AppTab.KAPOSTS && !com.kachat.app.ui.KaPostsFeature.isEnabled) {
            com.kachat.app.ui.KaPostsFeature.clearPending()
            return
        }
        com.kachat.app.ui.screens.KaPostsDock.closeCovers.tryEmit(Unit)
        // on Kaspa Hub already: its page, a section, or a page a section pushed over it (a KaPlay game)
        val leaving = !onHubRoute() && pagesOverHub().isEmpty()
        sectionBeforeKasshi = if (tab == AppTab.KASSHI && !leaving) {
            HubRouter.openSection.value?.takeIf { it != AppTab.KASSHI }
        } else null
        showHubSection(tab)
    }

    /**
     * A Kasshi link tapped in K ([KasshiRoute.open]): Kasshi as a Hub section on that page, its X back to where it was
     * tapped (iOS 1c54aa68 `openKasshiLink`, owner 2026-12-10). Kasshi already on screen loads it there.
     */
    fun openKasshiLink(held: Boolean) {
        val page = KasshiRoute.take() ?: return
        // nothing opens later out of nowhere with the Welcome Guide to come (iOS audit 2026-12-10-7 Links)
        if (held) return
        ownAddressSheet = null
        // a post or profile over Posts would sit on top of Kasshi
        closePostsScreens()
        val onHub = onHubRoute()
        val section = HubRouter.openSection.value
        // a Kasshi page sending to another Kasshi page: where the X goes back to stays as the first link set it
        if (onHub && section == AppTab.KASSHI) {
            KasshiRoute.loadInOpen(page)
            return
        }
        KasshiRoute.returnTab = if (onHub) null else currentDockTab()
        // tapped in a Hub section: Kasshi's X opens that section again, not the Hub's page (iOS audit 2026-12-10-7 Links)
        KasshiRoute.returnSection = if (onHub) section else null
        KasshiRoute.startOn(page)
        openHubSection(AppTab.KASSHI)
    }

    /** Kasshi's X after a link opened it: the section closes and the tab the link was tapped on shows (iOS 1c54aa68
     *  `closeKasshiFromLink`). */
    fun closeKasshiFromLink() {
        val section = KasshiRoute.returnSection
        KasshiRoute.returnSection = null
        sectionBeforeKasshi = null
        if (KasshiRoute.returnTab == null && section != null && section in DockLayout.visibleHub()) {
            HubRouter.open(section)
            // with the pages it had open over Kaspa Hub (iOS: its own stack, kept)
            restoreHubPages(section)
            return
        }
        HubRouter.close()
        val back = KasshiRoute.returnTab ?: return
        KasshiRoute.returnTab = null
        if (onHubRoute() && back in DockLayout.dock.value) navigateToTab(navController, back.route)
    }

    val kasshiHeld by rememberUpdatedState(ownAddressHeld)
    LaunchedEffect(Unit) {
        KasshiRoute.opens.collect { tick ->
            if (tick == 0L) return@collect
            // never from under a send that's running: once it's over (iOS `TabSheets.whenFree("kasshiLink")`)
            routeWhenFree("kasshiLink") { openKasshiLink(kasshiHeld) }
        }
    }

    /**
     * Kaspa Hub tapped, on the dock or its copy over KaPost's screens (iOS 63daa3ed `hubTapped`, owner 2026-12-10:
     * Kaspa Hub is its own page again, so it's a tab like the others; [com.kachat.app.ui.screens.HubTap]):
     * - from another tab: Kaspa Hub, on the section you were in (as you left it, within a minute), else its page;
     * - on Kaspa Hub in a section: back to the page, unless it holds a send that can't be left ([TabSheets.canClose]).
     * One section switched on: it opens straight away.
     */
    fun hubTapped() {
        // no tap on the dock buzzes, Kaspa Hub's included: its haptic was the old menu's (iOS eb7cf9db, owner 2026-12-10)
        val visibleHub = DockLayout.visibleHub()
        // no section on: there's no Kaspa Hub to open (iOS 09c9e601, audit 2026-11-28 L4)
        if (visibleHub.isEmpty()) return
        // Kaspa Hub is lit: its page or a section on screen, or a page pushed over a section (a KaPlay game)
        val onHub = localTabOrder.getOrNull(selectedDockIndex) == AppTab.HUB
        val only = visibleHub.singleOrNull()
        val action = com.kachat.app.ui.screens.HubTap.action(
            visibleCount = visibleHub.size,
            onlyIsOpenOnHub = only != null && hubInFront(navController.currentBackStack.value.map { it.destination.route }) &&
                HubRouter.openSection.value == only,
            onHub = onHub,
            sectionOpen = HubRouter.openSection.value != null,
            canClose = TabSheets.canClose,
        )
        when (action) {
            com.kachat.app.ui.screens.HubTap.Action.NOTHING,
            com.kachat.app.ui.screens.HubTap.Action.STAY -> {}
            // One section left on (Settings > Customization > Kaspa Hub, owner 2026-11-28): Kaspa Hub opens it (audit L3).
            com.kachat.app.ui.screens.HubTap.Action.OPEN_ONLY -> only?.let { openHubSection(it) }
            // the section you were in, as you left it, unless that was over a minute ago (owner, 2026-11-27): then the page
            com.kachat.app.ui.screens.HubTap.Action.GO_TO_HUB -> {
                val forgot = HubRouter.forgetIfStale()
                com.kachat.app.ui.screens.KaPostsDock.closeCovers.tryEmit(Unit)
                noteTabBeforeHub()
                navigateToTab(navController, AppTab.HUB.route)
                // forgotten: the pages it had pushed, back with Kaspa Hub's route, go with it (iOS drops the kept sections)
                if (forgot) parkHubPages(null)
            }
            // in a section: back to the page, as a tab tapped again goes back to its top. A page the section pushed (a
            // KaPlay game) stays with it, hidden, and is there again when it's opened (iOS 63daa3ed: its NavigationStack
            // is kept alive with it)
            com.kachat.app.ui.screens.HubTap.Action.BACK_TO_PAGE -> {
                parkHubPages(HubRouter.openSection.value)
                if (!onHubRoute()) navigateToTab(navController, AppTab.HUB.route)
                HubRouter.close()
            }
        }
    }

    /** What a tap on a dock tab does (iOS `handleTabSelectionChange`) - shared by the dock, a
     *  slide along it, and the copy of it over KaPost's screens. */
    fun goToDockTab(tab: AppTab, onCopy: Boolean = false) {
        // a tab tapped: a route waiting for a send is dropped, the person went elsewhere (iOS 7612c310 `RouteTick`)
        TabSheets.noteRoute()
        // Kaspa Hub is a menu (iOS bfb902b7): never a Hub screen of its own.
        if (tab == AppTab.HUB) {
            hubTapped()
            return
        }
        val reselected = localTabOrder.getOrNull(selectedDockIndex) == tab
        val overPosts = onCopy || com.kachat.app.ui.screens.KaPostsDock.threadOpen
        // Every KaPost full-screen screen closes, so the tab is what shows.
        com.kachat.app.ui.screens.KaPostsDock.closeCovers.tryEmit(Unit)
        // Posts or Profile tapped over their own screens: those have closed, and what was under them
        // stays where it was (iOS 1de489f0)
        if (reselected && overPosts && (tab == AppTab.KAPOSTS || tab == AppTab.PROFILE)) return
        // Posts tapped again: the feed back to its top. From another tab it's as you left it.
        com.kachat.app.ui.screens.KaPostsDock.tabTapped(kaPostsTab = tab == AppTab.KAPOSTS && reselected)
        val onOwnRoute = navController.currentDestination?.hierarchy?.any { it.route == tab.route } == true
        // Kaspa Hub tapped again: back to its grid, the way out of a section opened there (only
        // with the Hub as a screen: as a menu, a Hub tap never gets here).
        if (tab == AppTab.HUB && (onOwnRoute || localTabOrder.getOrNull(selectedDockIndex) == AppTab.HUB)) {
            HubRouter.close()
        }
        if (onOwnRoute) {
            // Already there - let that screen know it was re-tapped (so it can dismiss its own
            // transient UI) rather than navigating, which would land on the start destination.
            walletViewModel.notifyTabReselected(tab.route)
            return
        }
        navigateToTab(navController, tab.route)
    }

    // Frosted glass under the floating dock: the NavHost below is the backdrop, and the dock
    // draws a blurred copy of whatever sits behind it (RenderEffect on Android 12+, a
    // translucent scrim below that) - the way iOS's bar is a material rather than a colour.
    val dockHaze = remember { HazeState() }
    // A section opened (a link, Wallet's Your Usernames) while Kaspa Hub is off the dock (every
    // section switched off): it shows full screen, closed with its X (iOS 09c9e601
    // `sectionWithoutHub`), with no dock under it.
    val sectionWithoutHub = onHubNow && AppTab.HUB !in dockTabs
    val dockShown = onTabRoute && !hideBottomBar && !com.kachat.app.ui.screens.DockCover.active && !sectionWithoutHub

    /** The dock itself: the floating glass bar with its tabs and badges. */
    val dockBar: @Composable () -> Unit = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    // navigationBarsPadding() first so the visual margin sits above the system nav
                    // bar (gesture pill or 3-button bar) rather than being eaten by it.
                    .navigationBarsPadding()
                    // iOS 26's tab bar: 21pt in from each side (measured on the iPhone).
                    .padding(bottom = 12.dp, start = 21.dp, end = 21.dp),
                contentAlignment = Alignment.BottomCenter
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                // Sliding a finger along the bar carries the lens; releasing lands on the tab
                // under it, the way the glass follows a finger on iOS. Null while nobody is
                // dragging, so the lens follows the selection instead.
                var dockDragIndex by remember { mutableStateOf<Int?>(null) }

                // The slide handler below is created once and outlives every navigation; this
                // always holds the current tap action.
                // the copy of the dock over Posts' screens is in a window of its own
                val dockIsCopy = androidx.compose.ui.platform.LocalView.current.parent is androidx.compose.ui.window.DialogWindowProvider
                val latestGoToDockTab by androidx.compose.runtime.rememberUpdatedState<(AppTab) -> Unit> {
                    goToDockTab(it, onCopy = dockIsCopy)
                }

                // A new dock arrangement builds a fresh bar (iOS keys its TabView by the
                // arrangement), so every icon, label and the glass lens start from the tabs the bar
                // now holds rather than from whichever tab held that slot before.
                val dockArrangementKey = localTabOrder.joinToString(",") { it.key }
                key(dockArrangementKey) {
                // iOS's bar is 60pt tall (measured on the iPhone 17).
                BoxWithConstraints(Modifier.fillMaxWidth().height(60.dp)) {
                // The pill slides between tabs rather than appearing under the new one, the way
                // iOS's glass tab bar moves: one piece of glass that travels.
                val dockItemWidth = (maxWidth - 4.dp) / localTabOrder.size.coerceAtLeast(1)
                val pillIndex = dockDragIndex ?: selectedDockIndex
                val pillOffset by animateDpAsState(
                    targetValue = 2.dp + dockItemWidth * pillIndex.coerceAtLeast(0),
                    // Under a finger it keeps up; left to itself it settles with a spring.
                    animationSpec = if (dockDragIndex != null) tween(90) else spring(dampingRatio = 0.75f, stiffness = 420f),
                    label = "dockPill",
                )
                // The bar itself: the surface colour at 92% over the page. It used to blur the
                // page under that tint on every frame the page moved (a scroll, a spinner), for
                // the 8% that shows through; a flat fill of the same colour over the page's
                // background looks the same and costs no offscreen pass (audit 2026-11-25 R10).
                // The drag lens below still samples the blurred page while a finger slides.
                val barFill = com.kachat.app.ui.screens.toolbarGlassFill().copy(alpha = 0.92f)
                    .compositeOver(LocalAppColors.current.background)
                Box(
                    Modifier
                        .height(60.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(30.dp))
                        // iOS's bar on black reads #191919 (the toolbar glass)
                        .background(barFill)
                        .border(0.5.dp, com.kachat.app.ui.screens.toolbarGlassEdge(), RoundedCornerShape(30.dp)),
                )
                if (dockDragIndex == null && selectedDockIndex >= 0) {
                    // At rest iOS 26 marks the tab with a filled capsule - #3A3A3A on the #191919
                    // bar, 4pt inside its height - and no rim. Black at 7% on Light's white bar.
                    val restShape = RoundedCornerShape(percent = 50)
                    Box(
                        Modifier
                            .offset(x = pillOffset)
                            .padding(vertical = 4.dp)
                            .width(dockItemWidth)
                            .height(52.dp)
                            .clip(restShape)
                            .background(
                                if (LocalAppColors.current.isDark) Color(0xFF3A3A3A)
                                else Color.Black.copy(alpha = 0.07f)
                            ),
                    )
                } else if (dockDragIndex != null) {
                    // While a finger slides, the lens: a nearly clear bubble with a bright rim
                    // that stands a little proud of the bar, as iOS's does.
                    val pillShape = RoundedCornerShape(percent = 50)
                    Box(
                        Modifier
                            .offset(x = pillOffset - 3.dp, y = (-4).dp)
                            .width(dockItemWidth + 6.dp)
                            .height(68.dp)
                            .clip(pillShape)
                            .hazeChild(
                                state = dockHaze,
                                shape = pillShape,
                                style = HazeStyle(tint = Color.White.copy(alpha = 0.06f), blurRadius = 30.dp),
                            )
                            .border(
                                width = 1.5.dp,
                                brush = Brush.linearGradient(
                                    listOf(
                                        Color.White.copy(alpha = 0.55f),
                                        KaspaTeal.copy(alpha = 0.55f),
                                        Color.White.copy(alpha = 0.30f),
                                    ),
                                ),
                                shape = pillShape,
                            ),
                    )
                }
                val dockDensity = LocalDensity.current
                val dockIsRtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
                val dockOrigin = remember { arrayOf(androidx.compose.ui.geometry.Offset.Zero) }
                Row(
                    modifier = Modifier
                        .height(60.dp)
                        .fillMaxWidth()
                        .onGloballyPositioned { dockOrigin[0] = it.positionInWindow() }
                        // Gesture navigation reserves a strip at each screen edge for Back; a slide
                        // starting on the outermost tab began inside it, and Android took it.
                        .systemGestureExclusion()
                        .pointerInput(localTabOrder, dockItemWidth, dockIsRtl) {
                            val slotPx = with(dockDensity) { dockItemWidth.toPx() }
                            val startPadPx = with(dockDensity) { 2.dp.toPx() }
                            // a wallet-only account holds Settings for its accounts (iOS 5.6 `profileIndex`)
                            val profileIndex = localTabOrder.indexOf(AppTab.PROFILE).takeIf { it >= 0 } ?: localTabOrder.indexOf(AppTab.SETTINGS)
                            val hubSlack = with(dockDensity) { com.kachat.app.ui.components.SlidePanelSlack.toPx() }
                            coroutineScope {
                            val dockScope = this
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                // a question on the screen waits for its answer: the dock takes the touch and does
                                // nothing with it (iOS f4e704f4 `PanelGuard`)
                                if (com.kachat.app.ui.components.PanelPresence.mustAnswer) {
                                    down.consume()
                                    do {
                                        val held = awaitPointerEvent(PointerEventPass.Initial)
                                        held.changes.forEach { it.consume() }
                                    } while (held.changes.any { it.pressed })
                                    return@awaitEachGesture
                                }
                                var sliding = false
                                // Profile held, or pressed and slid up: the saved accounts, and the finger
                                // slides to one and lets go (iOS 1de489f0, owner 2026-12-03). Kaspa Hub has no
                                // hold since its page came back (iOS 1c54aa68, owner 2026-12-10). On the dock's
                                // copy over Posts' screens the hold closes those screens first, then the menu comes
                                // up to be tapped ([DockCopyProfileHold], iOS 4ae506da).
                                val downFromLeading = if (dockIsRtl) size.width - down.position.x else down.position.x
                                val downIndex = ((downFromLeading - startPadPx) / slotPx).toInt()
                                val onProfile = profileIndex >= 0 && downIndex == profileIndex && !dockIsCopy
                                val onProfileCopy = profileIndex >= 0 && downIndex == profileIndex && dockIsCopy
                                val copyHoldTimer = if (onProfileCopy) dockScope.launch {
                                    delay(DockCopyProfileHold.HOLD_MS)
                                    // a sheet that can't be swiped away keeps the screens up, and the menu would open
                                    // hidden under them; nor while an account switch is going
                                    if (!DockCopyProfileHold.mayOpen(switching = walletViewModel.pendingAccountSwitch.value != null, canClose = TabSheets.canClose)) return@launch
                                    copyHold.hold()
                                    shellHaptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                                    com.kachat.app.ui.screens.KaPostsDock.closeCovers.tryEmit(Unit)
                                    // the screens close first, since the accounts menu is drawn over the tabs under them
                                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ showAccountMenu = true }, DockCopyProfileHold.MENU_AFTER_MS)
                                } else null
                                val heldSlide = accountSlide
                                fun showHeld(show: Boolean) {
                                    showAccountMenu = show
                                }
                                var holding = false
                                fun beginHold() {
                                    if (holding || sliding) return
                                    holding = true
                                    shellHaptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                                    showHeld(true)
                                }
                                val holdTimer = if (onProfile) dockScope.launch {
                                    delay(220)
                                    beginHold()
                                } else null
                                try {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (onProfile && !sliding && !holding) {
                                        val dx = change.position.x - down.position.x
                                        val dy = change.position.y - down.position.y
                                        if (kotlin.math.hypot(dx, dy) > 10.dp.toPx()) {
                                            holdTimer?.cancel()
                                            if (dy < 0f && -dy > kotlin.math.abs(dx)) beginHold()
                                        }
                                    }
                                    // a finger that moves off before the hold is no hold (iOS LongPressGesture's 10 pt)
                                    if (onProfileCopy && (change.position - down.position).getDistance() > 10.dp.toPx()) copyHoldTimer?.cancel()
                                    if (holding) {
                                        val point = dockOrigin[0] + change.position
                                        val taken = change.isConsumed
                                        change.consume()
                                        if (change.pressed) {
                                            if (heldSlide.slide(point, hubSlack)) shellHaptic(com.kachat.app.util.IosHaptic.SELECTION)
                                            continue
                                        }
                                        // on a choice it opens; away from them all the menu closes; on the tab
                                        // itself it stays, to be tapped
                                        if (taken) heldSlide.slide(null, hubSlack)
                                        else if (!heldSlide.release(point, hubSlack) &&
                                            (change.position - down.position).getDistance() > 40.dp.toPx()
                                        ) showHeld(false)
                                        break
                                    }
                                    if (!change.pressed) {
                                        if (sliding) {
                                            dockDragIndex?.let { index ->
                                                localTabOrder.getOrNull(index)?.let { latestGoToDockTab(it) }
                                            }
                                        }
                                        dockDragIndex = null
                                        break
                                    }
                                    val movedX = kotlin.math.abs(change.position.x - down.position.x)
                                    if (!sliding && movedX > viewConfiguration.touchSlop) sliding = true
                                    if (sliding) {
                                        change.consume()
                                        // The tabs run from the leading edge, the right in RTL.
                                        val fromLeadingX = if (dockIsRtl) size.width - change.position.x else change.position.x
                                        dockDragIndex = (((fromLeadingX - startPadPx) / slotPx).toInt())
                                            .coerceIn(0, localTabOrder.lastIndex.coerceAtLeast(0))
                                    }
                                }
                                } finally {
                                    // A slide the system takes away cancels this rather than
                                    // delivering a release; the lens must not stay stranded.
                                    dockDragIndex = null
                                    holdTimer?.cancel()
                                    copyHoldTimer?.cancel()
                                    heldSlide.slide(null, hubSlack)
                                }
                            }
                            }
                        }
                        .padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceAround
                ) {
                    val hubPainter = rememberKaspaDockPainter()
                    localTabOrder.forEach { tab ->
                        // Keyed by tab, so a tab's own state stays with that tab when the
                        // arrangement changes rather than with whichever slot renders it.
                        key(tab.key) {
                            // Lit by the same answer the glass pill sits under.
                            val selected = localTabOrder.getOrNull(selectedDockIndex) == tab
                            // five tabs on a wallet-only account's dock leave no room for the longest names (iOS 5.6)
                            val label = stringResource(if (com.kachat.app.services.WalletOnly.isOn) tab.walletOnlyDockLabelRes else tab.labelRes)
                            Box(
                                modifier = Modifier
                                    .height(52.dp)
                                    .weight(1f)
                                    // Not clipped, so the badge can stand above the icon in
                                    // full; no ripple either, as on iOS, where the moving pill is
                                    // the only press feedback.
                                    .clickable(
                                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                        indication = null,
                                    ) {
                                        // TalkBack's tap, as the touch above
                                        if (com.kachat.app.ui.components.PanelPresence.mustAnswer) return@clickable
                                        // Profile just held on the copy: the tap its release makes is skipped
                                        if (dockIsCopy && tab == AppTab.PROFILE && copyHold.takeHeld()) return@clickable
                                        goToDockTab(tab, onCopy = dockIsCopy)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Box {
                                        // Profile carries your picture (iOS 518fdc8c, DockIcons.kt).
                                        DockTabIcon(
                                            tab = tab,
                                            selected = selected,
                                            hubPainter = hubPainter,
                                            label = label,
                                            walletViewModel = walletViewModel,
                                        )
                                        // How many are waiting, not just that some are (iOS
                                        // AppTabBadge.dockLabel): "99+" past 99.
                                        val badgeCount = badgeCount(tab)
                                        if (badgeCount > 0 && tab == AppTab.WALLET) {
                                            // Wallet's is a dot, not a number: an expired username
                                            // needs renewing (iOS b49a021d `AppTabBadge.dot`).
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .offset(x = 4.dp, y = (-2).dp)
                                                    .size(10.dp)
                                                    .clip(androidx.compose.foundation.shape.CircleShape)
                                                    .background(LocalAppColors.current.danger),
                                            )
                                        } else if (badgeCount > 0) {
                                            // A box with a minimum square size, so one digit is a
                                            // circle and only a longer label stretches it into a pill.
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .offset(x = 8.dp, y = (-6).dp)
                                                    .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                                                    .clip(RoundedCornerShape(50))
                                                    .background(LocalAppColors.current.danger)
                                                    .padding(horizontal = 4.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    text = if (badgeCount > 99) "99+" else badgeCount.toString(),
                                                    color = Color.White,
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                )
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    DockLabel(label, color = if (selected) KaspaTeal else LocalAppColors.current.textPrimary)
                                }
                            }
                        }
                    }
                }
                }
                } // key(dockArrangementKey)
                }
            }
    }

    // KaPost's full-screen screens draw the real dock over themselves (iOS `KaPostsDockCopy`).
    val latestDockBar by rememberUpdatedState(dockBar)
    DisposableEffect(Unit) {
        com.kachat.app.ui.screens.KaPostsDock.dockContent.value = {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) { latestDockBar() }
        }
        onDispose { com.kachat.app.ui.screens.KaPostsDock.dockContent.value = null }
    }

    /** A tab's screen, the same whether it sits in the dock or opens from Kaspa Hub (iOS
     *  `AppTabContent`). */
    val tabContent: @Composable (AppTab) -> Unit = { tab ->
        val white = when (tab) {
            AppTab.CHATS, AppTab.WALLET, AppTab.HUB, AppTab.KAPOSTS, AppTab.PROFILE, AppTab.APPS, AppTab.NOTIFICATIONS -> true
            else -> false
        }
        com.kachat.app.ui.theme.PageColors(white) {
        when (tab) {
            AppTab.CHATS -> ChatsScreen(navController, walletViewModel, chatViewModel = chatViewModel)
            AppTab.WALLET -> WalletScreen(viewModel = walletViewModel, navController = navController, chatViewModel = chatViewModel)
            // on a wallet-only account's dock (iOS 5.6); inside Chats otherwise ([AppTab.insideRoute])
            AppTab.ADDRESS_BOOK -> if (com.kachat.app.services.WalletOnly.isOn) {
                AddressBookScreen(onBack = null, onOpenChat = {}, walletViewModel = walletViewModel)
            }
            // Your KaPost profile (iOS `KaPostsView(rootMode: .myProfile)`), with Settings behind its gear.
            AppTab.PROFILE -> KaPostsMyProfileScreen(
                navController = navController,
                onOpenSettings = { navController.navigate(AppTab.SETTINGS_ROUTE) { launchSingleTop = true } },
                walletViewModel = walletViewModel,
            )
            // on a wallet-only account's dock (iOS 5.6); inside Profile otherwise ([AppTab.insideRoute])
            AppTab.SETTINGS -> if (com.kachat.app.services.WalletOnly.isOn) {
                SettingsScreen(navController, walletViewModel = walletViewModel, onBack = null)
            }
            // a wallet-only account's dock (iOS 5.6 `AllNotificationsView(inDock: true)`); Profile's bell otherwise
            AppTab.NOTIFICATIONS -> if (com.kachat.app.services.WalletOnly.isOn) {
                com.kachat.app.ui.screens.WalletOnlyNotificationsTab(navController = navController)
            }
            // drawn by the Hub's own route, around the other tabs' screens
            AppTab.HUB -> {}
            // inside Wallet ([AppTab.insideRoute]): never a tab or a Hub section
            // (Covenants too, a Wallet square again since iOS 63daa3ed: [WalletRoutes.COVENANTS])
            AppTab.PORTFOLIO, AppTab.COLD_STORAGE, AppTab.COVENANTS -> {}
            AppTab.KACHAT_NAMES -> KachatMarketScreen(onBack = null)
            // The one KaPost instance that opens links and pushes (it is in one place at a time).
            AppTab.KAPOSTS -> KaPostsScreen(navController = navController, walletViewModel = walletViewModel)
            AppTab.GAMES -> GamesScreen(navController = navController, walletViewModel = walletViewModel)
            // K's own block explorer (iOS 961fc05a); it replaced KaChat Stats.
            AppTab.EXPLORER -> com.kachat.app.ui.screens.explorer.ExplorerScreen()
            AppTab.APPS -> KaspaWebsitesScreen()
            // Trestly's own site, one address connected (iOS 62f2b6ae `TrestlySection`)
            AppTab.TRESTLY -> com.kachat.app.ui.screens.TrestlySection(walletViewModel = walletViewModel)
            // kasshi.io in the in-app browser, its X back to the grid (iOS 35b112ce). Android's
            // browser never pauses the node, so iOS's `powersDown: false` needs nothing here.
            // Just the site, with no dock (iOS 896e8194 `.toolbar(.hidden, for: .tabBar)`).
            AppTab.KASSHI -> {
                // its home page, or the page a Kasshi link tapped in K asked for (iOS 1c54aa68 `KasshiSection`)
                com.kachat.app.ui.screens.KasshiSection(
                    // back to the Hub section it was picked over, else the tab you came from (E5)
                    onClose = {
                        val back = sectionBeforeKasshi?.takeIf { it in DockLayout.hub.value && it != AppTab.KASSHI }
                        sectionBeforeKasshi = null
                        if (back != null && HubRouter.openSection.value == AppTab.KASSHI) {
                            HubRouter.open(back)
                            // with the pages it had open over Kaspa Hub (iOS: its own stack, kept)
                            restoreHubPages(back)
                        } else HubRouter.close()
                    },
                    // opened from a link: back to where it was tapped
                    onCloseFromLink = { closeKasshiFromLink() },
                )
            }
        }
        }
    }

    // "View in Explorer" with K's own Explorer picked (iOS bfb902b7): its kachat:// link opens
    // the Explorer's page here; every other link goes on as before.
    val platformUriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    // A link no app on the phone handles (a kachat:// host K doesn't know, posted by anyone in a
    // room) throws from the platform handler: say so instead of crashing (audit 2026-11-27).
    val uriContext = androidx.compose.ui.platform.LocalContext.current
    val shellUriHandler = remember(platformUriHandler, uriContext) {
        object : androidx.compose.ui.platform.UriHandler {
            override fun openUri(uri: String) {
                // Kasshi opens in K, signed in with the address picked (iOS 1c54aa68, owner 2026-12-10)
                if (KasshiRoute.open(uri)) return
                if (com.kachat.app.services.explorer.ExplorerDeepLink.openIfLink(uri)) return
                // K's own links open here, never through Android, where another app could claim `kachat:` (iOS 1c54aa68
                // S-L3); `kachat://share` is the share sheet's alone, never content's
                if (KaChatLinkRules.isShareLink(uri)) return
                com.kachat.app.ui.screens.KaChatLink.parse(uri)?.let { ref ->
                    com.kachat.app.ui.screens.openKaChatLink(uriContext, ref)
                    return
                }
                if (KaChatLinkRules.isOwnLink(uri)) {
                    try {
                        uriContext.startActivity(
                            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(uri))
                                .setPackage(uriContext.packageName)
                        )
                    } catch (e: Exception) {
                        android.util.Log.w("Links", "an own link K doesn't open: ${e.javaClass.simpleName}")
                    }
                    return
                }
                // Only the web (naming no user, iOS 7d1617b9) and email leave K: a profile's `tel:` or `intent:` link
                // stays inert (iOS 1c54aa68 `isSafeExternalLink`, audit 2026-12-10-7 K1)
                if (!KaChatLinkRules.isSafeExternalLink(uri)) {
                    android.util.Log.i("Links", "refused to open a ${KaChatLinkRules.scheme(uri).ifEmpty { "schemeless" }} link")
                    return
                }
                try {
                    platformUriHandler.openUri(uri)
                } catch (e: android.content.ActivityNotFoundException) {
                    android.widget.Toast.makeText(uriContext, uriContext.getString(R.string.no_app_to_open_link), android.widget.Toast.LENGTH_SHORT).show()
                } catch (e: IllegalArgumentException) {
                    android.widget.Toast.makeText(uriContext, uriContext.getString(R.string.no_app_to_open_link), android.widget.Toast.LENGTH_SHORT).show()
                } catch (e: SecurityException) {
                    android.widget.Toast.makeText(uriContext, uriContext.getString(R.string.no_app_to_open_link), android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    CompositionLocalProvider(androidx.compose.ui.platform.LocalUriHandler provides shellUriHandler) {
    Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = LocalAppColors.current.background,
        bottomBar = {
            // Only on the tabs and the screens pushed inside them that keep iOS's tab bar; other
            // pushed screens fill the whole screen with their own Scaffold.
            if (dockShown) dockBar()
        }
    ) { innerPadding ->
        // The green dot's half sheet, hosted once for the whole app rather than by each of the
        // headers that draw a dot - so it comes up OVER whatever you were reading.
        ConnectionStatusOverlayHost(onOpenConnectionSettings = { navController.navigate("connection_settings") })
        // A .kachat registration in flight: its progress half sheet, back up after a relaunch
        // (iOS 428a797b `KachatRegistrationPresenter` on MainTabView; `KachatNamesActions.resume`
        // sets it on activation). Launched networks only; draws nothing otherwise.
        com.kachat.app.ui.screens.KachatRegistrationPresenter()

        val dockInset = innerPadding.calculateBottomPadding()
        // Only the tabs and the pages that keep the dock reserve room for it (LocalDockInset);
        // innerPadding is never applied to the NavHost as a whole.
        NavHost(
            navController = navController,
            startDestination = startRoute,
            // What the dock's glass samples.
            modifier = Modifier.haze(state = dockHaze),
            // A short, snappy fade reads as instant without the jarring hard-cut of none.
            enterTransition = { fadeIn(animationSpec = tween(150)) },
            exitTransition = { fadeOut(animationSpec = tween(150)) },
            popEnterTransition = { fadeIn(animationSpec = tween(150)) },
            popExitTransition = { fadeOut(animationSpec = tween(150)) }
        ) {
            // Every tab has its route, used while it sits in the dock; an instant swap, as a tab
            // bar's switch is. Kaspa Hub draws the tabs inside it with the same [tabContent].
            AppTab.entries.forEach { tab ->
                composable(
                    tab.route,
                    enterTransition = { EnterTransition.None },
                    exitTransition = { ExitTransition.None },
                    popEnterTransition = { EnterTransition.None },
                    popExitTransition = { ExitTransition.None }
                ) {
                    // Runs on under the dock, as iOS's content runs on under its tab bar.
                    CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                        if (tab == AppTab.HUB) {
                            // Kaspa Hub off the dock: the section full screen with a Close (iOS
                            // 09c9e601 `sectionWithoutHub`); Kasshi has its own. The Close sits in
                            // its own strip at the bottom, which the section makes room for: over
                            // the top-right corner it covered each section's own button there
                            // (iOS 5d9bb760, audit 2026-12-01 L16).
                            val closeStrip = AppTab.HUB !in dockTabs && hubOpenSection != null && hubOpenSection != AppTab.KASSHI
                            // The strip steps aside while the keyboard is up, so it doesn't ride
                            // the keyboard between a field and its Continue (iOS 46bde0ad, audit
                            // 2026-12-01-2 L34).
                            val keyboardUp = WindowInsets.isImeVisible
                            Column(Modifier.fillMaxSize()) {
                                Box(Modifier.fillMaxWidth().weight(1f)) {
                                    // the strip takes the bottom inset: the section reserves none
                                    CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides if (closeStrip) 0.dp else dockInset) {
                                        com.kachat.app.ui.theme.PageColors(white = true) {
                                        KaspaHubScreen(
                                            content = { section -> tabContent(section) },
                                            // a card on Kaspa Hub's page (iOS 63daa3ed `HubSquare`)
                                            onOpenSection = { section -> openHubSection(section) },
                                            badgeCount = { section -> badgeCount(section) },
                                        )
                                        }
                                    }
                                }
                                if (closeStrip && !keyboardUp) {
                                    com.kachat.app.ui.screens.SectionWithoutHubClose(onClose = { HubRouter.close() })
                                }
                            }
                        } else {
                            tabContent(tab)
                        }
                    }
                }
            }
            composable("seed_phrase") {
                SeedPhraseScreen(
                    viewModel = walletViewModel,
                    onBack = { navController.popBackStack() }
                )
            }
            composable("account_backup") {
                com.kachat.app.ui.screens.AccountBackupScreen(
                    viewModel = walletViewModel,
                    onClose = { navController.popBackStack() }
                )
            }
            composable("backup_hygiene") {
                com.kachat.app.ui.screens.BackupHygieneScreen(
                    viewModel = walletViewModel,
                    onClose = { navController.popBackStack() }
                )
            }

            // ---- Back since iOS 148a5331 -------------------------------------------------
            // Pushed on the Wallet tab since iOS a512e744 (owner 2026-12-02): Assets, Portfolio and Cold
            // Storage, each with a back button; then the charts, on the Wallet tab's view model.
            whitePage(com.kachat.app.ui.screens.WalletRoutes.ASSETS) {
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    com.kachat.app.ui.screens.WalletAssetsScreen(
                        viewModel = walletViewModel,
                        navController = navController,
                        onBack = { navController.popBackStack() },
                    )
                }
            }
            composable(com.kachat.app.ui.screens.WalletRoutes.PORTFOLIO) {
                val portfolioVm = sharedPortfolioViewModel(navController)
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    PortfolioTab(
                        navController = navController,
                        walletViewModel = walletViewModel,
                        viewModel = portfolioVm,
                        onBack = { navController.popBackStack() },
                    )
                }
            }
            whitePage(com.kachat.app.ui.screens.WalletRoutes.COLD_STORAGE) {
                val coldStorageVm = sharedColdStorageViewModel(navController)
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    ColdStorageTab(
                        viewModel = coldStorageVm,
                        onBack = { navController.popBackStack() },
                    )
                }
            }
            // Kaspa Gifts, pushed on Wallet by a gift-opened notice (iOS bbb15042; Covenants left Wallet for Kaspa Hub, iOS 52d9b709)
            whitePage(com.kachat.app.ui.screens.WalletRoutes.GIFTS) {
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    // the gifts given, always (iOS cbf88b2d: no Kaspa Gifts home; only a gift-opened notice opens it now)
                    com.kachat.app.ui.screens.covenants.KaspaGiftsScreen(
                        walletViewModel = walletViewModel,
                        onBack = { navController.popBackStack() },
                    )
                }
            }
            whitePage(com.kachat.app.ui.screens.WalletRoutes.GIFTS_GIVEN) {
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    com.kachat.app.ui.screens.covenants.KaspaGiftsScreen(
                        walletViewModel = walletViewModel,
                        onBack = { navController.popBackStack() },
                    )
                }
            }
            // Gift Requests (iOS b4ca4a7b `GiftRequestsView`): the link, the pot and a square for each list; a list.
            whitePage(com.kachat.app.ui.screens.WalletRoutes.GIFT_REQUESTS) {
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    com.kachat.app.ui.screens.covenants.GiftRequestsScreen(
                        walletViewModel = walletViewModel,
                        onBack = { navController.popBackStack() },
                    )
                }
            }
            // Profile's Referral Link (iOS cbf88b2d, owner 2026-12-06): the gift request screen, pushed on Profile
            // with the dock kept and Profile lit. Called as Wallet's Gift Requests above: keep the two calls alike.
            whitePage(ProfileShellRoutes.REFERRAL_LINK) {
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    com.kachat.app.ui.screens.covenants.GiftRequestsScreen(
                        walletViewModel = walletViewModel,
                        onBack = { navController.popBackStack() },
                    )
                }
            }
            // Covenants, pushed on Wallet from its square (iOS 63daa3ed `showCovenants` -> `MoneyRulesView`, owner
            // 2026-12-10; a Kaspa Hub section from 52d9b709): Kaspa Gifts, and Waiting Period once it's out
            whitePage(com.kachat.app.ui.screens.WalletRoutes.COVENANTS) {
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    com.kachat.app.ui.screens.covenants.CovenantsScreen(
                        walletViewModel = walletViewModel,
                        onBack = { navController.popBackStack() },
                        onOpenGifts = { navController.navigate(com.kachat.app.ui.screens.covenants.CovenantsRoutes.GIFTS) { launchSingleTop = true } },
                        onOpenWaitingPeriods = { navController.navigate(com.kachat.app.ui.screens.covenants.CovenantsRoutes.WAITING_PERIODS) { launchSingleTop = true } },
                        onOpenInheritance = { navController.navigate(com.kachat.app.ui.screens.covenants.CovenantsRoutes.INHERITANCE) { launchSingleTop = true } },
                    )
                }
            }
            // Covenants' pages (iOS 52d9b709): Kaspa Gifts and Waiting Period, Wallet lit under them (iOS 63daa3ed)
            whitePage(com.kachat.app.ui.screens.covenants.CovenantsRoutes.GIFTS) {
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    com.kachat.app.ui.screens.covenants.KaspaGiftsScreen(
                        walletViewModel = walletViewModel,
                        onBack = { navController.popBackStack() },
                    )
                }
            }
            whitePage(com.kachat.app.ui.screens.covenants.CovenantsRoutes.WAITING_PERIODS) {
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    com.kachat.app.ui.screens.covenants.WaitingPeriodsScreen(
                        walletViewModel = walletViewModel,
                        onBack = { navController.popBackStack() },
                    )
                }
            }
            // Inheritance Vaults (iOS 0c5a227d `InheritanceView`, owner 2026-12-16), from Covenants' row or a reminder
            whitePage(com.kachat.app.ui.screens.covenants.CovenantsRoutes.INHERITANCE) {
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    com.kachat.app.ui.screens.covenants.InheritanceScreen(
                        walletViewModel = walletViewModel,
                        onBack = { navController.popBackStack() },
                    )
                }
            }
            whitePage(PortfolioRoutes.PRICE_CHART) {
                val portfolioVm = sharedPortfolioViewModel(navController)
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    PortfolioPriceChartScreen(navController, portfolioVm)
                }
            }
            whitePage(PortfolioRoutes.VALUE_CHART) {
                val portfolioVm = sharedPortfolioViewModel(navController)
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    PortfolioValueChartScreen(navController, portfolioVm)
                }
            }
            // Contacts, pushed from Chats' top left with the dock kept (iOS a512e744, owner 2026-12-02; a
            // Kaspa Hub section before). A chat opened from it takes its place: Back is Chats.
            composable(AppTab.CONTACTS_ROUTE) {
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    AddressBookScreen(
                        onBack = { navController.popBackStack() },
                        onOpenChat = { address ->
                            navController.popBackStack()
                            navController.navigate("chat/$address")
                        },
                        walletViewModel = walletViewModel,
                    )
                }
            }
            // Settings, pushed from Profile's gear with the dock kept (iOS 1de489f0, owner 2026-12-03; a
            // dock tab before).
            composable(AppTab.SETTINGS_ROUTE) {
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    SettingsScreen(navController, walletViewModel = walletViewModel, onBack = { navController.popBackStack() })
                }
            }
            // A public room, pushed inside Chats with the dock kept and its composer just above it.
            whitePage(PublicChatRoutes.ROOM) { entry ->
                val channel = PublicChatRoutes.channelArgument(entry.arguments) ?: return@whitePage
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides threadDockInset(dockInset)) {
                    BroadcastChannelScreen(
                        channelName = channel,
                        onBack = { navController.popBackStack() },
                        navController = navController,
                        // An @'s KaPost profile; a sender's View Profile opens User Info since iOS
                        // 5d9bb760 (the room navigates to it itself).
                        // Your own (View Profile, an @ of you): the Profile tab (iOS d089011f).
                        onOpenKaPostProfile = { address ->
                            com.kachat.app.ui.screens.KaPostsDeepLink.openProfile(address)
                            if (com.kachat.app.ui.screens.KaPostsDeepLink.pendingProfileAddress.value == address) show(AppTab.KAPOSTS)
                        },
                    )
                }
            }
            composable(PublicChatRoutes.ROOM_INFO) { entry ->
                val channel = PublicChatRoutes.channelArgument(entry.arguments) ?: return@composable
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    BroadcastRoomInfoScreen(
                        channelName = channel,
                        onBack = { navController.popBackStack() },
                        onOpenHiddenUsers = { navController.navigate(PublicChatRoutes.hiddenUsers(channel)) },
                    )
                }
            }
            composable(PublicChatRoutes.HIDDEN_USERS) { entry ->
                val channel = PublicChatRoutes.channelArgument(entry.arguments) ?: return@composable
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    BroadcastHiddenUsersScreen(channelName = channel, onBack = { navController.popBackStack() })
                }
            }
            // KaPlay's and the Leaderboard tab's pages.
            kaPlayGraph(navController, dockInset)
            // Settings > Help & About's guides and Terms of Use, Settings > Appearance > Kaspa Hub.
            composable(SettingsShellRoutes.TOKEN_GUIDE) {
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    com.kachat.app.ui.screens.tokens.TokenGuideScreen(onBack = { navController.popBackStack() })
                }
            }
            composable(SettingsShellRoutes.QUANTUM_SAFE_CHATS) {
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    com.kachat.app.ui.screens.QuantumSafeChatsScreen(onBack = { navController.popBackStack() })
                }
            }
            composable(SettingsShellRoutes.KACHAT_NAMES_GUIDE) {
                KachatSetupGuideScreen(onClose = { navController.popBackStack() })
            }
            composable(SettingsShellRoutes.TERMS_OF_USE) {
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    TermsOfUseScreen(onBack = { navController.popBackStack() })
                }
            }
            composable(SettingsShellRoutes.KASPA_HUB) {
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    com.kachat.app.ui.screens.KaspaHubSettingsScreen(onBack = { navController.popBackStack() })
                }
            }
            // --------------------------------------------------------------------------------

            composable(
                SPENDING_ADDRESS_DETAIL_ROUTE,
                arguments = listOf(navArgument("index") { type = NavType.IntType })
            ) { backStackEntry ->
                // Deliberately its OWN route/screen rather than reusing
                // "cold_storage_tx_history/{address}" (which Manage Addresses used to route
                // through) — that screen's Send button unconditionally opens the external-QR-
                // signer flow for a watch-only key, which is broken for a spending address: its
                // private key already lives in this wallet, so it needs direct signing via
                // WalletViewModel.withdrawFromSpendingAddress instead. Index (not address) is the
                // route arg since that's what withdrawFromSpendingAddress signs by.
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    SpendingAddressTxHistoryScreen(
                        index = backStackEntry.arguments?.getInt("index") ?: 0,
                        onBack = { navController.popBackStack() },
                        viewModel = walletViewModel,
                        onOpenChat = { address -> navController.navigate("chat/$address") },
                    )
                }
            }

            // The chatting/identity address's "Manage Address" row - field-for-field the same
            // screen as spending_address_detail, just for the single fixed identity address.
            composable("identity_address_detail") {
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    IdentityAddressDetailScreen(
                        onBack = { navController.popBackStack() },
                        viewModel = walletViewModel,
                        onOpenChat = { address -> navController.navigate("chat/$address") },
                    )
                }
            }

            whitePage("manage_addresses") {
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    ManageAddressesScreen(
                        viewModel = walletViewModel,
                        onBack = { navController.popBackStack() },
                        onNavigateToTxHistory = { index -> navController.navigate("spending_address_detail/$index") },
                        onOpenChattingAddress = { navController.navigate("identity_address_detail") },
                        onNavigateToVisibility = { navController.navigate("manage_addresses_visibility") }
                    )
                }
            }

            whitePage("manage_addresses_visibility") {
                AddressVisibilityScreen(
                    viewModel = walletViewModel,
                    onBack = { navController.popBackStack() }
                )
            }

            composable("edit_kachat_profile") {
                com.kachat.app.ui.screens.KachatProfileEditorScreen(
                    onBack = { navController.popBackStack() },
                )
            }
            composable(
                "welcome_guide?onboarding={onboarding}",
                arguments = listOf(
                    // Explicit presentation context (never inferred from persisted markers):
                    // true only for auto-presented onboarding runs, which are unskippable end
                    // to end. Help replays keep the default false and stay skippable.
                    navArgument("onboarding") { type = NavType.BoolType; defaultValue = false }
                )
            ) { backStackEntry ->
                WelcomeGuideScreen(
                    walletViewModel = walletViewModel,
                    isOnboardingRun = backStackEntry.arguments?.getBoolean("onboarding") ?: false,
                    onFinished = {
                        // The import run is over (its gift request step told an imported account from a new one).
                        walletViewModel.clearJustImportedWallet()
                        // The first sync already ran during the guide, in the background: no
                        // progress screen and no "You're all set" (iOS 824a30bb, owner 2026-11-26).
                        chatViewModel.finishOnboardingGuide()
                        navController.popBackStack()
                    }
                )
            }

            composable("kns_domains") {
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    // Your Usernames (Wallet's card; iOS 518fdc8c)
                    com.kachat.app.ui.screens.YourUsernamesScreen(
                        viewModel = walletViewModel,
                        onBack = { navController.popBackStack() },
                    )
                }
            }

            composable("settings_section/{sectionKey}") { backStackEntry ->
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    SettingsScreen(
                        navController = navController,
                        sectionKey = backStackEntry.arguments?.getString("sectionKey"),
                        // The shell's: Account Name saves as its page closes, which would cancel a save
                        // run from a view model scoped to this page.
                        walletViewModel = walletViewModel,
                        onSwitchAccount = { showAccountMenu = true },
                    )
                }
            }

            composable("cache_settings") {
                val cacheManager: com.kachat.app.services.CacheManager = hiltViewModel<com.kachat.app.viewmodels.CacheViewModel>().cacheManager
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    CacheSettingsScreen(
                        onBack = { navController.popBackStack() },
                        cacheManager = cacheManager,
                    )
                }
            }

            composable("open_source_licenses") {
                OpenSourceLicensesScreen(onBack = { navController.popBackStack() })
            }

            composable("connection_settings") {
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    ConnectionSettingsScreen(
                        onBack = { navController.popBackStack() }
                    )
                }
            }

            composable("language_settings") {
                LanguageSettingsScreen(
                    onBack = { navController.popBackStack() }
                )
            }

            composable("currency_settings") {
                CurrencySettingsScreen(
                    onBack = { navController.popBackStack() }
                )
            }

            composable("kaspa_explorer_settings") {
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    KaspaExplorerSettingsScreen(
                        onBack = { navController.popBackStack() }
                    )
                }
            }

            composable("quick_reaction_settings") {
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    QuickReactionSettingsScreen(
                        onBack = { navController.popBackStack() }
                    )
                }
            }

            composable(com.kachat.app.ui.screens.WhoCanMessageRoutes.SETTINGS) {
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides dockInset) {
                    com.kachat.app.ui.screens.WhoCanMessageSettingsScreen(
                        onBack = { navController.popBackStack() }
                    )
                }
            }

            // `group` is an optional query-style arg (defaults false) so the create button can
            // open this screen straight into group-builder mode.
            composable(
                "create_chat?group={group}",
                arguments = listOf(navArgument("group") { type = NavType.BoolType; defaultValue = false })
            ) { backStackEntry ->
                val startInGroupMode = backStackEntry.arguments?.getBoolean("group") ?: false
                // Back to Chats underneath: its dock slot, or Kaspa Hub with Chats open there.
                val chatsHome = if (AppTab.CHATS in DockLayout.dock.value) AppTab.CHATS.route else AppTab.HUB.route
                CreateChatScreen(
                    onBack = { navController.popBackStack() },
                    onChatCreated = { address ->
                        navController.navigate("chat/$address") {
                            popUpTo(chatsHome)
                        }
                    },
                    onGroupCreated = { groupId ->
                        navController.navigate("group_chat/$groupId") {
                            popUpTo(chatsHome)
                        }
                    },
                    startInGroupMode = startInGroupMode,
                    chatViewModel = chatViewModel
                )
            }

            whitePage("group_chat/{groupId}") { backStackEntry ->
                val groupId = backStackEntry.arguments?.getString("groupId") ?: return@whitePage
                // The messages run on under the dock, as iOS's do under its tab bar; the composer
                // sits just above it (LocalDockInset, see threadDockInset).
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides threadDockInset(dockInset)) {
                    // a fresh screen per group, never one group's state reused for another (iOS
                    // 46bde0ad `.id(group.id)`, audit 2026-12-01-3 C3)
                    key(groupId) {
                        GroupChatThreadScreen(navController = navController, groupId = groupId, chatViewModel = chatViewModel, walletViewModel = walletViewModel)
                    }
                }
            }

            composable("group_chat_info/{groupId}") { backStackEntry ->
                val groupId = backStackEntry.arguments?.getString("groupId") ?: return@composable
                GroupChatInfoScreen(navController = navController, groupId = groupId, chatViewModel = chatViewModel)
            }

            // Message Requests - people who wrote first and aren't accepted (iOS f7ca401).
            whitePage("message_requests") {
                com.kachat.app.ui.screens.MessageRequestsScreen(navController = navController, chatViewModel = chatViewModel)
            }

            // A group you were added to, waiting for your answer (iOS bfe9f022).
            composable("group_invite/{inviteId}") { backStackEntry ->
                val inviteId = backStackEntry.arguments?.getString("inviteId") ?: return@composable
                com.kachat.app.ui.screens.GroupInviteRequestScreen(navController = navController, inviteId = inviteId, chatViewModel = chatViewModel)
            }

            // Chat thread — navigated to from ChatsScreen. paymentMode is an optional query-style
            // arg (defaults false) so a "Pay in Kaspa" shortcut elsewhere (e.g. a group sender's
            // avatar menu) can land the user straight in payment-entry mode.
            whitePage(
                "chat/{contactId}?paymentMode={paymentMode}",
                arguments = listOf(navArgument("paymentMode") { type = NavType.BoolType; defaultValue = false })
            ) { backStackEntry ->
                val contactId = backStackEntry.arguments?.getString("contactId") ?: return@whitePage
                val startInPaymentMode = backStackEntry.arguments?.getBoolean("paymentMode") ?: false
                // The messages run on under the dock and the composer sits just above it, as the
                // group thread's does (see there).
                CompositionLocalProvider(com.kachat.app.ui.screens.LocalDockInset provides threadDockInset(dockInset)) {
                    ChatThreadScreen(
                        navController = navController,
                        contactId = contactId,
                        chatViewModel = chatViewModel,
                        walletViewModel = walletViewModel,
                        startInPaymentMode = startInPaymentMode
                    )
                }
            }

            composable("chess_game/{contactId}/{gameId}") { backStackEntry ->
                val contactId = backStackEntry.arguments?.getString("contactId") ?: return@composable
                val gameId = backStackEntry.arguments?.getString("gameId") ?: return@composable
                ChessGameScreen(
                    navController = navController,
                    contactId = contactId,
                    gameId = gameId,
                    chatViewModel = chatViewModel
                )
            }

            composable("chat_info/{contactId}") { backStackEntry ->
                val contactId = backStackEntry.arguments?.getString("contactId") ?: return@composable
                ChatInfoScreen(
                    contactId = contactId,
                    onBack = { navController.popBackStack() },
                    // Replaces this screen rather than stacking on it, so Back from the chat
                    // returns where User Info was opened from instead of to User Info again.
                    onOpenChat = { id ->
                        // Opened from that very chat: back to it, not a second copy on top.
                        val previous = navController.previousBackStackEntry
                        val fromThatChat = com.kachat.app.util.ConversationOwnership.isChatWith(previous?.destination?.route, previous?.arguments?.getString("contactId"), id)
                        navController.popBackStack()
                        if (!fromThatChat) navController.navigate("chat/$id")
                    },
                    onNavigateToNotificationSettings = { id -> navController.navigate("contact_notification_settings/$id") },
                )
            }

            composable(
                "contact_notification_settings/{contactId}",
                arguments = listOf(navArgument("contactId") { type = NavType.StringType })
            ) { backStackEntry ->
                val contactId = backStackEntry.arguments?.getString("contactId") ?: return@composable
                ContactNotificationSettingsScreen(
                    contactId = contactId,
                    onBack = { navController.popBackStack() }
                )
            }
        }

        // iOS's in-app toast for every screen: over a tab it sits above the dock, as iOS's sits
        // above the tab bar; a pushed screen has it above the navigation bar and keyboard.
        com.kachat.app.ui.screens.IosToastHost(
            modifier = Modifier.padding(bottom = if (dockShown) dockInset else 0.dp),
            bottomInsets = if (dockShown) {
                androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0)
            } else {
                androidx.compose.foundation.layout.WindowInsets.safeDrawing.only(androidx.compose.foundation.layout.WindowInsetsSides.Bottom)
            },
        )
        // A gift request waiting for its turn is counted down on its message in the link owner's chat, no toast (iOS
        // cbf88b2d, owner 2026-12-06): only the haptic as it goes out stays here, on every screen.
        com.kachat.app.ui.screens.covenants.GiftRequestCountdownHaptic()
        // Kaspa on hold to send from a Timed Vault: a banner drops in from the top over any tab (iOS 0c5a227d `VaultHoldDropBanner`)
        com.kachat.app.ui.screens.covenants.VaultHoldDropBanner(
            vaultManager, isForeground = com.kachat.app.ui.screens.rememberScreenRunning(androidx.lifecycle.Lifecycle.State.RESUMED),
        )
    }
    // Profile held, or Settings > Account > Switch Account: the saved accounts (iOS 1de489f0, owner
    // 2026-12-03)
    com.kachat.app.ui.screens.AccountMenu(
        slide = accountSlide,
        isPresented = showAccountMenu,
        onDismiss = { showAccountMenu = false },
    )
    // a question asked from outside a screen (a room link's Join), in the app's panel (iOS 1c54aa68 `PanelQuestionLayer`)
    com.kachat.app.ui.components.PanelQuestionLayer.Host()
    // Kaspa received while K is open: K's own banner over every screen and sheet (iOS f4e704f4 `ReceivedBanner`)
    com.kachat.app.ui.components.ReceivedBannerHost()
    } // Box
    } // LocalUriHandler
}

/**
 * The own address a tapped Profile-bell wallet row asks [MainShell] to open in its History sheet
 * (iOS 95e2cba `OwnAddressRoute.pending`). MainShell takes it and clears it.
 */
object OwnAddressRoute {
    val pending = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
}

/**
 * What a chat thread keeps clear for the dock: the whole dock. The part the keyboard already
 * covers comes off in the composer's layout (`threadDockPadding`), not here: read in composition,
 * the keyboard's height recomposed this nav entry and its composer on every frame of its slide
 * (audit 2026-11-27 Smoothness S8).
 */
@Suppress("NOTHING_TO_INLINE")
private inline fun threadDockInset(dockInset: Dp): Dp = dockInset

/**
 * One of your own addresses, opened from a tapped "Received" notification on its History tab
 * (iOS 13046ad `OwnAddressHistorySheet`): the chatting address or a spending address, each on the same screen you'd reach it through
 * (Profile > Chatting Address, Manage Addresses), resolved with its balance for the header. Those
 * screens already open on History; at the root of this sheet each puts Done top left in place of
 * its back arrow (closesWithDone), where iOS's sheet has its Done.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OwnAddressHistorySheet(
    address: String,
    walletViewModel: WalletViewModel,
    onOpenChat: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var resolved by remember { mutableStateOf<OwnAddressResolution?>(null) }
    /** Bumped by Try Again: resolves again (iOS `resolved = nil; resolved = await resolve()`). */
    var resolveAttempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(address, resolveAttempt) {
        resolved = null
        resolved = when {
            walletViewModel.address.value?.equals(address, ignoreCase = true) == true -> OwnAddressResolution.Chatting
            else -> when (val own = walletViewModel.resolveOwnSpendingAddress(address)) {
                is WalletViewModel.OwnSpendingAddress.Found -> OwnAddressResolution.Spending(own.entry)
                WalletViewModel.OwnSpendingAddress.BalanceUnavailable -> OwnAddressResolution.BalanceUnavailable
                null -> OwnAddressResolution.Unknown
            }
        }
    }
    com.kachat.app.ui.theme.IosSheetColors(grouped = true) {
        ModalBottomSheet(
            scrimColor = com.kachat.app.ui.theme.IosSheetScrim,
            shape = com.kachat.app.ui.theme.IosSheetShape,
            tonalElevation = com.kachat.app.ui.theme.IosSheetTonalElevation,
            windowInsets = androidx.compose.foundation.layout.WindowInsets.statusBars,
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = LocalAppColors.current.background,
            dragHandle = null,
            // Both screens it shows can reveal a private key (View Private Key / Export). The
            // sheet is a window of its own that the Activity's FLAG_SECURE doesn't cover, and the
            // key overlay can't reach it (material3 1.2's sheet window is not a
            // DialogWindowProvider), so the sheet itself is secure throughout.
            properties = androidx.compose.material3.ModalBottomSheetProperties(
                securePolicy = androidx.compose.ui.window.SecureFlagPolicy.SecureOn,
                isFocusable = true,
                shouldDismissOnBackPress = true,
            ),
        ) {
            // The sheet runs down behind the navigation bar, as iOS's does behind the home indicator;
            // its content stays above it.
            Column(Modifier.navigationBarsPadding()) {
                Box(Modifier.fillMaxSize()) {
                    when (val target = resolved) {
                        OwnAddressResolution.Chatting -> IdentityAddressDetailScreen(
                            onBack = onDismiss,
                            viewModel = walletViewModel,
                            onOpenChat = onOpenChat,
                            closesWithDone = true,
                            showsSendReceive = true,
                        )
                        is OwnAddressResolution.Spending -> SpendingAddressTxHistoryScreen(
                            index = target.entry.index,
                            onBack = onDismiss,
                            viewModel = walletViewModel,
                            onOpenChat = onOpenChat,
                            fallbackEntry = target.entry,
                            closesWithDone = true,
                            showsSendReceive = true,
                        )
                        OwnAddressResolution.Unknown, OwnAddressResolution.BalanceUnavailable, null -> Column(Modifier.fillMaxSize()) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
                                TextButton(onClick = onDismiss) {
                                    Text(
                                        androidx.compose.ui.res.stringResource(com.kachat.app.R.string.done),
                                        color = KaspaTeal,
                                    )
                                }
                            }
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                if (target == null) {
                                    CircularProgressIndicator(color = KaspaTeal)
                                } else if (target == OwnAddressResolution.BalanceUnavailable) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                        modifier = Modifier.padding(16.dp),
                                    ) {
                                        Text(
                                            androidx.compose.ui.res.stringResource(com.kachat.app.R.string.couldnt_load_address_balance),
                                            color = LocalAppColors.current.textSecondary,
                                            style = MaterialTheme.typography.bodyMedium,
                                            textAlign = TextAlign.Center,
                                        )
                                        TextButton(onClick = { resolveAttempt++ }) {
                                            Text(
                                                androidx.compose.ui.res.stringResource(com.kachat.app.R.string.try_again),
                                                color = KaspaTeal,
                                            )
                                        }
                                    }
                                } else {
                                    Text(
                                        androidx.compose.ui.res.stringResource(com.kachat.app.R.string.own_address_not_in_wallet),
                                        color = LocalAppColors.current.textSecondary,
                                        style = MaterialTheme.typography.bodyMedium,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(16.dp),
                                    )
                                }
                            }
                        }
                    }
                    // Copies from these screens confirm in the sheet's own toast.
                    com.kachat.app.ui.screens.IosToastHost(bottomInsets = com.kachat.app.ui.screens.SheetToastInsets)
                }
            }
        }
    }
}

/** Which of your addresses a "Received" notification named (iOS 13046ad `Resolved`). */
private sealed interface OwnAddressResolution {
    data object Chatting : OwnAddressResolution
    data class Spending(val entry: com.kachat.app.services.WalletService.SpendingAddressEntry) : OwnAddressResolution
    /** One of your spending addresses whose balance couldn't be read: Try Again, never 0. */
    data object BalanceUnavailable : OwnAddressResolution
    data object Unknown : OwnAddressResolution
}

/**
 * Profile held on the dock's copy over Posts' screens (iOS 4ae506da `KaPostsDockCopy`, owner 2026-12-12): it brings up
 * the saved accounts too, as on the real dock; holding it did nothing. The screens close first, then the menu comes up
 * and a tap on an account switches. The tap the release would make is skipped ([takeHeld]), for 1.5 s at most: a
 * finger slid off before lifting never taps.
 */
internal class DockCopyProfileHold(private val now: () -> Long = { android.os.SystemClock.uptimeMillis() }) {
    private var heldAt: Long? = null

    /** Profile was just held. */
    fun hold() {
        heldAt = now()
    }

    /** Whether the tap now is the held one's release (and it's used up). */
    fun takeHeld(): Boolean {
        val at = heldAt ?: return false
        heldAt = null
        return now() - at <= SKIP_WINDOW_MS
    }

    companion object {
        /** iOS's LongPressGesture(minimumDuration: 0.3). */
        const val HOLD_MS = 300L
        /** The screens' close, before the menu comes up (iOS's 0.35 s). */
        const val MENU_AFTER_MS = 350L
        /** How long the release's tap is waited for (iOS's 1.5 s). */
        const val SKIP_WINDOW_MS = 1_500L

        /** The menu opens unless an account switch is going or a sheet that can't be swiped away keeps the screens up. */
        fun mayOpen(switching: Boolean, canClose: Boolean): Boolean = !switching && canClose
    }
}

/**
 * A dock tab's label: 10 sp, smaller only as far as it must to fit its tab on one line (iOS 26's tab bar shrinks a label
 * only when it doesn't fit). Counting letters shrank "Notifications" on a wallet-only dock to 7 sp where 10 fitted.
 */
@Composable
private fun DockLabel(label: String, color: Color) {
    androidx.compose.foundation.layout.BoxWithConstraints(contentAlignment = Alignment.Center) {
        val measurer = androidx.compose.ui.text.rememberTextMeasurer()
        val widthPx = constraints.maxWidth
        val size = remember(label, widthPx) {
            // iOS 26's tab labels are medium weight, selected or not
            listOf(10f, 9f, 8f, 7f).firstOrNull { sp ->
                measurer.measure(
                    label,
                    androidx.compose.ui.text.TextStyle(fontSize = sp.sp, fontWeight = FontWeight.Medium),
                    maxLines = 1, softWrap = false,
                ).size.width <= widthPx
            } ?: 7f
        }
        Text(
            text = label,
            color = color,
            fontSize = size.sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            fontWeight = FontWeight.Medium,
        )
    }
}

/** A page iOS draws on white in Light ([com.kachat.app.ui.theme.PageColors]). */
private fun androidx.navigation.NavGraphBuilder.whitePage(
    route: String,
    arguments: List<androidx.navigation.NamedNavArgument> = emptyList(),
    content: @Composable androidx.compose.animation.AnimatedContentScope.(androidx.navigation.NavBackStackEntry) -> Unit,
) = composable(route, arguments) { entry ->
    val scope = this
    com.kachat.app.ui.theme.PageColors(white = true) { scope.content(entry) }
}
