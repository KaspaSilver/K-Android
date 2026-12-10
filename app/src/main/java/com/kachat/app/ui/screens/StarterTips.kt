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

    /** Between the username tip put away and the public chats one (iOS: 0.6 s). */
    const val NEXT_TIP_MS: Long = 600L

    /** A username read: up to 15 tries, 2 s apart (iOS `lacksUsername`, up to 30 s). */
    const val NAME_TRIES = 15
    const val NAME_TRY_GAP_MS = 2_000L

    /** The account's rooms: up to 20 looks, 1 s apart (iOS `lacksPublicChat`). */
    const val ROOM_TRIES = 20
    const val ROOM_TRY_GAP_MS = 1_000L

    fun neverKey(tip: StarterTip, wallet: String) = "kachat_tip_never_${tip.raw}_${wallet.lowercase()}"
    fun shownKey(tip: StarterTip, wallet: String) = "kachat_tip_shown_${tip.raw}_${wallet.lowercase()}"

    /** Not turned off, and not shown in the last 20 hours. */
    fun isDue(neverAgain: Boolean, lastShownMs: Long, nowMs: Long, alwaysShow: Boolean = false): Boolean =
        alwaysShow || (!neverAgain && nowMs - lastShownMs > INTERVAL_MS)

    /** A look may start: nothing holds the tips (the Welcome Guide up or owed), the guide didn't run in this launch, and
     *  no look is already under way. */
    fun mayStart(isHeld: Boolean, heldThisLaunch: Boolean, running: Boolean): Boolean =
        !isHeld && !heldThisLaunch && !running

    /** Null while unknown: [ownsAny] counts only when a complete read was for [wallet] (it may still be the last
     *  account's, kept from before a switch). */
    fun lacksUsername(ownershipKnownFor: String?, wallet: String, ownsAny: Boolean): Boolean? =
        if (ownershipKnownFor != null && ownershipKnownFor.equals(wallet, ignoreCase = true)) !ownsAny else null

    /** No public chat joined, K's own machinery rooms aside. */
    fun lacksPublicChat(joinedRooms: List<String>, isReserved: (String) -> Boolean = FeaturedBroadcastChannels::isReservedRoom): Boolean =
        joinedRooms.none { !isReserved(it) }

    /** Which tip a look shows: the username's first; the public chats' only when the username's isn't due or the account
     *  has one. */
    fun pick(usernameDue: Boolean, lacksUsername: Boolean, roomsDue: Boolean, lacksRoom: Boolean): StarterTip? = when {
        usernameDue && lacksUsername -> StarterTip.USERNAME
        roomsDue && lacksRoom -> StarterTip.PUBLIC_CHATS
        else -> null
    }
}

/** Process-wide state (iOS `StarterTips.heldThisLaunch`). */
object StarterTips {
    /** The Welcome Guide ran in this launch (a new account, or one whose guide was cut short): no tips until K is closed
     *  and opened again. Someone new may have come with a gift to open, and the tips would get in its way. */
    @Volatile
    var heldThisLaunch: Boolean = false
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
    private val prefs get() = context.getSharedPreferences("kachat_starter_tips", Context.MODE_PRIVATE)

    /** The signed-in account, lowercased; none while logged out. */
    fun wallet(): String? =
        if (walletManager.isLoggedOut) null else walletManager.getActiveAccount()?.address?.lowercase()

    fun isDue(tip: StarterTip): Boolean {
        val wallet = wallet() ?: return false
        return StarterTipsRules.isDue(
            neverAgain = prefs.getBoolean(StarterTipsRules.neverKey(tip, wallet), false),
            lastShownMs = prefs.getLong(StarterTipsRules.shownKey(tip, wallet), 0L),
            nowMs = System.currentTimeMillis(),
        )
    }

    fun markShown(tip: StarterTip) {
        val wallet = wallet() ?: return
        prefs.edit().putLong(StarterTipsRules.shownKey(tip, wallet), System.currentTimeMillis()).apply()
    }

    fun neverAgain(tip: StarterTip) {
        val wallet = wallet() ?: return
        prefs.edit().putBoolean(StarterTipsRules.neverKey(tip, wallet), true).apply()
    }

    /** Only once a complete read of the account's names says it holds none (up to 30 s); a failed read asks nothing. */
    suspend fun lacksUsername(wallet: String): Boolean {
        if (!KachatNamesService.isLaunched) return false
        repeat(StarterTipsRules.NAME_TRIES) {
            StarterTipsRules.lacksUsername(names.ownershipKnownFor, wallet, names.ownsAny.value)?.let { return it }
            runCatching { names.load() }
            StarterTipsRules.lacksUsername(names.ownershipKnownFor, wallet, names.ownsAny.value)?.let { return it }
            delay(StarterTipsRules.NAME_TRY_GAP_MS)
            if (wallet() != wallet) return false
        }
        return false
    }

    /** No public chat joined by this account: read from its own rooms, once the room store is on it (up to 20 s).
     *  Unknown asks nothing. */
    suspend fun lacksPublicChat(wallet: String): Boolean {
        repeat(StarterTipsRules.ROOM_TRIES) {
            if (walletManager.activeAddressFlow.value?.equals(wallet, ignoreCase = true) == true) {
                val joined = runCatching { rooms.getJoinedChannels().first() }.getOrNull()
                if (joined != null && wallet() == wallet) {
                    return StarterTipsRules.lacksPublicChat(joined.map { it.channelName })
                }
            }
            delay(StarterTipsRules.ROOM_TRY_GAP_MS)
            if (wallet() != wallet) return false
        }
        return false
    }
}

/**
 * The starter tips in the app's panel when K opens (iOS 63daa3ed `StarterTipsPresenter`): Get a Username, then Find People
 * to Talk To. A look runs when the shell comes up, when [isHeld] lifts, and each time K comes back to the screen; each tip
 * shows at most once a day. [screenIsFree]: nothing over the tabs (no sheet, dialog or other panel), read live.
 */
@Composable
fun StarterTipsHost(
    isHeld: Boolean,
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
    val heldNow by rememberUpdatedState(isHeld)

    fun schedule(held: Boolean) {
        if (!StarterTipsRules.mayStart(held, StarterTips.heldThisLaunch, task[0]?.isActive == true)) return
        task[0] = scope.launch {
            delay(StarterTipsRules.SETTLE_MS)
            // read live, never the value this started from (a guide owed meanwhile holds it)
            if (!isActive || heldNow || StarterTips.heldThisLaunch || WelcomeGuideRun.isOnboardingRunPending) return@launch
            val wallet = vm.wallet() ?: return@launch
            val usernameDue = vm.isDue(StarterTip.USERNAME)
            val lacksName = usernameDue && vm.lacksUsername(wallet)
            if (lacksName) {
                if (!isActive || !isFree() || vm.wallet() != wallet) return@launch
                vm.markShown(StarterTip.USERNAME)
                showUsername = true
                return@launch
            }
            val roomsDue = vm.isDue(StarterTip.PUBLIC_CHATS)
            val lacksRoom = roomsDue && vm.lacksPublicChat(wallet)
            if (StarterTipsRules.pick(usernameDue, lacksName, roomsDue, lacksRoom) != StarterTip.PUBLIC_CHATS) return@launch
            if (!isActive || !isFree() || vm.wallet() != wallet) return@launch
            vm.markShown(StarterTip.PUBLIC_CHATS)
            showPublicChats = true
        }
    }

    /** The username tip put away with Not Now or Don't Show Again: the public chats one comes next. Claim a Username
     *  leaves for Usernames, so nothing follows it. */
    fun askPublicChatsNext() {
        scope.launch {
            delay(StarterTipsRules.NEXT_TIP_MS)
            val wallet = vm.wallet() ?: return@launch
            if (vm.isDue(StarterTip.PUBLIC_CHATS) && vm.lacksPublicChat(wallet) && isFree()) {
                vm.markShown(StarterTip.PUBLIC_CHATS)
                showPublicChats = true
            }
        }
    }

    LaunchedEffect(isHeld) { schedule(isHeld) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) schedule(heldNow)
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
                    onClaimUsername()
                },
                FloatingActionItem(stringResource(R.string.tips63_dont_show_again), Icons.Default.VisibilityOff) {
                    vm.neverAgain(StarterTip.USERNAME)
                    askPublicChatsNext()
                },
                FloatingActionItem(stringResource(R.string.not_now), Icons.Default.Close) {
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
                    onFindPublicChats()
                },
                FloatingActionItem(stringResource(R.string.tips63_dont_show_again), Icons.Default.VisibilityOff) {
                    vm.neverAgain(StarterTip.PUBLIC_CHATS)
                },
                FloatingActionItem(stringResource(R.string.not_now), Icons.Default.Close) {},
            ),
            onDone = { showPublicChats = false },
        )
    }
}
