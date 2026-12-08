package com.kachat.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * KaPost's link to KaChat's dock (iOS 148a5331 `KaPostsDockRouter`, which `MainTabView` keeps in
 * step): KaPost's full-screen screens (threads, profiles, the menu's screens) are Dialog windows,
 * which Android draws over the real dock, so they draw the dock again ([KaPostsDockCopy]).
 *
 * The shell (KaChatApp, the integration's) keeps it in step:
 * - [dockContent]: the real dock, drawn again as the copy (KaChat's dock, its tabs and badges).
 * - [onScreen]: KaPost is showing.
 * - [tabTapped]: a tab tapped on the real dock; KaPost's own tab tapped again sets [scrollFeedToTop].
 * - [select] (called by the copy): every KaPost cover closes ([closeCovers]) and the shell shows
 *   the tab ([tabRequests]).
 */
object KaPostsDock {
    /** The real dock, for the copy over KaPost's full-screen screens. Null draws no copy. */
    val dockContent = MutableStateFlow<(@Composable BoxScope.() -> Unit)?>(null)

    /** KaPost is on screen (iOS `kaPostsOnScreen`). Popular's
     *  background sweep pages only then. */
    val onScreen = MutableStateFlow(false)

    /** Every KaPost full-screen screen closes at once (iOS `.kaPostsCloseCovers`): a tab was
     *  tapped on the dock or on its copy, and the tab is what should show. */
    val closeCovers = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** [closeCovers] for the bell's own route: Profile's bell stays, since it's where this goes (iOS bf7867f7
     *  `closePostsScreens(keepingBell: true)`, audit 2026-12-07 L16). Every other route closes it. */
    val closeCoversKeepingBell = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** A route out of Posts just closed its screens ([routeOut]): a feed composer closed by it drops what waited for it,
     *  never opened over the chat, tab or sheet just routed to (iOS 7d3fc478 `KaPostsDeepLink.routedOut`, audit 2026-12-08
     *  L29). */
    @Volatile var routedOut: Boolean = false
        private set
    private val routeOutCount = java.util.concurrent.atomic.AtomicInteger(0)

    /** [closeCovers] for a route out of Posts: marks [routedOut] for 1.5 s, cleared only by this route's own wait, so a
     *  second route isn't cut short (iOS 7d3fc478 `routeOut()`, audits 2026-12-08 L29, 2026-12-08-2 L27). */
    fun routeOut() {
        routedOut = true
        val mine = routeOutCount.incrementAndGet()
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (routeOutCount.get() == mine) routedOut = false
        }, 1_500L)
        closeCovers.tryEmit(Unit)
    }

    /** [closeCovers] for a route into Posts: what it set waits for the feed, so an earlier route out's mark ends here. */
    fun routeIn() {
        routeOutCount.incrementAndGet()
        routedOut = false
        closeCovers.tryEmit(Unit)
    }

    /** A tab tapped on the copy, by its route, for the shell to show (iOS `.kaPostsSelectDockTab`). */
    val tabRequests = MutableSharedFlow<String>(extraBufferCapacity = 1)

    /** A thread is open over the feed (drawn in the feed's own window, under the real dock): the Posts
     *  tab tapped then only closes it, and the feed stays where it was (iOS 1de489f0). */
    @Volatile var threadOpen: Boolean = false

    /** The Posts tab tapped again on the dock: the feed jumps to its top (iOS
     *  `.kaPostsScrollFeedToTop`); from another tab it's as you left it. */
    val scrollFeedToTop = MutableStateFlow(false)

    /** A tab tapped on the real dock: [kaPostsTab] when it is Posts', already showing. */
    fun tabTapped(kaPostsTab: Boolean) {
        if (kaPostsTab) scrollFeedToTop.value = true
    }

    /** A tab tapped on the copy: the covers close and the shell shows [route]. */
    fun select(route: String) {
        closeCovers.tryEmit(Unit)
        tabRequests.tryEmit(route)
    }
}

/** The dock's height, as the shell's real one. */
private val DockHeight = 60.dp

/** The gap under the dock, above the system navigation bar, as the shell's real one. */
private val DockBottomGap = 12.dp

/** How far content on a screen with the dock copy over it keeps clear of the bottom, on top of
 *  the system bars it already keeps clear of, so its last rows and its reply box sit above the
 *  dock rather than under it. Zero while the keyboard is up: the dock steps aside for it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun kaPostsDockCopyInsetAboveNavBar(): Dp =
    if (WindowInsets.isImeVisible) 0.dp else DockHeight + DockBottomGap

/**
 * The dock, drawn again on top of KaPost's full-screen screens (iOS `KaPostsDockCopy`): the
 * shell's own dock ([KaPostsDock.dockContent]), so its tabs, icons and badges are the real ones.
 * Call it in the Dialog's root Box, outside the screen's slide, so it holds still while screens
 * slide under it. Hidden while the keyboard is up.
 *
 * Under it, the screen fades out ([KaPostsDockFade], iOS d089011f): without it the copy's glass
 * showed posts' text running through the icons. [fadeAlpha] is how far the screen is in place
 * (the cover's slide), so the fade comes in with the screen, follows a swipe back and leaves
 * with it; it's read while drawing.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BoxScope.KaPostsDockCopy(fadeAlpha: () -> Float = { 1f }) {
    if (WindowInsets.isImeVisible) return
    val content by KaPostsDock.dockContent.collectAsState()
    val dock = content ?: return
    KaPostsDockFade(alpha = fadeAlpha, modifier = Modifier.align(Alignment.BottomCenter))
    dock.invoke(this)
}

/** How far above the dock's top the fade under the dock copy starts (iOS `KaPostsDockFade.rise`). */
private val DockFadeRise = 26.dp

/**
 * The fade behind the dock copy over KaPost's full-screen screens (iOS `KaPostsDockFade`): the
 * screen's background rises from the bottom edge to a little above the dock - clear, then 80% by
 * 45% of the way down, 94% at the bottom - so text scrolling under it softens out instead of
 * running through the icons. Never takes a touch.
 */
@Composable
fun KaPostsDockFade(alpha: () -> Float, modifier: Modifier = Modifier) {
    val background = com.kachat.app.ui.theme.LocalAppColors.current.background
    val navBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val brush = remember(background) {
        Brush.verticalGradient(
            0f to background.copy(alpha = 0f),
            0.45f to background.copy(alpha = 0.8f),
            1f to background.copy(alpha = 0.94f),
        )
    }
    Box(
        modifier
            .fillMaxWidth()
            .height(navBar + DockBottomGap + DockHeight + DockFadeRise)
            .graphicsLayer { this.alpha = alpha() }
            .background(brush),
    )
}
