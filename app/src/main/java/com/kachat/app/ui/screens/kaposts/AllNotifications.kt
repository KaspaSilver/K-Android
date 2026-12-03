package com.kachat.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.MonetizationOn
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import com.kachat.app.R
import com.kachat.app.services.GlobalNotificationCenterStore
import com.kachat.app.services.KaPostsUnseenStore
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.viewmodels.KaPostsViewModel
import com.kachat.app.viewmodels.WalletViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Opens Profile's bell (iOS 148a5331 `NotificationsRoute`): a KaPost push that names no post, or a
 * wallet notification's tap, sets [pending]; your profile opens the list as it shows (the shell
 * shows the Profile tab first).
 */
object NotificationsRoute {
    val pending = MutableStateFlow(false)
}

/**
 * Every unseen notification behind Profile's bell: KaPost's unseen activity plus the wallet's
 * entries newer than when the list was last opened (iOS 148a5331: "the dock badge on Profile adds
 * both unseen counts up"). The shell reads [count] for the Profile tab's badge.
 */
@Singleton
class AllNotificationsBadge @Inject constructor(
    kaPostsUnseen: KaPostsUnseenStore,
    walletCenter: GlobalNotificationCenterStore,
) {
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

    val count: StateFlow<Int> = combine(
        kaPostsUnseen.unseenCount, walletCenter.entries, walletCenter.lastSeenAt,
        // Posts switched off (Settings > Customization > Kaspa Hub): its activity doesn't count,
        // on the dock or on the bell (iOS 09c9e601, audit 2026-11-28 L13)
        com.kachat.app.ui.KaPostsFeature.enabled,
    ) { kaPosts, entries, seenAt, postsOn ->
        // by when a row arrived on this phone, not when it happened (iOS 46bde0ad, audit 2026-12-01-3 N8)
        (if (postsOn) kaPosts else 0) + GlobalNotificationCenterStore.unreadCount(entries, seenAt)
    }.stateIn(scope, SharingStarted.Eagerly, 0)

    init {
        runCatching { walletCenter.reloadIfNeeded() }
        runCatching { kaPostsUnseen.reloadIfNeeded() }
    }

    /** "99+" past 99, as the dock draws it. */
    fun badgeText(count: Int): String = if (count > 99) "99+" else count.toString()
}

/** Compose bridge to [AllNotificationsBadge] and the wallet's notification store. */
@HiltViewModel
class AllNotificationsViewModel @Inject constructor(
    val badge: AllNotificationsBadge,
    val walletCenter: GlobalNotificationCenterStore,
    private val kaPostsPoller: dagger.Lazy<com.kachat.app.services.KaPostsNotificationPoller>,
) : ViewModel() {
    val count: StateFlow<Int> = badge.count
    init {
        walletCenter.reloadIfNeeded()
    }

    /** Looking at Profile catches the count up, as X does when you look at its bell: with push the
     *  KaPost poll is otherwise only every 5 minutes (iOS 961fc05a `pollForBell`). Built off the
     *  main thread if it isn't yet. */
    fun pollForBell() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) {
            runCatching { kaPostsPoller.get().pollForBell() }
        }
    }
}

/** Profile's bell, top right (iOS 148a5331 `AllNotificationsBell`): the unseen count on it. */
@Composable
fun AllNotificationsBell(onClick: () -> Unit, viewModel: AllNotificationsViewModel = hiltViewModel()) {
    val count by viewModel.count.collectAsState()
    LaunchedEffect(viewModel) { viewModel.pollForBell() }
    val label = stringResource(R.string.notifications)
    Box(modifier = Modifier.semantics { contentDescription = if (count > 0) "$label, $count" else label }) {
        ToolbarGlassGroup {
            ToolbarIconButton(Icons.Outlined.Notifications, null, onClick = onClick, iconSize = 22.dp)
        }
        if (count > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 4.dp, y = (-2).dp)
                    .defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFFE0245E))
                    .padding(horizontal = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(viewModel.badge.badgeText(count), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}

/**
 * Profile's bell (iOS 148a5331 `AllNotificationsView` = `KaPostsNotificationsView(allInOne: true)`):
 * one list, newest first, of KaPost activity, the wallet's (Kaspa and kUSDT received) and every
 * room or group @mention of you (iOS d089011f; a mention row opens the room at the message, or the
 * group), in a
 * sheet with a large "Notifications" title and Done - no tabs, no settings gear, no back arrow
 * (owner's calls). Opening it is seeing it: both unseen counts clear. A KaPost row closes the
 * sheet, then its post opens on the KaPost tab, and a follower's User Info over the bell itself (iOS 948c57ec); a wallet
 * row opens what the Wallet's own list opened.
 */
@Composable
fun AllNotificationsSheet(
    navController: NavController,
    onDismiss: () -> Unit,
    viewModel: KaPostsViewModel = hiltViewModel(),
    walletViewModel: WalletViewModel = hiltViewModel(),
    allViewModel: AllNotificationsViewModel = hiltViewModel(),
) {
    val colors = LocalAppColors.current
    /** The follower whose User Info is up over the bell. */
    var followerInfo by remember { mutableStateOf<String?>(null) }
    val walletEntries by allViewModel.walletCenter.entries.collectAsState()
    LaunchedEffect(Unit) {
        viewModel.markNotificationsSeen()
        viewModel.setNotificationsScreenVisible(true)
        allViewModel.walletCenter.markAllSeen()
    }
    // The indexer's back: the real list, not the saved one (iOS ee5ec98).
    LaunchedEffect(Unit) {
        viewModel.indexerAvailabilityChanged.collect {
            if (!viewModel.indexerIsDown.value) viewModel.reloadNotificationsAfterOutage()
        }
    }
    DisposableEffect(Unit) { onDispose { viewModel.setNotificationsScreenVisible(false) } }
    // Seen while it is open: what lands is read as it arrives.
    val unseen by viewModel.unseenNotifications.collectAsState()
    LaunchedEffect(unseen) { if (unseen > 0) viewModel.markNotificationsSeen() }
    val walletLastSeen by allViewModel.walletCenter.lastSeenAt.collectAsState()
    // by arrival, so a row dated in the past still reads as seen while the list is open (iOS 46bde0ad N8)
    val newestWallet = remember(walletEntries) { walletEntries.maxOfOrNull { it.arrivedAtMs } ?: 0L }
    LaunchedEffect(newestWallet, walletLastSeen) {
        if (newestWallet > walletLastSeen) allViewModel.walletCenter.markAllSeen()
    }

    IosFullSheet(onDismissed = onDismiss, swipeToDismiss = true) { close ->
        androidx.activity.compose.BackHandler { close() }
        /** Closes the sheet, then runs [then] (iOS: the sheet closes first, then the route). */
        fun closeThen(then: () -> Unit) {
            close()
            then()
        }
        Column(Modifier.fillMaxSize().background(colors.background).navigationBarsPadding()) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                // Clear All, top left (iOS a0271930, owner 2026-11-28); rows also swipe left to delete.
                val kaPostItems by viewModel.notifications.collectAsState()
                val mutedSet by viewModel.muted.collectAsState()
                val blockedSet by viewModel.blocked.collectAsState()
                // Posts switched off: its rows aren't listed (iOS 09c9e601)
                val bellPostsOn by com.kachat.app.ui.KaPostsFeature.enabled.collectAsState()
                val hasRows = walletEntries.isNotEmpty() ||
                    (bellPostsOn && kaPostItems.any { !viewModel.isHidden(it.actorAddress, mutedSet, blockedSet) })
                val haptic = com.kachat.app.util.rememberHaptics()
                BellClearAllButton(
                    enabled = hasRows,
                    onConfirm = {
                        // the wallet's rows go with their ids, KaPost's up to the newest one loaded;
                        // with Posts off none of its rows is shown, so none is cleared (audit N3)
                        // Only the wallet rows on screen: the list holds back ones older than the
                        // oldest loaded post while more pages are to come, and those weren't seen
                        // (iOS audit 2026-11-29). Read before the KaPost rows are cleared.
                        val shownPosts = if (bellPostsOn) {
                            kaPostItems.filterNot { viewModel.isHidden(it.actorAddress, mutedSet, blockedSet) }
                        } else emptyList()
                        val postPaging = viewModel.pagingState(KaPostsViewModel.PAGE_NOTIFICATIONS)
                        val shownWallet = GlobalNotificationCenterStore.shownInBell(
                            walletEntries, shownPosts.minOfOrNull { it.timestampMs },
                            postPaging.hasMore && postPaging.error == null,
                        )
                        viewModel.clearAllNotifications(postsOn = bellPostsOn)
                        allViewModel.walletCenter.remove(shownWallet.map { it.id })
                        haptic(com.kachat.app.util.IosHaptic.SUCCESS)
                    },
                    modifier = Modifier.align(Alignment.CenterStart),
                )
                SheetBarButton(stringResource(R.string.done), onClick = close, modifier = Modifier.align(Alignment.CenterEnd))
            }
            Text(
                stringResource(R.string.notifications),
                color = colors.textPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = LargeTitleSize,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 8.dp),
            )
            Box(Modifier.fillMaxWidth().weight(1f)) {
                KaPostsNotificationsList(
                    viewModel = viewModel,
                    onOpenPost = { txId ->
                        closeThen {
                            KaPostsDeepLink.pendingOpenNotifications.value = false
                            KaPostsDeepLink.pendingPostTxId.value = txId
                        }
                    },
                    // A follow has no post: the follower's User Info, up over the bell (iOS
                    // 948c57ec, owner 2026-12-02): nothing closes first. Yours is the Profile tab.
                    onOpenProfile = { address ->
                        if (KaPostsDeepLink.isOwnAddress(address, viewModel.myAddress())) {
                            closeThen { KaPostsDeepLink.openProfile(address, viewModel.myAddress()) }
                        } else {
                            followerInfo = address
                        }
                    },
                    bottomInset = 0.dp,
                    walletEntries = walletEntries,
                    onOpenWalletEntry = { entry ->
                        openGlobalNotificationEntry(entry, walletViewModel, navController) { then -> closeThen(then) }
                    },
                    onDeleteWalletEntry = { entry -> allViewModel.walletCenter.remove(entry.id) },
                )
            }
        }
        // Closing it is back to the list; Open Chat, See All Posts and the Explorer leave for
        // another tab, so the bell goes with it. Nobody is added just by looking.
        followerInfo?.let { address ->
            IosFullSheet(onDismissed = { followerInfo = null }, swipeToDismiss = true, grouped = true) { closeInfo ->
                androidx.activity.compose.BackHandler { closeInfo() }
                androidx.compose.runtime.CompositionLocalProvider(LocalInSheet provides androidx.compose.ui.platform.LocalView.current) {
                    ChatInfoScreen(
                        contactId = address,
                        onBack = closeInfo,
                        onOpenChat = { id -> followerInfo = null; closeThen { navController.navigate("chat/$id") } },
                        closeHost = { followerInfo = null; close() },
                    )
                }
            }
        }
    }
}

/**
 * A wallet notification (Kaspa or kUSDT received) or a room or group @mention of you in Profile's bell, drawn like the KaPost rows
 * (iOS 148a5331 `walletRow`): the Kaspa logo (or the token's mark) on an accent disc, the title,
 * the body, how long ago, and a chevron.
 */
@Composable
internal fun KaPostsWalletNotificationRow(entry: GlobalNotificationCenterStore.Entry, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Box(
            modifier = Modifier.size(38.dp).clip(CircleShape).background(KaspaTeal.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center,
        ) {
            if (entry.source == "wallet") {
                androidx.compose.foundation.Image(
                    painter = androidx.compose.ui.res.painterResource(R.drawable.ic_kaspa_logo),
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                )
            } else {
                // dollarsign.circle for a token, at for a mention or a .kachat name (iOS `entry.source.icon`)
                val icon = when (entry.source) {
                    GlobalNotificationCenterStore.SOURCE_MENTION, GlobalNotificationCenterStore.SOURCE_KACHAT -> Icons.Outlined.AlternateEmail
                    else -> Icons.Outlined.MonetizationOn
                }
                Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(entry.title, color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (entry.body.isNotEmpty()) {
                Text(entry.body, color = colors.textSecondary, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            Text(
                remember(entry.timestampMs) { relativePostTime(entry.timestampMs) },
                color = colors.textSecondary,
                fontSize = 12.sp,
            )
        }
        Icon(
            Icons.Default.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.textSecondary,
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * The bell's Clear All (iOS a0271930): it asks first, in a confirmation that points at the button
 * (iOS `.confirmationDialog` on the button, shown as its popover): the title, what it does, and a
 * red Clear All. A tap outside it, or Back, leaves everything as it is.
 */
@Composable
internal fun BellClearAllButton(enabled: Boolean, onConfirm: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalAppColors.current
    var asking by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val clearAll = stringResource(R.string.notification_center_clear_all)
    Box(modifier) {
        SheetBarButton(clearAll, onClick = { asking = true }, enabled = enabled)
        if (asking) {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.ui.window.Popup(
                alignment = Alignment.TopStart,
                offset = with(density) { androidx.compose.ui.unit.IntOffset(0, 52.dp.roundToPx()) },
                onDismissRequest = { asking = false },
                properties = androidx.compose.ui.window.PopupProperties(focusable = true),
            ) {
                Column(
                    modifier = Modifier
                        .width(270.dp)
                        .shadow(12.dp, RoundedCornerShape(20.dp))
                        .clip(RoundedCornerShape(20.dp))
                        .background(if (colors.isDark) Color(0xFF2C2C2E) else Color(0xFFF9F9F9)),
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            stringResource(R.string.b2d_bell_clear_all_title),
                            color = colors.textSecondary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        Text(
                            stringResource(R.string.b2d_bell_clear_all_message),
                            color = colors.textSecondary,
                            fontSize = 13.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                    androidx.compose.material3.HorizontalDivider(color = colors.divider, thickness = 0.5.dp)
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                asking = false
                                onConfirm()
                            }
                            .padding(vertical = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(clearAll, color = colors.danger, fontSize = 17.sp)
                    }
                }
            }
        }
    }
}

/**
 * A bell row with a red Delete on a left swipe (iOS a0271930 `.swipeActions(edge: .trailing,
 * allowsFullSwipe: true)`), drawn as the Chats rows' ([SwipeActionsRow]): a long swipe deletes.
 */
@Composable
internal fun BellSwipeToDelete(
    key: Any,
    openKey: Any?,
    onOpenKeyChange: (Any?) -> Unit,
    onDelete: () -> Unit,
    content: @Composable () -> Unit,
) {
    SwipeActionsRow(
        key = key,
        openKey = openKey,
        onOpenKeyChange = onOpenKeyChange,
        enabled = true,
        leadingActions = emptyList(),
        trailingActions = listOf(
            SwipeAction(Icons.Outlined.Delete, stringResource(R.string.delete), LocalAppColors.current.danger, onDelete),
        ),
        trailingFullSwipe = true,
        content = content,
    )
}
