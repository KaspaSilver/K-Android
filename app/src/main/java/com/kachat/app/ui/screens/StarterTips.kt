package com.kachat.app.ui.screens

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import com.kachat.app.R
import com.kachat.app.models.FeaturedBroadcastChannels
import com.kachat.app.repository.BroadcastRepository
import com.kachat.app.services.WalletManager
import com.kachat.app.services.kachatnames.KachatExpiredNamesModel
import com.kachat.app.services.kachatnames.KachatNamesService
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.components.PanelMenu
import com.kachat.app.ui.components.PanelQuestion
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The two starter tips (iOS 63daa3ed `StarterTips`, owner 2026-12-10). [raw] is in their stored keys, as iOS's. */
enum class StarterTip(val raw: String) {
    USERNAME("username"),
    PUBLIC_CHATS("public_chats"),
}

/**
 * The starter tips' rules, pure for tests (iOS 63daa3ed `StarterTips`, `StarterTipsPresenter`): when K opens, Get a Username
 * (an account with no username, once a complete read of its names says so), then Find People to Talk To (no public chat
 * joined); each with Don't Show Again (per account), at most once a day (20 hours), never over a sheet or another panel,
 * and never in the launch the Welcome Guide ran in.
 */
object StarterTipsRules {
    /** Not shown again within 20 hours (iOS `isDue`). */
    const val INTERVAL_MS: Long = 20L * 60 * 60 * 1000

    /** The tabs settle first: a launch's routes, a notification's screen (iOS: 3 s). */
    const val SETTLE_MS: Long = 3_000L

    /** Looks for the backup question's answer (iOS: 0.7 s). */
    const val BACKUP_ASKED_GAP_MS: Long = 700L

    /** Between the username tip put away and the public chats one (iOS: 0.6 s). */
    const val NEXT_TIP_MS: Long = 600L

    /** A username read: up to 15 tries, 2 s apart (iOS `lacksUsername`, up to 30 s). */
    const val NAME_TRIES = 15
    const val NAME_TRY_GAP_MS = 2_000L

    /** The account's rooms: up to 20 looks, 1 s apart (iOS `lacksPublicChat`). */
    const val ROOM_TRIES = 20
    const val ROOM_TRY_GAP_MS = 1_000L

    /** A tip counts as today's showing only once its panel is up this long: one refused (another panel came first)
     *  must not use up the day (iOS 1c54aa68 `markShownOnceUp`, audit 2026-12-10 L1). */
    const val SHOWN_CHECK_MS: Long = 400L

    const val PREFS = "kachat_starter_tips"

    /** Delete Account: nothing of [wallet]'s tips stays (iOS `WalletManager.deleteWallet`). */
    fun removeAllFor(context: Context, wallet: String) {
        val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        for (tip in StarterTip.entries) {
            editor.remove(neverKey(tip, wallet)).remove(shownKey(tip, wallet)).remove(settledKey(tip, wallet))
        }
        editor.apply()
    }

    fun neverKey(tip: StarterTip, wallet: String) = "kachat_tip_never_${tip.raw}_${wallet.lowercase()}"
    fun shownKey(tip: StarterTip, wallet: String) = "kachat_tip_shown_${tip.raw}_${wallet.lowercase()}"
    /** The account has what the tip is for (a username, a public chat): it never shows again (iOS 1c54aa68, audit
     *  2026-12-10-6 B4). */
    fun settledKey(tip: StarterTip, wallet: String) = "kachat_tip_settled_${tip.raw}_${wallet.lowercase()}"

    /** Not turned off or settled, and not shown in the last 20 hours. */
    fun isDue(neverAgain: Boolean, lastShownMs: Long, nowMs: Long, alwaysShow: Boolean = false, settled: Boolean = false): Boolean =
        alwaysShow || (!neverAgain && !settled && nowMs - lastShownMs > INTERVAL_MS)

    /** K came back to the screen: only a real return from the background asks again, never one from a dialog or the
     *  shade over K (iOS 1c54aa68 `cameBackFromBackground`, audit 2026-12-10-6 B4). */
    fun asksOnResume(wentToBackground: Boolean): Boolean = wentToBackground

    /** A look may start: nothing holds the tips (the Welcome Guide up or owed), the guide didn't run in this launch, and
     *  no look is already under way. */
    fun mayStart(heldThisLaunch: Boolean, running: Boolean): Boolean = !heldThisLaunch && !running

    /** Null while unknown: [ownsAny] counts only when a complete read was for [wallet] (it may still be the last
     *  account's, kept from before a switch). */
    fun lacksUsername(ownershipKnownFor: String?, wallet: String, ownsAny: Boolean): Boolean? =
        if (ownershipKnownFor != null && ownershipKnownFor.equals(wallet, ignoreCase = true)) !ownsAny else null

    /** No public chat joined, K's own machinery rooms aside. */
    fun lacksPublicChat(joinedRooms: List<String>, isReserved: (String) -> Boolean = FeaturedBroadcastChannels::isReservedRoom): Boolean =
        joinedRooms.none { !isReserved(it) }

    /**
     * Nothing over the tabs (iOS 63daa3ed `screenIsFree`): no sheet or cover - iOS asks its window's root for a presented
     * controller. Android draws those several ways, each asked here: a dialog or sheet window takes the window's focus
     * ([windowFocused]); a page iOS presents drawn as a route ([presentedRoute]) or in place over a tab
     * ([presentedCover]: [DockCover.presented], a post open over KaPost, a section shown full screen with Kaspa Hub off
     * the dock); and K's own panels and the accounts menu, which iOS asks for by name (audit 2026-12-10 L1). A page
     * pushed in a tab (a KaPlay game, Kasshi) is no cover, there as on iOS; an open chat is asked by itself ([chatOpen]).
     */
    fun screenIsFree(
        windowFocused: Boolean,
        panelUp: Boolean,
        accountMenuUp: Boolean,
        presentedRoute: Boolean,
        presentedCover: Boolean,
        /** An open chat of any kind on screen, and something being typed (owner, 2026-12-28; iOS 38e3570e): the backup's
         *  and the other wallet's questions wait until it's left, a tip for the next time K opens. */
        chatOpen: Boolean = false,
        typing: Boolean = false,
    ): Boolean = windowFocused && !panelUp && !accountMenuUp && !presentedRoute && !presentedCover && !chatOpen && !typing

    /** `KACHAT_SHOW_TIPS=1` read from a launch's extras: "1", "true", 1 or true. */
    fun showTipsSwitch(value: Any?): Boolean = when (value) {
        is String -> value == "1" || value.equals("true", ignoreCase = true)
        is Int -> value == 1
        is Long -> value == 1L
        is Boolean -> value
        else -> false
    }

    /** Which tip a look shows: the username's first; the public chats' only when the username's isn't due or the account
     *  has one. */
    fun pick(usernameDue: Boolean, lacksUsername: Boolean, roomsDue: Boolean, lacksRoom: Boolean): StarterTip? = when {
        usernameDue && lacksUsername -> StarterTip.USERNAME
        roomsDue && lacksRoom -> StarterTip.PUBLIC_CHATS
        else -> null
    }
}

/** Process-wide state (iOS `StarterTips.heldThisLaunch`, `alwaysShow`). */
object StarterTips {
    /** The Welcome Guide ran in this launch (a new account, or one whose guide was cut short): no tips until K is closed
     *  and opened again. Someone new may have come with a gift to open, and the tips would get in its way. */
    @Volatile
    var heldThisLaunch: Boolean = false

    /**
     * iOS's `KACHAT_SHOW_TIPS=1` (a debug build's launch environment): both tips every launch, owning a username or not,
     * never counted as the day's showing nor settled. Debug builds only, off in release, as iOS's `#if DEBUG`. Android has
     * no launch environment, so the same name is read from the launching intent's extras, once, when the tips first look:
     *   adb shell am start -n com.kachat.app.debug/com.kachat.app.MainActivity --es KACHAT_SHOW_TIPS 1
     * or, for every launch until it's cleared, a system property: adb shell setprop debug.kachat.show_tips 1
     */
    @Volatile
    var alwaysShow: Boolean = false
        private set
    @Volatile
    private var switchRead = false

    /** Reads the switch once per process ([alwaysShow]), from the launching intent's extras and the system property. */
    fun readLaunchSwitch(extras: android.os.Bundle?) {
        if (switchRead) return
        switchRead = true
        if (!com.kachat.app.BuildConfig.DEBUG) return
        @Suppress("DEPRECATION")
        val fromIntent = StarterTipsRules.showTipsSwitch(extras?.get("KACHAT_SHOW_TIPS"))
        val fromProperty = runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                .invoke(null, "debug.kachat.show_tips") == "1"
        }.getOrDefault(false)
        alwaysShow = fromIntent || fromProperty
    }
}

/**
 * Add Public Chat from outside Chats (the public chats tip; iOS 63daa3ed `AddPublicChatRoute`): the shell brings Chats up,
 * and Chats opens Add Public Chat once it's there.
 */
object AddPublicChatRoute {
    val pending = MutableStateFlow(false)
}

/** The stores the tips read: the account, its names and its rooms. */
@HiltViewModel
class StarterTipsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val walletManager: WalletManager,
    private val names: KachatExpiredNamesModel,
    private val rooms: BroadcastRepository,
) : ViewModel() {
    private val prefs get() = context.getSharedPreferences(StarterTipsRules.PREFS, Context.MODE_PRIVATE)

    /** The signed-in account, lowercased; none while logged out. */
    fun wallet(): String? =
        if (walletManager.isLoggedOut) null else walletManager.getActiveAccount()?.address?.lowercase()

    fun isDue(tip: StarterTip): Boolean {
        val wallet = wallet() ?: return false
        if (StarterTips.alwaysShow) return true
        return StarterTipsRules.isDue(
            neverAgain = prefs.getBoolean(StarterTipsRules.neverKey(tip, wallet), false),
            lastShownMs = prefs.getLong(StarterTipsRules.shownKey(tip, wallet), 0L),
            nowMs = System.currentTimeMillis(),
            settled = prefs.getBoolean(StarterTipsRules.settledKey(tip, wallet), false),
        )
    }

    /** The account has what the tip is for: done for it (iOS 1c54aa68 `settle`). */
    fun settle(tip: StarterTip) {
        if (StarterTips.alwaysShow) return
        val wallet = wallet() ?: return
        prefs.edit().putBoolean(StarterTipsRules.settledKey(tip, wallet), true).apply()
    }

    fun markShown(tip: StarterTip) {
        // the debug switch shows them without counting it as today's showing (iOS)
        if (StarterTips.alwaysShow) return
        val wallet = wallet() ?: return
        prefs.edit().putLong(StarterTipsRules.shownKey(tip, wallet), System.currentTimeMillis()).apply()
    }

    fun neverAgain(tip: StarterTip) {
        val wallet = wallet() ?: return
        prefs.edit().putBoolean(StarterTipsRules.neverKey(tip, wallet), true).apply()
    }

    /**
     * True once a complete read of the account's names says it holds none, false when it holds one, null unknown (a
     * failed read asks nothing). One read a launch: a load already running is waited for, up to 30 s, with no read of
     * its own after the first (iOS 1c54aa68, audit 2026-12-10-6 B4: it read again every 2 s, 15 times).
     */
    suspend fun lacksUsername(wallet: String): Boolean? {
        if (StarterTips.alwaysShow) return true
        if (!KachatNamesService.isLaunched) return null
        val key = wallet.lowercase()
        StarterTipsRules.lacksUsername(names.ownershipKnownFor, wallet, names.ownsAny.value)?.let { return it }
        if (key in namesReadFailed) return null
        runCatching { names.load() }
        repeat(StarterTipsRules.NAME_TRIES) {
            StarterTipsRules.lacksUsername(names.ownershipKnownFor, wallet, names.ownsAny.value)?.let { return it }
            delay(StarterTipsRules.NAME_TRY_GAP_MS)
            if (wallet() != wallet) return null
        }
        namesReadFailed += key
        return null
    }

    /** No public chat joined by this account (true; false once it has, null unknown): read from its own rooms, once the
     *  room store is on it (up to 20 s). Unknown asks nothing. */
    suspend fun lacksPublicChat(wallet: String): Boolean? {
        if (StarterTips.alwaysShow) return true
        repeat(StarterTipsRules.ROOM_TRIES) {
            if (walletManager.activeAddressFlow.value?.equals(wallet, ignoreCase = true) == true) {
                val joined = runCatching { rooms.getJoinedChannels().first() }.getOrNull()
                if (joined != null && wallet() == wallet) {
                    return StarterTipsRules.lacksPublicChat(joined.map { it.channelName })
                }
            }
            delay(StarterTipsRules.ROOM_TRY_GAP_MS)
            if (wallet() != wallet) return null
        }
        return null
    }

    private companion object {
        /** Accounts whose names read failed in this launch: not asked again until K is opened again (iOS 1c54aa68). */
        val namesReadFailed: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf())
    }
}

/**
 * The starter tips in the app's panel when K opens (iOS 63daa3ed `StarterTipsPresenter`): Get a Username, then Find People
 * to Talk To. A look runs when the shell comes up, and each time K comes back to the screen; each tip
 * shows at most once a day. [screenIsFree]: nothing over the tabs, read live ([StarterTipsRules.screenIsFree]; K's own
 * panels are asked here).
 */
@Composable
fun StarterTipsHost(
    screenIsFree: () -> Boolean,
    onClaimUsername: () -> Unit,
    onFindPublicChats: () -> Unit,
    vm: StarterTipsViewModel = hiltViewModel(),
) {
    var showUsername by remember { mutableStateOf(false) }
    var showPublicChats by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val task = remember { arrayOfNulls<Job>(1) }
    val isFree by rememberUpdatedState(screenIsFree)
    // iOS's `KACHAT_SHOW_TIPS` (debug builds): read from the launch once ([StarterTips.readLaunchSwitch])
    val launchContext = androidx.compose.ui.platform.LocalContext.current
    remember {
        var c: Context? = launchContext
        while (c is android.content.ContextWrapper && c !is android.app.Activity) c = c.baseContext
        StarterTips.readLaunchSwitch((c as? android.app.Activity)?.intent?.extras)
    }
    val lifecycleNow = LocalLifecycleOwner.current.lifecycle

    // Nothing over the tabs: the caller's check, and none of K's own panels (they aren't windows of their own; iOS
    // 1c54aa68, audit 2026-12-10 L1).
    fun screenFree(): Boolean = isFree() && !com.kachat.app.ui.components.PanelPresence.isAnyUp

    /** A tip counts as today's showing only once its panel is up: a question refused (another panel came first) puts
     *  itself away at once, and must not use up the day (iOS 1c54aa68 `markShownOnceUp`). Answering it marks it too. */
    fun markShownOnceUp(tip: StarterTip, isUp: () -> Boolean) {
        scope.launch {
            delay(StarterTipsRules.SHOWN_CHECK_MS)
            if (isUp()) vm.markShown(tip)
        }
    }

    fun schedule() {
        // none on a wallet-only account: they're about chats and posts (iOS 5.6)
        if (com.kachat.app.services.WalletOnly.isOn) return
        if (!StarterTipsRules.mayStart(StarterTips.heldThisLaunch, task[0]?.isActive == true)) return
        // neither tip can come (shown today, turned off or settled): no task at all (iOS 1c54aa68, B4). With no account
        // loaded yet the task looks again once it is.
        if (vm.wallet() != null && !vm.isDue(StarterTip.USERNAME) && !vm.isDue(StarterTip.PUBLIC_CHATS)) return
        task[0] = scope.launch {
            delay(StarterTipsRules.SETTLE_MS)
            // the backup is asked for first (iOS f4e704f4 `BackupReminderPresenter.isAsking`)
            while (BackupReminder.isAsking) delay(StarterTipsRules.BACKUP_ASKED_GAP_MS)
            // read live, never the value this started from
            if (!isActive || StarterTips.heldThisLaunch) return@launch
            // K in front (iOS `applicationState == .active`)
            if (!lifecycleNow.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
            val wallet = vm.wallet() ?: return@launch
            val usernameDue = vm.isDue(StarterTip.USERNAME)
            val lacks = if (usernameDue) vm.lacksUsername(wallet) else null
            // owns one: this tip is done for the account (B4)
            if (lacks == false) vm.settle(StarterTip.USERNAME)
            val lacksName = lacks == true
            if (lacksName) {
                if (!isActive || !screenFree() || vm.wallet() != wallet) return@launch
                showUsername = true
                markShownOnceUp(StarterTip.USERNAME) { showUsername }
                return@launch
            }
            val roomsDue = vm.isDue(StarterTip.PUBLIC_CHATS)
            val lacksAnyRoom = if (roomsDue) vm.lacksPublicChat(wallet) else null
            // joined one: done for the account (B4)
            if (lacksAnyRoom == false) vm.settle(StarterTip.PUBLIC_CHATS)
            val lacksRoom = lacksAnyRoom == true
            if (StarterTipsRules.pick(usernameDue, lacksName, roomsDue, lacksRoom) != StarterTip.PUBLIC_CHATS) return@launch
            if (!isActive || !screenFree() || vm.wallet() != wallet) return@launch
            showPublicChats = true
            markShownOnceUp(StarterTip.PUBLIC_CHATS) { showPublicChats }
        }
    }

    /** The username tip put away with Not Now or Don't Show Again: the public chats one comes next. Claim a Username
     *  leaves for Usernames, so nothing follows it. */
    fun askPublicChatsNext() {
        scope.launch {
            delay(StarterTipsRules.NEXT_TIP_MS)
            val wallet = vm.wallet() ?: return@launch
            if (vm.isDue(StarterTip.PUBLIC_CHATS) && vm.lacksPublicChat(wallet) == true && screenFree()) {
                showPublicChats = true
                markShownOnceUp(StarterTip.PUBLIC_CHATS) { showPublicChats }
            }
        }
    }

    LaunchedEffect(Unit) { schedule() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // K went to the background since the tips were last looked at: only a real return asks again (iOS 1c54aa68, B4)
    val wentToBackground = remember { booleanArrayOf(false) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) wentToBackground[0] = true
            if (event == Lifecycle.Event.ON_RESUME && StarterTipsRules.asksOnResume(wentToBackground[0])) {
                wentToBackground[0] = false
                schedule()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            task[0]?.cancel()
        }
    }

    if (showUsername) {
        PanelQuestion(
            question = PanelMenu.Question(
                stringResource(R.string.welcome2_get_username),
                stringResource(R.string.tips63_username_note),
            ),
            choices = listOf(
                FloatingActionItem(stringResource(R.string.names54_claim_a_username), Icons.Default.AlternateEmail) {
                    vm.markShown(StarterTip.USERNAME)
                    onClaimUsername()
                },
                FloatingActionItem(stringResource(R.string.tips63_dont_show_again), Icons.Default.VisibilityOff) {
                    vm.neverAgain(StarterTip.USERNAME)
                    askPublicChatsNext()
                },
                FloatingActionItem(stringResource(R.string.not_now), Icons.Default.Close) {
                    vm.markShown(StarterTip.USERNAME)
                    askPublicChatsNext()
                },
            ),
            onDone = { showUsername = false },
        )
    }
    if (showPublicChats) {
        PanelQuestion(
            question = PanelMenu.Question(
                stringResource(R.string.tips63_find_people_title),
                stringResource(R.string.tips63_public_chats_note),
            ),
            choices = listOf(
                FloatingActionItem(stringResource(R.string.tips63_find_public_chats), Icons.Default.Tag) {
                    vm.markShown(StarterTip.PUBLIC_CHATS)
                    onFindPublicChats()
                },
                FloatingActionItem(stringResource(R.string.tips63_dont_show_again), Icons.Default.VisibilityOff) {
                    vm.neverAgain(StarterTip.PUBLIC_CHATS)
                },
                FloatingActionItem(stringResource(R.string.not_now), Icons.Default.Close) { vm.markShown(StarterTip.PUBLIC_CHATS) },
            ),
            onDone = { showPublicChats = false },
        )
    }
}
