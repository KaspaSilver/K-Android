package com.kachat.app.ui.screens

import com.kachat.app.util.tr
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBackIos
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.kachat.app.R
import com.kachat.app.repository.AppSettingsRepository
import com.kachat.app.ui.theme.IosRoundedFontFamily
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import com.kachat.app.util.KaspaUnit
import com.kachat.app.services.kachatnames.nowMs

// ---------------------------------------------------------------------------------------------
// The .kachat tab - the marketplace for KaChat's own names (iOS 148a5331 KachatMarketView, back from
// KaPay: KaChat-Wallet-Android KaChatHubSections.kt). A tab that starts in Kaspa Hub.
// ---------------------------------------------------------------------------------------------

/**
 * Kaspa Hub > .kachat: the marketplace for KaChat's own names - claim one, list it, buy one, peer
 * to peer and trustless (the name and the payment settle together on chain, no one holds either
 * in between).
 *
 * Where the registry isn't launched it is the live screen, empty, under "Coming soon" (iOS
 * 7227d69): search answers that registration isn't open, the tabs are the live pages with nothing
 * in them, and nothing reads or writes a registry. The placeholder pages (blank shapes, never
 * invented names or prices) remain only for a registry that is setting up.
 *
 * On testnet-10, and on mainnet since its launch (iOS ef6b21e), with the bundled registry manifest
 * verified, it is live
 * (KachatNamesLiveScreens.kt, iOS 5df42b4): search shows real availability and the price, Claim
 * registers, the tabs read the registry, registrations in flight show their progress, and a name
 * opens its live detail.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KachatMarketScreen(
    onBack: (() -> Unit)?,
) {
    // Only where names are live: elsewhere the live model is never built, so it makes no network calls.
    val live: KachatLiveViewModel? = if (KachatLive.isEnabled) hiltViewModel() else null
    // Kept above the full-screen swaps below, so a name's detail returns to the same search and tab
    // (iOS pushes it on a NavigationStack).
    // The open page (Marketplace, Available, Expired, Activity) - a See All, or `kapay://market` -
    // null on the screen itself (iOS 5848fb0).
    var page by remember { mutableStateOf<Int?>(null) }
    var searchText by remember { mutableStateOf("") }
    var liveSheet by remember { mutableStateOf<KachatHubSheet?>(null) }
    // Another Hub section opened over this one: a claim's sheet doesn't stay over it (iOS 7d3fc478 `onHubSectionLeft`,
    // audit 2026-12-08 M11, 2026-12-08-2 M4). A name's page stays as it was.
    OnHubSectionLeft { if (liveSheet is KachatHubSheet.Claim) liveSheet = null }
    if (live != null) {
        // Only while the section shows: kept hidden in Kaspa Hub, a LaunchedEffect made a status
        // request and a node call on every Hub tab selection (iOS 518fdc8c `onScreenPresence`,
        // audit 2026-11-24 #23).
        val liveStartScope = rememberCoroutineScope()
        OnScreenPresence(appear = { liveStartScope.launch { live.start() } }, disappear = {})
    }
    // The Marketplace page, opened by `kapay://market` (iOS 953b255 `takePendingMarketplace`):
    // taken once the screen is up, like the pending name below.
    val pendingMarketplace by KachatDeepLink.pendingMarketplace.collectAsState()
    LaunchedEffect(pendingMarketplace) {
        if (!pendingMarketplace) return@LaunchedEffect
        kotlinx.coroutines.delay(400)
        KachatDeepLink.pendingMarketplace.value = false
        page = 0
    }
    // A name a tapped notification pointed at (where names are live).
    // One name screen at a time (iOS b799091): the same name again leaves the open one as it is,
    // and another name replaces it (closed first, then opened) instead of piling up.
    var nameRoute by remember { mutableStateOf<String?>(null) }
    val routeScope = rememberCoroutineScope()
    val pendingName by KachatDeepLink.pendingName.collectAsState()
    // Taken once the screen is up (iOS's 0.4 s): a tap that arrives while it is up, after the tab
    // switch has landed, and a notification that opened this screen fresh (a cold start, or
    // .kachat not the open Kaspa Hub section), whose name is pushed once the screen has appeared
    // rather than in the same frame (iOS 04b0c2c).
    LaunchedEffect(pendingName) {
        if (pendingName == null || live == null) return@LaunchedEffect
        kotlinx.coroutines.delay(400)
        val name = KachatDeepLink.pendingName.value ?: return@LaunchedEffect
        KachatDeepLink.pendingName.value = null
        val open = nameRoute
        when {
            open == null -> nameRoute = name
            open == name -> Unit
            else -> {
                nameRoute = null
                routeScope.launch {
                    kotlinx.coroutines.delay(450)
                    nameRoute = name
                }
            }
        }
    }
    if (live != null) {
        nameRoute?.let { name ->
            KachatNameRouteScreen(name, onBack = { nameRoute = null }, vm = live)
            return
        }
    }
    // A listing opens over the market, and Buy / Make an Offer over the listing (iOS cd9e10c).
    var openListing by remember { mutableStateOf(false) }
    var listingSheet by remember { mutableStateOf<String?>(null) }
    if (live != null) {
        when (val sheet = liveSheet) {
            is KachatHubSheet.Detail -> {
                KachatLiveNameDetailScreen(sheet.info, onBack = { liveSheet = null }, vm = live)
                return
            }
            // a sheet over the market (iOS .sheet), not a full-screen swap
            is KachatHubSheet.Claim -> KachatClaimSheet(sheet.target, onClose = { liveSheet = null }, vm = live)
            null -> Unit
        }
    }
    when {
        listingSheet == "buy" -> { KachatBuyScreen(onClose = { listingSheet = null }); return }
        listingSheet == "offer" -> { KachatOfferScreen(onClose = { listingSheet = null }); return }
        openListing -> {
            KachatListingScreen(
                onBack = { openListing = false },
                onBuy = { listingSheet = "buy" },
                onOffer = { listingSheet = "offer" },
            )
            return
        }
    }
    // The stats button (top left): what usernames have paid the network (iOS 30eefd5b).
    var showFeeStats by remember { mutableStateOf(false) }
    if (showFeeStats && live != null) {
        KachatFeeStatsScreen(live.registry, onBack = { showFeeStats = false })
        return
    }
    if (onBack != null) BackHandler(onBack = onBack)
    // the search stays as typed, as iOS's stack keeps the screen under a page
    val closePage = { page = null }
    BackHandler(enabled = page != null, onBack = closePage)
    val colors = LocalAppColors.current
    var showHowItWorks by remember { mutableStateOf(false) }
    // How It Works is a full-screen dialog: it closes when another Hub section opens (iOS 7d3fc478, audit 2026-12-08 M11)
    OnHubSectionLeft { showHowItWorks = false }
    val pageTitles = listOf(
        stringResource(R.string.km_marketplace), stringResource(R.string.kn_available),
        stringResource(R.string.kn_status_expired), stringResource(R.string.km_activity)
    )
    // (smart-casts `live` to non-null where it is true)
    val isLive = live?.isLive == true
    // Pull to refresh once it's up, and to try again when it couldn't be reached (iOS 3404f8b7)
    val canRefresh = isLive || live?.ready == false
    val pullState = rememberPullToRefreshState(enabled = { canRefresh })
    LaunchedEffect(pullState.isRefreshing) {
        if (pullState.isRefreshing) {
            live?.refresh()
            pullState.endRefresh()
        }
    }

    Scaffold(
        containerColor = colors.background,
        // Runs on under the dock, as iOS's content runs on under its tab bar.
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
        topBar = {
            val shownPage = page
            if (shownPage != null) {
                // A page's own screen: Back, its name, the claims button (iOS 99ab88a pageScreen).
                IosToolbarRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.background)
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    leading = {
                        ToolbarGlassGroup {
                            ToolbarIconButton(Icons.Filled.ArrowBackIosNew, stringResource(R.string.back), closePage, tint = colors.textPrimary, iconSize = 20.dp)
                        }
                    },
                    principal = {
                        Text(pageTitles[shownPage], color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1)
                    },
                    trailing = { if (live != null) ToolbarGlassGroup { KachatClaimsButton(live) } },
                )
            } else {
                // iOS's bar: the connection dot on glass leading, the balance as the principal
                // item, and "?" on glass trailing (iOS 953b255). Names
                // being claimed show on the screen itself, under the search (iOS 5848fb0).
                Column {
                HubSectionTopBar(
                    onBack = onBack,
                    // what usernames have paid the network: 7 days, 30 days, all time (iOS 30eefd5b)
                    leading = {
                        if (isLive) ToolbarGlassGroup {
                            ToolbarIconButton(
                                Icons.Filled.BarChart,
                                stringResource(R.string.kn_fee_stats_title),
                                onClick = { showFeeStats = true },
                                iconSize = HubHelpIconSize,
                            )
                        }
                    },
                    actions = {
                        ToolbarIconButton(
                            Icons.Outlined.HelpOutline,
                            stringResource(R.string.km_how_it_works),
                            onClick = { showHowItWorks = true },
                            iconSize = HubHelpIconSize,
                        )
                    },
                )
                }
            }
        }
    ) { padding ->
      Box(Modifier.fillMaxSize().padding(padding).then(if (canRefresh) Modifier.nestedScroll(pullState.nestedScrollConnection) else Modifier)) {
        Column(
            // a swipe down takes the search keyboard away (owner 2026-12-09, iOS 22ddf6e1)
            modifier = Modifier.fillMaxSize().dismissKeyboardOnScroll(downOnly = true).verticalScroll(rememberScrollState())
                // a page: 8 under the bar; the screen's hero has its own (iOS 99ab88a pageScreen)
                .padding(top = if (page != null) 8.dp else 0.dp, bottom = LocalDockInset.current + 24.dp),
            // 24 between the screen's sections, 18 on a page (iOS 5848fb0)
            verticalArrangement = Arrangement.spacedBy(if (page == null) 24.dp else 18.dp)
        ) {
            val shownPage = page
            if (shownPage == null) {
                // Hero: the logo, "Claim your name on Kaspa" and the testnet / setting-up status
                // (iOS 27a4f39, 5848fb0).
                Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // "Usernames", where the ".kachat" wordmark was (owner, iOS 522fd9f4)
                    Text(
                        stringResource(R.string.shell54_usernames),
                        color = KaspaTeal,
                        fontSize = 34.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = IosRoundedFontFamily,
                        textAlign = TextAlign.Center,
                    )
                    Text(stringResource(R.string.kn_claim_your_name_on_kaspa), color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center)
                    if (isLive) {
                        KachatTestnetBadge()
                    } else if (KachatLive.isEnabled && live?.upgrading == true) {
                        // the bundled manifest is for the previous registry: a calm "setting up", no
                        // error (iOS d2e0673)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            KachatTestnetBadge()
                            SettingUpPill()
                        }
                        Text(
                            stringResource(R.string.kn_registry_being_upgraded),
                            color = colors.textSecondary,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 32.dp)
                        )
                    } else if (!KachatLive.isEnabled) {
                        // only where names haven't launched
                        ComingSoonPill()
                    } else {
                        // still connecting, or it couldn't be reached: the network, and why (iOS 3404f8b7)
                        KachatTestnetBadge()
                        val setupError = live?.setupError
                        if (live != null && live.ready == false && setupError != null) {
                            Text(
                                LocalContext.current.kachatErrorText(setupError),
                                color = colors.textSecondary,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 32.dp)
                            )
                        }
                    }
                }
                // What most people come for, first under the logo: the name search, with Claim on a
                // free name (iOS 5848fb0 `KachatNameSearchCard`).
                KachatNameSearchCard(
                    searchText = searchText,
                    onSearchText = { searchText = it },
                    live = live,
                    onOpen = { liveSheet = KachatHubSheet.Detail(it) },
                    onClaim = { liveSheet = KachatHubSheet.Claim(it) },
                )
                if (isLive) {
                    KachatHubLiveSections(
                        live,
                        onPage = { page = it },
                        onOpen = { liveSheet = KachatHubSheet.Detail(it) },
                        onClaim = { liveSheet = KachatHubSheet.Claim(it) },
                    )
                }
            } else {
                if (KachatLive.isEnabled && !isLive && live?.upgrading != true) {
                    // on its way, or unreachable (the header says why): never the placeholders (iOS 3404f8b7)
                    if (live?.ready == null) {
                        Box(Modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
                            com.kachat.app.ui.theme.IosActivityIndicator(color = colors.textSecondary)
                        }
                    }
                }
                // Live, or not launched here (mainnet): the same pages - empty on mainnet, where `live`
                // is null (iOS 7227d69). The placeholder pages remain only for a testnet registry that
                // is setting up.
                else if (isLive || !com.kachat.app.services.kachatnames.KachatNamesService.isLaunched) {
                    when (shownPage) {
                        0 -> KachatLiveMarketPage(live, onOpen = { liveSheet = KachatHubSheet.Detail(it) })
                        1 -> KachatLiveAvailablePage(
                            live,
                            onOpen = { liveSheet = KachatHubSheet.Detail(it) },
                            onClaim = { liveSheet = KachatHubSheet.Claim(it) },
                        )
                        2 -> KachatLiveExpiredPage(live, onOpen = { liveSheet = KachatHubSheet.Detail(it) })
                        else -> KachatLiveActivityPage(live)
                    }
                } else {
                    when (shownPage) {
                        0 -> MarketPage(onOpenListing = { openListing = true })
                        1 -> AvailablePage()
                        2 -> ExpiredPage()
                        else -> ActivityPage()
                    }
                }
            }
        }
        if (canRefresh) PullToRefreshContainer(state = pullState, modifier = Modifier.align(Alignment.TopCenter))
      }
    }

    if (showHowItWorks) {
        // The "?" opens About .kachat full screen (iOS 3d126db `KachatHelpView`, a fullScreenCover):
        // How It Works and Pricing.
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { showHowItWorks = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            com.kachat.app.ui.screens.ForceFullScreenDialogWindow()
            KachatHelpScreen(isLive = KachatLive.isEnabled && live?.upgrading != true, service = live?.service, onClose = { showHowItWorks = false })
        }
    }
}

/**
 * The .kachat screen's search, first under the logo (iOS 5848fb0 `KachatNameSearchCard`): "Type the
 * name you want", and whether it's free (Claim) or taken (it opens). Where registration isn't
 * open, a typed name says so.
 */
@Composable
private fun KachatNameSearchCard(
    searchText: String,
    onSearchText: (String) -> Unit,
    live: KachatLiveViewModel?,
    onOpen: (com.kachat.app.services.kachatnames.NameInfo) -> Unit,
    onClaim: (KachatClaimTarget) -> Unit,
) {
    val colors = LocalAppColors.current
    val isLive = live?.isLive == true
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(colors.surface)
                .border(1.2.dp, KaspaTeal.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Default.Search, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(22.dp))
            val textStyle = androidx.compose.ui.text.TextStyle(color = colors.textPrimary, fontSize = 20.sp)
            androidx.compose.foundation.text.BasicTextField(
                value = searchText,
                onValueChange = onSearchText,
                singleLine = true,
                textStyle = textStyle,
                cursorBrush = androidx.compose.ui.graphics.SolidColor(KaspaTeal),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrect = false,
                    // it searches as you type: the key only closes the keyboard (iOS 22ddf6e1)
                    imeAction = androidx.compose.ui.text.input.ImeAction.Done,
                ),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { focus.clearFocus() }),
                modifier = Modifier.weight(1f),
                decorationBox = { field ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (searchText.isEmpty()) {
                            Text(stringResource(R.string.km_type_the_name_you_want), style = textStyle.copy(color = colors.textTertiary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        field()
                    }
                },
            )
            if (searchText.isNotEmpty()) {
                val clear = stringResource(R.string.clear)
                Icon(
                    Icons.Default.Cancel,
                    contentDescription = clear,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(20.dp).clip(CircleShape).clickable { onSearchText("") },
                )
            }
        }
        val typed = searchText.trim().lowercase()
        if (typed.isNotEmpty() && isLive) {
            KachatLiveSearchResult(live, typed, onOpen = onOpen, onClaim = onClaim)
        } else if (typed.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.surface).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(com.kachat.app.models.KachatNameLabel.display(typed), color = colors.textPrimary, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    // still connecting isn't "not open" (iOS 3404f8b7)
                    val setupError = live?.setupError
                    val why = when {
                        KachatLive.isEnabled && live?.ready == null -> stringResource(R.string.indexer_status_checking)
                        KachatLive.isEnabled && live?.upgrading != true && setupError != null -> LocalContext.current.kachatErrorText(setupError)
                        else -> stringResource(R.string.km_registration_not_open)
                    }
                    Text(why, color = colors.textSecondary, fontSize = 12.sp)
                }
                Button(onClick = {}, enabled = false) { Text(stringResource(R.string.km_claim)) }
            }
        }
    }
}

/**
 * The .kachat screen under the search, where names are live (iOS 5848fb0 `liveSections`): any
 * claims in progress, your names, then a short row of each page - Available, For sale, Expired -
 * and the latest activity, each with See All for the full page ([onPage]: 0 Marketplace,
 * 1 Available, 2 Expired, 3 Activity).
 */
@Composable
private fun KachatHubLiveSections(
    live: KachatLiveViewModel,
    onPage: (Int) -> Unit,
    onOpen: (com.kachat.app.services.kachatnames.NameInfo) -> Unit,
    onClaim: (KachatClaimTarget) -> Unit,
) {
    val colors = LocalAppColors.current
    val pending by live.actions.pending.collectAsState()
    val claiming = com.kachat.app.services.kachatnames.KachatNamesActions.openRegistrations(pending)
    if (claiming.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            KachatHubHeader(stringResource(R.string.kn_claiming_title))
            claiming.forEach { registration ->
                key(registration.id) { KachatRegistrationCard(registration, live) }
            }
        }
    }
    // your names, without any that lapsed (they're no longer yours)
    val graceMs = live.graceMs
    val ownNames = live.mine.filter { it.status(graceMs) != com.kachat.app.services.kachatnames.Status.LAPSED }
    if (ownNames.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            KachatHubHeader(stringResource(R.string.kn_your_names))
            KachatHubCarousel(ownNames) { n ->
                // each opens its page (renew, list, transfer, the profile)
                KachatNameTile(n.name, modifier = Modifier.width(KachatHubTileWidth), onClick = { onOpen(n) }) {
                    kachatNameBadge(n, graceMs)?.let {
                        Text(it, color = colors.warning, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                    kachatNameExpiryLine(n, graceMs)?.let {
                        Text(it, color = colors.textSecondary, fontSize = 11.sp, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
    val loadError = live.loadError
    when {
        !live.loaded -> Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
            com.kachat.app.ui.theme.IosActivityIndicator()
        }
        loadError != null -> Text(
            LocalContext.current.kachatErrorText(loadError),
            color = colors.textSecondary,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp),
        )
        else -> {
            if (live.lapsed.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    KachatHubHeader(stringResource(R.string.kn_available), onSeeAll = { onPage(1) })
                    KachatHubCarousel(live.lapsed.take(12)) { n ->
                        KachatLapsedTile(n, live, onOpen = { onOpen(n) }, onClaim = onClaim, modifier = Modifier.width(KachatHubTileWidth))
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                KachatHubHeader(stringResource(R.string.kn_for_sale), onSeeAll = if (live.listings.isEmpty()) null else ({ onPage(0) }))
                if (live.listings.isEmpty()) {
                    KachatLiveEmpty(stringResource(R.string.kn_no_listings))
                } else {
                    KachatHubCarousel(live.listings.take(12)) { n ->
                        KachatListingTile(n, live, onOpen = { onOpen(n) }, modifier = Modifier.width(KachatHubTileWidth))
                    }
                }
            }
            if (live.grace.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    KachatHubHeader(stringResource(R.string.kn_status_expired), onSeeAll = { onPage(2) })
                    KachatHubCarousel(live.grace.take(12)) { n ->
                        KachatGraceTile(n, live, onOpen = { onOpen(n) }, modifier = Modifier.width(KachatHubTileWidth))
                    }
                }
            }
            if (live.activity.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    KachatHubHeader(stringResource(R.string.km_recent_activity), onSeeAll = { onPage(3) })
                    val latest = live.activity.take(4)
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).kachatGlass(colors)) {
                        latest.forEachIndexed { index, e ->
                            KachatEventRow(e, showName = true)
                            if (index < latest.lastIndex) {
                                HorizontalDivider(Modifier.padding(start = 56.dp), color = colors.divider, thickness = 0.5.dp)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A tile's width in the .kachat screen's rows (iOS 5848fb0 `tileWidth`). */
private val KachatHubTileWidth = 158.dp

/** A section's title on the .kachat screen, with See All when it has a full page (iOS 5848fb0
 *  `hubHeader`). */
@Composable
private fun KachatHubHeader(title: String, onSeeAll: (() -> Unit)? = null) {
    val colors = LocalAppColors.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 20.sp, modifier = Modifier.weight(1f))
        if (onSeeAll != null) {
            Text(
                stringResource(R.string.kn_see_all),
                color = KaspaTeal,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onSeeAll).padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
    }
}

/** A row of tiles that scrolls sideways, 16 in from each edge (iOS 5848fb0 `carousel`). */
@Composable
private fun <T> KachatHubCarousel(items: List<T>, tile: @Composable (T) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        items.forEach { tile(it) }
    }
}

/** iOS's "questionmark.circle" in a toolbar: a 22pt glyph, which Material's 20/24 circle reaches
 *  at 26. */
internal val HubHelpIconSize = 26.dp

// HubSectionTopBar and HubUnderlineTabBar: KaChat's own, in SectionBars.kt.

/**
 * Where a tapped `.kachat` name notification lands (iOS KachatDeepLink, beeedd4): the name, kept
 * until the `.kachat` screen is on screen to take it, so a cold start from the notification still
 * opens the name.
 */
object KachatDeepLink {
    val pendingName = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** The Marketplace page, asked for by `kapay://market` (iOS 953b255): it survives a cold start
     *  and sign-in, until the `.kachat` screen takes it. */
    val pendingMarketplace = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** The .kachat tab itself, asked for by Your Domains > .kachat's Claim a Name (iOS 3d126db
     *  `PendingTabRoute.pending = .kachatNames`): MainShell switches to it, as a dock tap does. */
    val pendingTab = kotlinx.coroutines.flow.MutableStateFlow(false)
}

/** What the live hub shows over itself (iOS NavigationLink / .sheet): a name's detail, or the
 *  claim sheet. */
private sealed class KachatHubSheet {
    class Detail(val info: com.kachat.app.services.kachatnames.NameInfo) : KachatHubSheet()
    class Claim(val target: KachatClaimTarget) : KachatHubSheet()
}

/**
 * The name a notification pointed at (iOS KachatNameRouteView, b799091): its live detail once
 * looked up, or - when it was released, reclaimed or expired past grace since - the name as free
 * to claim, with its price and Claim (iOS eea52b2 `claimLookup`). A failed lookup offers Try Again.
 */
@Composable
private fun KachatNameRouteScreen(name: String, onBack: () -> Unit, vm: KachatLiveViewModel) {
    var found by remember(name) { mutableStateOf<KachatRouteFound?>(null) }
    var attempt by remember(name) { mutableIntStateOf(0) }
    var claimTarget by remember(name) { mutableStateOf<KachatClaimTarget?>(null) }
    LaunchedEffect(name, attempt) {
        found = null
        found = try {
            when (val l = vm.registry.claimLookup(name)) {
                is com.kachat.app.services.kachatnames.Lookup.Registered -> KachatRouteFound.Registered(l.info)
                is com.kachat.app.services.kachatnames.Lookup.Free -> KachatRouteFound.Free(l.gap)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            KachatRouteFound.Failed
        }
    }
    // a sheet over the name (iOS .sheet)
    claimTarget?.let { target ->
        KachatClaimSheet(target, onClose = { claimTarget = null }, vm = vm)
    }
    when (val f = found) {
        is KachatRouteFound.Registered -> KachatLiveNameDetailScreen(f.info, onBack = onBack, vm = vm)
        is KachatRouteFound.Free -> KachatFreeNameScreen(name, f.gap, onBack = onBack, onClaim = { claimTarget = it }, vm = vm)
        KachatRouteFound.Failed -> KachatNameLookupScreen(name, onBack = onBack, onRetry = { attempt++ })
        null -> KachatNameLookupScreen(name, onBack = onBack, onRetry = null)
    }
}

private sealed class KachatRouteFound {
    class Registered(val info: com.kachat.app.services.kachatnames.NameInfo) : KachatRouteFound()
    class Free(val gap: com.kachat.app.services.kachatnames.GapInfo?) : KachatRouteFound()
    object Failed : KachatRouteFound()
}

@Composable
private fun SettingUpPill() {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(KaspaTeal.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.Hardware, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(4.dp))
        Text(stringResource(R.string.kn_setting_up), color = KaspaTeal, fontWeight = FontWeight.Bold, fontSize = 12.sp)
    }
}

@Composable
private fun ComingSoonPill() {
    Text(
        stringResource(R.string.coming_soon),
        color = KaspaTeal,
        fontWeight = FontWeight.Bold,
        fontSize = 12.sp,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(KaspaTeal.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 4.dp)
    )
}

/** A redacted text-shaped block: where a real value will go, with nothing invented in it. */
@Composable
private fun Redacted(width: Int, height: Int = 14, color: Color = LocalAppColors.current.textSecondary.copy(alpha = 0.25f)) {
    Box(Modifier.size(width.dp, height.dp).clip(RoundedCornerShape(4.dp)).background(color))
}

@Composable
private fun SectionHeader(title: String, detail: String?) {
    Column(Modifier.padding(horizontal = 16.dp)) {
        Text(title, color = LocalAppColors.current.textPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        if (detail != null) Text(detail, color = LocalAppColors.current.textSecondary, fontSize = 12.sp)
    }
}

@Composable
private fun MarketPage(onOpenListing: () -> Unit) {
    val colors = LocalAppColors.current
    Column(verticalArrangement = Arrangement.spacedBy(18.dp), modifier = Modifier.padding(top = 4.dp)) {
        SectionHeader(stringResource(R.string.kn_for_sale), null)
        KachatNameGrid(List(4) { it }) {
            TilePlaceholder(onClick = onOpenListing)
        }
        OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(48.dp)) {
            Icon(Icons.Outlined.Sell, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.km_list_a_name), fontWeight = FontWeight.Bold)
        }
        Text(
            stringResource(R.string.km_listings_appear),
            color = colors.textSecondary,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/** A name tile's shape, redacted: no invented name or price (iOS 27a4f39 `tilePlaceholder`). */
@Composable
private fun TilePlaceholder(onClick: (() -> Unit)? = null) {
    KachatNameTile(name = null, onClick = onClick) {
        Redacted(60, 15)
    }
}

@Composable
private fun ExpiredPage() {
    val colors = LocalAppColors.current
    Column(verticalArrangement = Arrangement.spacedBy(18.dp), modifier = Modifier.padding(top = 4.dp)) {
        SectionHeader(stringResource(R.string.kn_status_expired), null)
        KachatNameGrid(List(2) { it }) {
            TilePlaceholder()
        }
        Text(
            stringResource(R.string.km_grace_appear),
            color = colors.textSecondary,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun AvailablePage() {
    val colors = LocalAppColors.current
    Column(verticalArrangement = Arrangement.spacedBy(18.dp), modifier = Modifier.padding(top = 4.dp)) {
        SectionHeader(stringResource(R.string.kn_available), null)
        KachatNameGrid(List(2) { it }) {
            TilePlaceholder()
        }
        Text(
            stringResource(R.string.km_expired_appear),
            color = colors.textSecondary,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun ActivityPage() {
    val colors = LocalAppColors.current
    val icons = listOf(Icons.Outlined.Sell, Icons.Outlined.ShoppingCart, Icons.Default.AlternateEmail, Icons.Default.SwapHoriz)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 4.dp)) {
        SectionHeader(stringResource(R.string.km_recent_activity), stringResource(R.string.kn_activity_all_detail))
        Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(16.dp)).background(colors.surface)) {
            icons.forEachIndexed { index, icon ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.width(28.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Redacted(140)
                        Redacted(40, 10)
                    }
                    Redacted(50)
                }
                if (index < icons.lastIndex) HorizontalDivider(Modifier.padding(start = 56.dp), color = colors.background)
            }
        }
        Text(
            stringResource(R.string.km_activity_appears),
            color = colors.textSecondary,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

// ---------------------------------------------------------------------------------------------
// The .kachat names guide (iOS b000310, cdc5611, KachatSetupGuideView).
// ---------------------------------------------------------------------------------------------

/**
 * The guide's fixed two-button footer: Previous left, Next right, same place on every step so it
 * can be tapped through without chasing buttons. Matches the KaChat setup guide's bar.
 *
 * A disabled Previous renders dimmed rather than vanishing, so Next never moves between steps.
 */
@Composable
fun KnsWizardBottomBar(
    onBack: (() -> Unit)?,
    onNext: (() -> Unit)?,
    nextLabel: String = tr(R.string.kcn_kp_next_bc981),
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Button(
            onClick = { onBack?.invoke() },
            enabled = onBack != null,
            modifier = Modifier.weight(1f),
            colors = ButtonDefaults.buttonColors(
                containerColor = LocalAppColors.current.surface,
                contentColor = LocalAppColors.current.textPrimary,
            ),
        ) {
            Text(stringResource(R.string.kg_previous), fontWeight = FontWeight.Bold)
        }
        Button(
            onClick = { onNext?.invoke() },
            enabled = onNext != null,
            modifier = Modifier.weight(1f),
            colors = ButtonDefaults.buttonColors(containerColor = KaspaTeal, contentColor = Color.Black),
        ) {
            Text(nextLabel, fontWeight = FontWeight.Bold)
        }
    }
}

/**
 * The .kachat names guide: claim a name, how a name works, make it your name, keep it. Opened
 * from Settings > Help (iOS 3d126db).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KachatSetupGuideScreen(onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val colors = LocalAppColors.current
    var step by remember { mutableIntStateOf(0) }
    val last = 4
    Scaffold(
        containerColor = colors.background,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.s561_usernames_guide), color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp) },
                navigationIcon = {
                    SheetBarButton(stringResource(R.string.kg_close), onClick = onClose, modifier = Modifier.padding(start = 12.dp))
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = colors.background)
            )
        },
        bottomBar = {
            KnsWizardBottomBar(
                onBack = if (step > 0) ({ step -= 1 }) else null,
                onNext = { if (step < last) step += 1 else onClose() },
                nextLabel = stringResource(if (step == last) R.string.done else R.string.kg_next),
                modifier = Modifier.navigationBarsPadding(),
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(top = 12.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // One dot per step before the last, filled up to the current one.
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (dot in 0 until last) {
                    Box(
                        Modifier
                            .height(8.dp)
                            .width(if (dot == step) 22.dp else 8.dp)
                            .clip(RoundedCornerShape(50))
                            .background(if (dot <= step) KaspaTeal else colors.surfaceVariant)
                    )
                }
            }
            @Composable
            fun header(icon: @Composable () -> Unit, title: Int, body: Int) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
                    Box(Modifier.height(64.dp), contentAlignment = Alignment.Center) { icon() }
                    Text(stringResource(title), color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 22.sp, textAlign = TextAlign.Center)
                    Text(stringResource(body), color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center)
                }
            }
            @Composable
            fun bulletList(lines: List<Int>) {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.surface).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    lines.forEach { line ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                            Icon(Icons.Default.CheckCircle, null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(stringResource(line), color = colors.textPrimary, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
            when (step) {
                0 -> {
                    header({ KachatWordmark(56.dp) }, R.string.kg_claim_title, R.string.kg_claim_body)
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.surface).padding(12.dp)) {
                            // no ".kachat" after it: the ending is never shown (iOS 522fd9f4)
                            Text("yourname", color = colors.textTertiary, modifier = Modifier.weight(1f))
                        }
                        Text(stringResource(R.string.kg_claim_hint), color = colors.textSecondary, fontSize = 12.sp)
                    }
                }
                1 -> {
                    header({ Icon(Icons.Default.Verified, null, tint = KaspaTeal, modifier = Modifier.size(48.dp)) }, R.string.kg_how_title, com.kachat.app.services.WalletOnly.word(R.string.kg_how_body))
                    bulletList(listOf(R.string.kg_how_commit, R.string.kg_how_period, R.string.kg_how_miners))
                }
                2 -> {
                    header({ Icon(Icons.Default.Badge, null, tint = KaspaTeal, modifier = Modifier.size(46.dp)) }, R.string.kg_use_title, R.string.kg_use_body)
                    bulletList(listOf(R.string.kg_use_find, R.string.kg_use_pay, R.string.kg_use_link))
                }
                3 -> {
                    header({ Icon(Icons.Default.Autorenew, null, tint = KaspaTeal, modifier = Modifier.size(46.dp)) }, R.string.kg_keep_title, R.string.kg_keep_body)
                    bulletList(listOf(R.string.kg_keep_renew, R.string.kg_keep_grace, R.string.kg_keep_transfer))
                }
                else -> header({ Icon(Icons.Default.Verified, null, tint = KaspaTeal, modifier = Modifier.size(52.dp)) }, R.string.kg_finished_title, R.string.kg_finished_body)
            }
        }
    }
}


/**
 * One listing in the .kachat marketplace (iOS cd9e10c, KachatListingDetailView): the name and its
 * price, Buy Now / Make an Offer / Message the seller, the open offers and the history. UI only,
 * like the rest of the marketplace: every name, price, seller and offer is a blank shape and every
 * final action is disabled; Buy and Make an Offer still open their forms.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KachatListingScreen(onBack: () -> Unit, onBuy: () -> Unit, onOffer: () -> Unit) {
    BackHandler(onBack = onBack)
    val colors = LocalAppColors.current
    Scaffold(
        containerColor = colors.background,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.kl_listing), color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp) },
                navigationIcon = { SheetBarBackButton(onBack, Modifier.padding(start = 12.dp)) },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = colors.background)
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(vertical = 16.dp).padding(bottom = 100.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(16.dp)).background(colors.surface).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(18.dp)).background(KaspaTeal), contentAlignment = Alignment.Center) {
                    Redacted(140, 22, Color.Black.copy(alpha = 0.25f))
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.kl_price), color = colors.textSecondary, fontSize = 12.sp)
                        Redacted(80, 20)
                    }
                    Redacted(60, 10)
                }
                ComingSoonPill()
            }
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = onBuy, modifier = Modifier.weight(1f).height(48.dp), colors = ButtonDefaults.buttonColors(containerColor = KaspaTeal, contentColor = Color.Black)) {
                    Icon(Icons.Outlined.ShoppingCart, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.kl_buy_now), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                OutlinedButton(onClick = onOffer, modifier = Modifier.weight(1f).height(48.dp)) {
                    Icon(Icons.Outlined.PanTool, null, tint = KaspaTeal, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.kl_make_offer), color = KaspaTeal, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(stringResource(R.string.kl_seller), null)
                Row(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(16.dp)).background(colors.surface).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).clip(CircleShape).background(KaspaTeal.copy(alpha = 0.25f)))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Redacted(120)
                        Text(stringResource(R.string.kl_seller_detail), color = colors.textSecondary, fontSize = 12.sp)
                    }
                    Spacer(Modifier.width(8.dp))
                    // Opens a 1:1 chat with the seller once listings are real.
                    OutlinedButton(onClick = {}, enabled = false) { Text(stringResource(R.string.kl_message), fontSize = 14.sp) }
                }
            }
            ListingPlaceholderList(stringResource(R.string.kl_offers), stringResource(R.string.kl_offers_on_name), List(3) { Icons.Outlined.PanTool })
            ListingPlaceholderList(stringResource(R.string.kl_history), null, listOf(Icons.Outlined.Sell, Icons.Default.SwapHoriz, KachatSymbols.AtBadgePlus))
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(Icons.Outlined.ShoppingCart to R.string.kl_note_buy, Icons.Outlined.Lock to R.string.kl_note_offer).forEach { (icon, text) ->
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(icon, null, tint = colors.textSecondary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(KaspaUnit.label(stringResource(text)), color = colors.textSecondary, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ListingPlaceholderList(title: String, detail: String?, icons: List<ImageVector>) {
    val colors = LocalAppColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(title, detail)
        Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(16.dp)).background(colors.surface)) {
            icons.forEachIndexed { index, icon ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, tint = KaspaTeal, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) { Redacted(120); Redacted(50, 10) }
                    Redacted(50)
                }
                if (index < icons.lastIndex) HorizontalDivider(Modifier.padding(start = 50.dp), color = colors.divider, thickness = 0.5.dp)
            }
        }
    }
}

/** A Form-style sheet with Cancel top left, full height (iOS 6dd5578). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KachatFormSheet(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onClose)
    val colors = LocalAppColors.current
    Scaffold(
        containerColor = colors.background,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(title, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp) },
                navigationIcon = { SheetBarButton(stringResource(R.string.cancel), onClick = onClose, modifier = Modifier.padding(start = 12.dp)) },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = colors.background)
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

@Composable
private fun SummaryRow(title: String, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = LocalAppColors.current.textPrimary, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
        Redacted(70)
    }
}

/** Buy at the listed price: what you pay, then one confirmation. Disabled until names launch. */
@Composable
private fun KachatBuyScreen(onClose: () -> Unit) {
    KachatFormSheet(stringResource(R.string.kl_buy_name), onClose) {
        SettingsSection(title = null) {
            SummaryRow(stringResource(R.string.kl_name)); SettingsDivider()
            SummaryRow(stringResource(R.string.kl_price)); SettingsDivider()
            SummaryRow(stringResource(R.string.kl_network_fee)); SettingsDivider()
            SummaryRow(stringResource(R.string.kl_total), bold = true)
        }
        SettingsFooter(stringResource(R.string.kl_buy_footer))
        Spacer(Modifier.height(16.dp))
        SettingsSection(title = null) {
            Text(
                stringResource(R.string.kl_confirm_purchase),
                color = LocalAppColors.current.textTertiary,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).wrapContentHeight()
            )
        }
        SettingsFooter(stringResource(R.string.kl_buying_opens))
    }
}

/** Make an offer: an amount, how long it stands, and what happens to the KAS meanwhile. The amount
 *  and expiry can be set so the form can be tried; sending is disabled until names launch. */
@Composable
private fun KachatOfferScreen(onClose: () -> Unit) {
    var amount by remember { mutableStateOf("") }
    var expiry by remember { mutableIntStateOf(1) }
    val colors = LocalAppColors.current
    KachatFormSheet(stringResource(R.string.kl_make_offer), onClose) {
        SettingsSection(title = null) {
            SummaryRow(stringResource(R.string.kl_name)); SettingsDivider()
            SummaryRow(stringResource(R.string.kl_listed_at))
        }
        Spacer(Modifier.height(16.dp))
        SettingsSection(title = stringResource(R.string.kl_your_offer)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                TextField(
                    value = amount,
                    // Thousands commas while shown, stored plain (iOS 40c5258).
                    onValueChange = { amount = KaspaAmountGrouping.ungrouped(it, previous = amount).filter { c -> c.isDigit() || c == '.' } },
                    visualTransformation = KaspaAmountGrouping.visualTransformation,
                    placeholder = { Text("0", color = colors.textTertiary, fontSize = 20.sp) },
                    singleLine = true,
                    textStyle = LocalTextStyle.current.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
                    keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                        focusedTextColor = colors.textPrimary, unfocusedTextColor = colors.textPrimary, cursorColor = KaspaTeal,
                    ),
                    modifier = Modifier.weight(1f)
                )
                Text(KaspaUnit.symbol, color = colors.textSecondary)
            }
        }
        SettingsFooter(KaspaUnit.label(stringResource(R.string.kn_offer_locked_decline)))
        Spacer(Modifier.height(16.dp))
        SettingsSection(title = stringResource(R.string.kl_expires_after)) {
            // the cycle button: time frames are never a row of pills (iOS 7d3fc478, owner 2026-12-08; audit 2026-12-08-4
            // L29). Up to 7 days, the app's cap on offers (KachatNamesActions.MAX_OFFER_DAYS, iOS 49c0baa).
            val expiryLabels = listOf(R.string.kl_1d, R.string.kl_3d, R.string.kl_7d)
            Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.Center) {
                com.kachat.app.ui.components.CycleCapsuleButton(
                    options = expiryLabels.indices.toList(),
                    selection = expiry,
                    onSelect = { expiry = it },
                    title = { stringResource(expiryLabels[it]) },
                    hint = stringResource(R.string.ex_switches_period),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        SettingsSection(title = null) {
            Text(
                stringResource(R.string.kl_send_offer),
                color = colors.textTertiary,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).wrapContentHeight()
            )
        }
        SettingsFooter(stringResource(R.string.kl_offers_open))
    }
}

// MARK: - An address's .kachat names

/**
 * The Domains tab of every screen that shows an address's history - Manage Addresses, Cold
 * Storage and the chatting address: the usernames (.kachat names) that address holds, the only
 * name service since 2026-11-23 (iOS 518fdc8c `AddressDomainsTab`). With an [address] it is that
 * address's own live list ([KachatAddressLiveNamesList], iOS 881ada6) - empty where the registry
 * isn't launched; without one, the "coming" note (kept, unreachable).
 */
@Composable
fun KachatAddressDomainsList(
    address: String? = null,
    onOpen: (com.kachat.app.services.kachatnames.NameInfo) -> Unit = {},
    /** Extra room at the scroll's end for what floats over the page's foot (its bar, the dock). */
    bottomPadding: androidx.compose.ui.unit.Dp = 0.dp,
) {
    if (address != null && com.kachat.app.services.kachatnames.KachatNamesService.isEnabled) {
        KachatAddressLiveNamesList(address, onOpen, bottomPadding = bottomPadding)
    } else {
        KachatAddressComingNote()
    }
}

/**
 * One address's .kachat names - Manage Addresses (spending), the chatting address and KasSigner
 * each show their own address's names in its .kachat tab, with the same cards and detail screen as
 * Your Domains > .kachat; [onOpen] opens the detail, which knows which of your addresses holds the
 * name (a KasSigner one is read-only). Where the registry isn't launched (mainnet) nothing is read:
 * the tab is its empty state (iOS 881ada6 `KachatAddressLiveNamesList`, 7227d69).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KachatAddressLiveNamesList(
    address: String,
    onOpen: (com.kachat.app.services.kachatnames.NameInfo) -> Unit,
    vm: KachatLiveViewModel? = if (com.kachat.app.services.kachatnames.KachatNamesService.isLaunched) hiltViewModel() else null,
    bottomPadding: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val colors = LocalAppColors.current
    // `vm` is null for the screen's whole life on mainnet, so these calls are never conditional in practice.
    val revision = vm?.registry?.revision?.collectAsState()?.value
    val upgrading = vm?.service?.registryUpgrading?.collectAsState()?.value == true
    var names by remember { mutableStateOf<List<com.kachat.app.services.kachatnames.NameInfo>>(emptyList()) }
    var loaded by remember { mutableStateOf(vm == null) }
    var loadFailed by remember { mutableStateOf(false) }
    // Retry reads again (iOS 1c54aa68, audit 2026-12-10-3 L13)
    var retries by remember { mutableStateOf(0) }
    LaunchedEffect(address, revision, retries) {
        val key = com.kachat.app.services.kachatnames.KachatNamesRegistry.keyOf(address)
        if (vm == null || key == null) { loaded = true; return@LaunchedEffect }
        if (vm.registry.refreshedAt.value == null) vm.registry.refresh()
        // an expired name past grace isn't theirs any more: it's available to anyone (iOS eea52b2)
        // a failed read keeps what's on screen: it isn't "holds no names" (iOS 2da5f4b)
        try {
            names = vm.registry.heldNames(key)
            loadFailed = false
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            loadFailed = names.isEmpty()
        }
        loaded = true
    }
    val pullState = rememberPullToRefreshState(enabled = { vm != null })
    LaunchedEffect(pullState.isRefreshing) {
        if (pullState.isRefreshing) {
            vm?.registry?.refresh()
            pullState.endRefresh()
        }
    }
    Box(Modifier.fillMaxSize().nestedScroll(pullState.nestedScrollConnection)) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).padding(bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            when {
                !loaded -> Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                    com.kachat.app.ui.theme.IosActivityIndicator(color = KaspaTeal)
                }
                loadFailed -> Column(
                    Modifier.fillMaxWidth().padding(vertical = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        tr(R.string.kcn_kp_couldn_t_load_this_address_s_3b10c),
                        color = colors.textSecondary,
                        fontSize = 15.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        stringResource(R.string.retry), color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { retries += 1 }.padding(8.dp),
                    )
                }
                upgrading || names.isEmpty() -> Column(
                    Modifier.fillMaxWidth().padding(vertical = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // the "@" symbol, no longer the wordmark (iOS 522fd9f4)
                    Icon(Icons.Filled.AlternateEmail, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(40.dp))
                    Text(
                        stringResource(R.string.kachat_no_names_on_address),
                        color = colors.textPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        stringResource(R.string.kachat_names_this_address_owns),
                        color = colors.textSecondary,
                        fontSize = 15.sp,
                        textAlign = TextAlign.Center,
                    )
                }
                else -> names.forEach { n ->
                    DomainNameCard(
                        title = n.display,
                        badge = kachatNameBadge(n, vm?.graceMs ?: 0L),
                        modifier = Modifier.clickable { onOpen(n) },
                        // an expired name in grace: the badge in red (iOS b49a021d)
                        badgeIsWarning = n.status(vm?.graceMs ?: 0L) == com.kachat.app.services.kachatnames.Status.GRACE,
                    )
                }
            }
        }
        if (vm != null) PullToRefreshContainer(state = pullState, modifier = Modifier.align(Alignment.TopCenter))
    }
}

/** The tab before .kachat names were live on any network - kept, unreachable, as the switch-back. */
@Composable
private fun KachatAddressComingNote() {
    val colors = LocalAppColors.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
    ) {
        item {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // the "@" symbol, no longer the wordmark (iOS 522fd9f4)
                Icon(Icons.Filled.AlternateEmail, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(40.dp))
                Text(
                    stringResource(R.string.kachat_no_names_on_address),
                    color = colors.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
                Text(
                    stringResource(R.string.kachat_names_on_address_hint),
                    color = colors.textSecondary,
                    fontSize = 15.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
