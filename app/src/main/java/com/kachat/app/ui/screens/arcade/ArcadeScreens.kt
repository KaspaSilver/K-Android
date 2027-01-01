package com.kachat.app.ui.screens.arcade

import android.content.Context
import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBackIos
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SportsScore
import androidx.compose.material.icons.filled.VerticalAlignBottom
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.navArgument
import com.kachat.app.R
import com.kachat.app.models.ContactEntity
import com.kachat.app.models.displayName
import com.kachat.app.services.WalletManager
import com.kachat.app.services.arcade.ArcadeChallenge
import com.kachat.app.services.arcade.ArcadeLinkRouter
import com.kachat.app.services.arcade.ArcadeMessages
import com.kachat.app.services.arcade.ArcadeService
import com.kachat.app.services.arcade.ArcadeStampJob
import com.kachat.app.services.chess.ChessTournamentService
import com.kachat.app.ui.components.CycleButtons
import com.kachat.app.ui.components.CycleCapsuleButton
import com.kachat.app.ui.components.CycleFade
import com.kachat.app.ui.screens.ContactAvatar
import com.kachat.app.ui.screens.IosToastHost
import com.kachat.app.ui.screens.IosToastStyle
import com.kachat.app.ui.screens.IosToasts
import com.kachat.app.ui.screens.KaPostQuickComposer
import com.kachat.app.ui.screens.KachatFitText
import com.kachat.app.ui.screens.LocalDockInset
import com.kachat.app.ui.screens.ToolbarGlassGroup
import com.kachat.app.ui.screens.ToolbarIconButton
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.ArcadeDirection
import com.kachat.app.util.ArcadeGame
import com.kachat.app.util.ArcadeRandom
import com.kachat.app.util.BlocksEngine
import com.kachat.app.util.ChessLeaderboardPeriod
import com.kachat.app.util.Game2048Engine
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.KaPlayText
import com.kachat.app.util.SnakeEngine
import com.kachat.app.util.rememberHaptics
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

// KaPlay's arcade screens (ARCADE.md; iOS 518fdc8c `Views/Games/ArcadeViews.swift`): a game's home
// (Play, your best, the boards), the game itself (Snake, 2048, Blocks), and the game-over sheet that stamps
// the score on Kaspa and shares it to KaPost.

// MARK: - Route

/** KaPlay > Snake / 2048 / Blocks: a game's home, pushed inside KaPlay with the dock kept (iOS
 *  `navigationDestination` to `ArcadeGameHomeView`). */
object ArcadeRoutes {
    const val HOME = "arcade_home/{game}?challenge={challenge}"

    /** [challenge] rides along as its link and whether its `by` is the post's author. */
    fun home(game: ArcadeGame, challenge: ArcadeChallenge? = null): String {
        val base = "arcade_home/${game.raw}"
        val arg = challenge ?: return base
        return "$base?challenge=" + Uri.encode((if (arg.byIsAuthor) "1|" else "0|") + arg.url)
    }

    /** Every page KaPlay pushes over its tab: Chess's, and the arcade games' homes. */
    val kaPlayPages: Set<String> by lazy { chessRoutes + HOME }

    internal fun challenge(arg: String?): ArcadeChallenge? {
        val raw = arg?.takeIf { it.length > 2 } ?: return null
        val challenge = ArcadeChallenge.parse(raw.substring(2)) ?: return null
        return if (raw.startsWith("1|")) challenge.copy(byIsAuthor = true) else challenge
    }
}

/** Registers the arcade's page in KaPlay's graph ([com.kachat.app.ui.screens.chess.kaPlayGraph]). */
fun NavGraphBuilder.arcadeGraph(navController: NavController, dockInset: Dp) {
    composable(
        ArcadeRoutes.HOME,
        arguments = listOf(
            navArgument("game") { type = NavType.StringType },
            navArgument("challenge") {
                type = NavType.StringType
                nullable = true
                defaultValue = null
            },
        ),
    ) { entry ->
        val game = ArcadeGame.fromRaw(entry.arguments?.getString("game")) ?: ArcadeGame.SNAKE
        val challenge = ArcadeRoutes.challenge(entry.arguments?.getString("challenge"))
        androidx.compose.runtime.CompositionLocalProvider(LocalDockInset provides dockInset) {
            ArcadeGameHomeScreen(game, challenge, onBack = { navController.popBackStack() })
        }
    }
}

/**
 * Takes a challenge past a page open over KaPlay's tab (iOS 518fdc8c `GamesView`
 * `takeArcadeChallenge` / `takeChessChallenge`, audit 2026-11-24 #11), from the app's root, where
 * it is always composed: the tab's own screen ([com.kachat.app.ui.screens.chess.GamesScreen])
 * isn't while a page is over it.
 *
 * - A score challenge closes an arcade game's home or Chess's pages and opens that game's home,
 *   unless an arcade round is up, a bot game is on (its board's token, or its route), or Chess is
 *   open while an online game is on: then it waits in [ArcadeLinkRouter] until that is over.
 * - A bot challenge closes an arcade game's home (not a round on it), so KaPlay's tab opens Chess.
 */
@Composable
fun ArcadeChallengeRouting(navController: NavController) {
    val vm: ArcadeViewModel = hiltViewModel()
    val arcade by ArcadeLinkRouter.challenge.collectAsState()
    val chess by com.kachat.app.services.chess.ChessBotLinkRouter.challenge.collectAsState()
    val roundOpen by ArcadeLinkRouter.arcadeRoundOpen.collectAsState()
    val botGame by ArcadeLinkRouter.botGameToken.collectAsState()
    // only this one value: observing the whole arena would redraw on every move
    val busyOnline by vm.chess.isBusyOnline.collectAsState()
    val top by navController.currentBackStackEntryAsState()
    val route = top?.destination?.route

    LaunchedEffect(chess, route, roundOpen) {
        if (chess != null && !roundOpen && route == ArcadeRoutes.HOME) navController.popBackStack()
    }

    LaunchedEffect(arcade, route, roundOpen, botGame, busyOnline) {
        val challenge = arcade ?: return@LaunchedEffect
        if (roundOpen || botGame != null) return@LaunchedEffect
        when (route) {
            ArcadeRoutes.HOME -> {
                ArcadeLinkRouter.challenge.value = null
                navController.popBackStack()
                navController.navigate(ArcadeRoutes.home(challenge.game, challenge))
            }
            in chessRoutes -> {
                // a bot board holds it until Done or Back; an online game while it's on
                // never waiting on `isBusyOnline` with online chess off (iOS 47463893 `ChessOnline`)
                if (route == com.kachat.app.ui.screens.chess.KaPlayRoutes.BOT_GAME ||
                    (com.kachat.app.util.ChessOnline.isOn && busyOnline)
                ) return@LaunchedEffect
                val tab = com.kachat.app.ui.screens.chess.KaPlayRoutes.gamesTabRoute ?: return@LaunchedEffect
                if (!navController.popBackStack(tab, inclusive = false)) return@LaunchedEffect
                ArcadeLinkRouter.challenge.value = null
                navController.navigate(ArcadeRoutes.home(challenge.game, challenge))
            }
        }
    }
}

/** Chess's pages over KaPlay's tab. */
private val chessRoutes: Set<String> by lazy {
    val kaPlay = com.kachat.app.ui.screens.chess.KaPlayRoutes
    (kaPlay.DOCKED_ROUTES - ArcadeRoutes.HOME) + kaPlay.GAME_ROUTES + kaPlay.FULL_SCREEN_ROUTES
}

// MARK: - View model

@HiltViewModel
class ArcadeViewModel @Inject constructor(
    val service: ArcadeService,
    chatRepository: com.kachat.app.repository.ChatRepository,
    walletManager: WalletManager,
    /** For KaPlay's tab: an online chess game holds an arcade challenge back (audit 2026-11-24 #11). */
    val chess: ChessTournamentService,
) : ViewModel() {
    val contacts: StateFlow<Map<String, ContactEntity>> = chatRepository.getContacts()
        .map { list -> list.associateBy { it.id } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val address: StateFlow<String?> = walletManager.activeAddressFlow
}

// MARK: - Text

/** The arcade's sentences in the picked language. */
object ArcadeText {
    /** A share that didn't go, and where its words are (iOS 02665da9). */
    fun shareFailed(context: Context, message: String): String = message(context, message) + " " + context.getString(R.string.s57_text_in_drafts)

    fun title(context: Context, game: ArcadeGame): String = when (game) {
        ArcadeGame.SNAKE -> context.getString(R.string.arcade_snake)
        // the number itself, in every language
        ArcadeGame.G2048 -> "2048"
        ArcadeGame.BLOCKS -> context.getString(R.string.s561_blocks)
    }

    @Composable
    fun title(game: ArcadeGame): String = title(LocalContext.current, game)

    @Composable
    fun detail(game: ArcadeGame): String = when (game) {
        ArcadeGame.SNAKE -> stringResource(R.string.arcade_snake_detail)
        ArcadeGame.G2048 -> stringResource(R.string.arcade_2048_detail)
        ArcadeGame.BLOCKS -> stringResource(R.string.s561_blocks_about)
    }

    /** On its card (iOS 5.7 `blurb`). */
    @Composable
    fun blurb(game: ArcadeGame): String = stringResource(
        when (game) {
            ArcadeGame.SNAKE -> R.string.s57_snake_blurb
            ArcadeGame.G2048 -> R.string.s57_g2048_blurb
            ArcadeGame.BLOCKS -> R.string.s57_blocks_blurb
        }
    )

    /** A score as iOS's `formatted()`: grouped in the picked language ("1,240"). */
    fun number(value: Int): String = java.text.NumberFormat.getIntegerInstance(KaPlayText.locale).format(value)

    /** A service's English sentence ([ArcadeMessages], or a send error's), shown in the picked
     *  language. */
    fun message(context: Context, key: String): String = when (key) {
        ArcadeMessages.OTHER_ACCOUNT -> context.getString(R.string.arcade_other_account)
        ArcadeMessages.NOT_SENT -> context.getString(R.string.arcade_score_not_sent)
        else -> {
            KaPlayText.init(context)
            KaPlayText.string(key)
        }
    }

    /** "Beat 1,240 in Snake", or "Challenge: play Snake" without a score. */
    fun challengeTitle(context: Context, challenge: ArcadeChallenge): String {
        val game = title(context, challenge.game)
        val score = challenge.score ?: return context.getString(R.string.arcade_challenge_play, game)
        return context.getString(R.string.arcade_beat_in, number(score), game)
    }

    /** The post Share to KaPost writes: the boast and the challenge link (the composer shows the
     *  link as its card). Null when no account is signed in. */
    fun shareText(context: Context, game: ArcadeGame, score: Int, gameId: String, address: String?): String? {
        if (address.isNullOrEmpty()) return null
        val link = ArcadeChallenge.url(game, score, address, gameId)
        val boast = context.getString(R.string.arcade_share_boast, number(score), title(context, game))
        return "$boast\n\n$link"
    }
}

/** The app's naming rule: your name for the address, else its .kachat name, else the short
 *  address (iOS `contactsManager.displayName(for:)`). */
private fun arcadeName(address: String, contacts: Map<String, ContactEntity>): String =
    contacts[address]?.displayName ?: com.kachat.app.models.addressDisplayName(address)

// MARK: - The game's mark

/** iOS `scribble.variable`: Material has no snake. */
private val ArcadeSnakeGlyph: ImageVector by lazy {
    ImageVector.Builder("ArcadeSnake", 24.dp, 24.dp, 24f, 24f).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(2.8f, 13.6f)
            curveTo(6.5f, 8.5f, 12f, 4.2f, 13.9f, 6f)
            curveTo(15.9f, 8f, 6.3f, 14.2f, 8.4f, 16.2f)
            curveTo(10.3f, 18f, 15.3f, 9.4f, 17.2f, 10.9f)
            curveTo(19f, 12.4f, 14.6f, 16.6f, 16.6f, 17.8f)
            curveTo(18f, 18.6f, 20f, 17.4f, 21.4f, 15.8f)
        }
    }.build()
}

/** A game's mark: Snake's and Blocks' symbols, and 2048 as the number itself (owner, 2026-11-24; iOS
 *  `ArcadeGameIcon`). [size] is the symbol's point size; the number is drawn to fit the same space. */
@Composable
fun ArcadeGameIcon(game: ArcadeGame, size: Dp, tint: Color) {
    when (game) {
        ArcadeGame.G2048 -> {
            val fontSize = with(LocalDensity.current) { (size * 0.62f).toSp() }
            Box(Modifier.width(size * 1.7f), contentAlignment = Alignment.Center) {
                KachatFitText(
                    "2048",
                    color = tint,
                    fontSize = fontSize,
                    fontWeight = FontWeight.Black,
                    minScale = 0.5f,
                    textAlign = TextAlign.Center,
                )
            }
        }
        // A Material-sized glyph is inset in its box: 1.2 draws it the size of the iOS symbol.
        ArcadeGame.SNAKE -> Icon(ArcadeSnakeGlyph, contentDescription = null, tint = tint, modifier = Modifier.size(size * 1.2f))
        ArcadeGame.BLOCKS -> Icon(com.kachat.app.ui.theme.IosSymbols.SquareStack3dUpFill, contentDescription = null, tint = tint, modifier = Modifier.size(size * 1.2f))
    }
}

// MARK: - A game's home

/** The bar of a pushed arcade page: back, and the title inline (iOS `.inline` title mode). */
@Composable
private fun ArcadeBar(title: String, onBack: () -> Unit) {
    val colors = LocalAppColors.current
    Box(
        Modifier
            .fillMaxWidth()
            .background(colors.background)
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .heightIn(min = 44.dp),
    ) {
        ToolbarGlassGroup(Modifier.align(Alignment.CenterStart)) {
            ToolbarIconButton(
                Icons.AutoMirrored.Filled.ArrowBackIos,
                stringResource(R.string.back),
                onBack,
                iconSize = 20.dp,
                tint = colors.textPrimary,
            )
        }
        Text(
            title,
            color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 60.dp),
        )
    }
}

/** Pull to refresh over a page, as iOS's `.refreshable` ScrollView. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArcadeRefreshBox(onRefresh: suspend () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val state = rememberPullToRefreshState()
    if (state.isRefreshing) {
        LaunchedEffect(Unit) {
            try {
                onRefresh()
            } finally {
                state.endRefresh()
            }
        }
    }
    Box(modifier.fillMaxSize().clipToBounds().nestedScroll(state.nestedScrollConnection)) {
        content()
        PullToRefreshContainer(state = state, modifier = Modifier.align(Alignment.TopCenter))
    }
}

/** A game's home (iOS `ArcadeGameHomeView`): the challenge to beat, Play, your best, the boards. */
@Composable
fun ArcadeGameHomeScreen(
    game: ArcadeGame,
    /** Someone's score to beat, from a challenge card. */
    challenge: ArcadeChallenge?,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    KaPlayText.init(context)
    val vm: ArcadeViewModel = hiltViewModel()
    val service = vm.service
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val contacts by vm.contacts.collectAsState()
    val me by vm.address.collectAsState()
    val boards by service.boards.boards.collectAsState()
    val unreachable by service.boards.unreachable.collectAsState()
    val boardsLoading by service.boards.loading.collectAsState()
    val revision by service.progress.revision.collectAsState()
    var period by remember { mutableStateOf(ChessLeaderboardPeriod.MONTH) }
    var playing by remember { mutableStateOf(false) }
    val title = ArcadeText.title(game)

    LaunchedEffect(game) { service.boards.refresh(game) }

    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0),
        topBar = { ArcadeBar(title, onBack) },
    ) { padding ->
        ArcadeRefreshBox(onRefresh = { service.boards.refreshNow(game) }, modifier = Modifier.padding(padding)) {
            // A lazy list, so the board's 100 rows and their avatars compose only as they scroll
            // in, not all in the opening frame (audit 2026-11-27 Smoothness S7, iOS L12).
            val boardRows = revision.let { _ -> service.boards.rows(game, period, boards) }.take(100)
            // The board fades in on a period change, as CycleFade did for the whole column.
            val boardAlpha = remember { Animatable(1f) }
            var shownPeriod by remember { mutableStateOf(period) }
            LaunchedEffect(period) {
                if (period == shownPeriod) return@LaunchedEffect
                shownPeriod = period
                boardAlpha.snapTo(0f)
                boardAlpha.animateTo(1f, tween(CycleButtons.FADE_MILLIS, easing = FastOutSlowInEasing))
            }
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + LocalDockInset.current),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val challengeBanner = challenge?.let { challengeText(context, it, game, contacts) }
                if (challengeBanner != null) {
                    item(key = "challenge") {
                        challengeBanner.let { banner ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(colors.warning.copy(alpha = 0.14f))
                                    .padding(14.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(Icons.Filled.Flag, contentDescription = null, tint = colors.warning, modifier = Modifier.size(22.dp))
                                Text(banner, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
                item(key = "hero") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(colors.surface)
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            Modifier.size(84.dp).clip(RoundedCornerShape(22.dp)).background(KaspaTeal),
                            contentAlignment = Alignment.Center,
                        // black on the accent, in Light and Dark (iOS 1c54aa68, audit 2026-12-10-6 UI3)
                        ) { ArcadeGameIcon(game, 40.dp, Color.Black) }
                        Text(ArcadeText.detail(game), color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center)
                        // read so a new stamp shows at once
                        revision.let { _ -> service.progress.best(game) }?.let { best ->
                            Text(
                                stringResource(R.string.arcade_your_best, ArcadeText.number(best.score)),
                                color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .clip(CircleShape)
                                .background(KaspaTeal)
                                .clickable {
                                    haptic(IosHaptic.IMPACT_MEDIUM)
                                    playing = true
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(stringResource(R.string.kpui_play), color = Color.Black, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Text(
                            stringResource(R.string.arcade_fee_note),
                            color = colors.textSecondary, fontSize = 12.sp, textAlign = TextAlign.Center,
                        )
                    }
                }

                // Leaderboard
                item(key = "board-header") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.kaplay_tab_leaderboard),
                            color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        CycleCapsuleButton(
                            options = ChessLeaderboardPeriod.entries,
                            selection = period,
                            onSelect = { period = it },
                            title = { periodTitle(it) },
                            hint = stringResource(R.string.arcade_hint_period),
                        )
                    }
                }
                if (boardRows.isEmpty() && (boardsLoading[game] ?: 0) > 0) {
                    // a read under way: "No scores yet" waits for its answer (iOS 1c54aa68, audit 2026-12-10-3 L13)
                    item(key = "board-loading") {
                        Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
                            com.kachat.app.ui.theme.IosActivityIndicator()
                        }
                    }
                } else if (boardRows.isEmpty()) {
                    item(key = "board-empty") {
                        // one line sits in the middle; a longer one reads from the left, as iOS's
                        Box(
                            Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 20.dp).graphicsLayer { alpha = boardAlpha.value },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                stringResource(
                                    if (service.boards.serverUnreachable(game, unreachable)) R.string.arcade_board_unreachable
                                    else R.string.arcade_board_empty,
                                ),
                                color = colors.textSecondary, fontSize = 15.sp,
                            )
                        }
                    }
                } else {
                    arcadeBoardRows(boardRows, period, contacts, me) { boardAlpha.value }
                }
            }
        }
    }

    if (playing) {
        ArcadePlayDialog(game, service) {
            playing = false
            service.boards.refresh(game, force = true)
        }
    }
}

@Composable
private fun periodTitle(period: ChessLeaderboardPeriod): String = when (period) {
    ChessLeaderboardPeriod.MONTH -> stringResource(R.string.kaplay_leaderboard_this_month)
    ChessLeaderboardPeriod.ALL_TIME -> stringResource(R.string.kaplay_leaderboard_all_time)
}

/** Named only when the link's `by` is the post's author (audit 2026-11-24 #21). */
private fun challengeText(
    context: Context,
    challenge: ArcadeChallenge,
    game: ArcadeGame,
    contacts: Map<String, ContactEntity>,
): String? {
    val score = challenge.score ?: return null
    val title = ArcadeText.title(context, game)
    val who = challenge.confirmedBy?.let { arcadeName(it, contacts) }
    return if (who != null) {
        context.getString(R.string.arcade_challenge_named, who, ArcadeText.number(score), title)
    } else {
        context.getString(R.string.arcade_challenge_someone, ArcadeText.number(score), title)
    }
}

/**
 * The leaderboard's rows, each its own list item of one card (audit 2026-11-27 S7): the first
 * carries the card's top corners, the last its bottom ones. The list's 16 dp item spacing is taken
 * back off every row after the first, and the header's 10 dp to the board kept.
 */
private fun androidx.compose.foundation.lazy.LazyListScope.arcadeBoardRows(
    rows: List<com.kachat.app.services.arcade.ArcadeBoardRow>,
    period: ChessLeaderboardPeriod,
    contacts: Map<String, ContactEntity>,
    me: String?,
    alpha: () -> Float,
) {
    itemsIndexed(rows, key = { index, row -> "board|${period.name}|$index|${row.address}" }) { index, row ->
        val colors = LocalAppColors.current
        val first = index == 0
        val last = index == rows.lastIndex
        val top = if (first) 16.dp else 0.dp
        val bottom = if (last) 16.dp else 0.dp
        val name = arcadeName(row.address, contacts)
        val mine = me != null && row.address.equals(me, ignoreCase = true)
        Column(
            Modifier
                .layout { measurable, constraints ->
                    // Rows of one card touch: the list's spacing comes back off (and the header
                    // sits 10 dp above the board, not 16).
                    val pull = (if (first) 6.dp else 16.dp).roundToPx()
                    val placeable = measurable.measure(constraints)
                    layout(placeable.width, (placeable.height - pull).coerceAtLeast(0)) { placeable.place(0, -pull) }
                }
                .graphicsLayer { this.alpha = alpha() }
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom))
                .background(colors.surface),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 10.dp, horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "${index + 1}",
                    color = if (index < 3) KaspaTeal else colors.textSecondary,
                    fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
                    modifier = Modifier.width(28.dp),
                )
                ContactAvatar(imageUrl = null, fallbackText = name, size = 32.dp, address = row.address)
                Text(
                    name,
                    color = colors.textPrimary, fontSize = 15.sp,
                    fontWeight = if (mine) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    ArcadeText.number(row.score),
                    color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                )
            }
            if (!last) {
                HorizontalDivider(thickness = 0.5.dp, color = colors.divider, modifier = Modifier.padding(start = 98.dp))
            }
        }
    }
}

// MARK: - Playing

/** iOS's `systemBackground` / `secondarySystemBackground` / `tertiarySystemFill`: the game is on
 *  the plain palette, not the grouped one. */
private object ArcadePalette {
    @Composable
    fun background(): Color = if (LocalAppColors.current.isDark) Color.Black else Color.White

    @Composable
    fun secondary(): Color = if (LocalAppColors.current.isDark) Color(0xFF1C1C1E) else Color(0xFFF2F2F7)

    @Composable
    fun tertiaryFill(): Color = if (LocalAppColors.current.isDark) Color(0x3D767680) else Color(0x1F767680)
}

/** The full-screen window every game plays in (iOS `fullScreenCover`). */
private val ArcadeDialogProperties = DialogProperties(
    usePlatformDefaultWidth = false,
    decorFitsSystemWindows = false,
    dismissOnClickOutside = false,
)

/**
 * The game full screen, then its game-over sheet (iOS `ArcadePlayView`). Share to KaPost stays in
 * KaPlay (owner, 2026-11-24): KaPost's composer slides up over the game with the post written.
 * Post sends it; the X closes it. Either way the game and its game-over sheet are right where they
 * were.
 */
@Composable
private fun ArcadePlayDialog(game: ArcadeGame, service: ArcadeService, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val haptic = rememberHaptics()
    var round by remember { mutableIntStateOf(0) }
    var finished by remember { mutableStateOf<ArcadeStampJob?>(null) }
    /** Share to KaPost was tapped: the composer is up, and the game-over sheet comes back when
     *  it closes. */
    var shareJob by remember { mutableStateOf<ArcadeStampJob?>(null) }
    var composing by remember { mutableStateOf<Pair<ArcadeStampJob, String>?>(null) }
    val latestFinished by rememberUpdatedState(finished)
    /** The round's score so far, read as Done is tapped, and Done tapped with one (iOS 38e3570e `ArcadeRoundScoreKey`). */
    val roundScore = remember { arrayOf<() -> Int>({ 0 }) }
    var asksToEnd by remember { mutableStateOf(false) }
    val close = {
        // a round under way is asked about first: it ended with no score (iOS audit 2026-12-28)
        if (finished == null && roundScore[0]() > 0) asksToEnd = true else onDismiss()
    }

    // A round on screen holds challenge links until it closes (audit 2026-11-24 #11).
    // Explorer links wait for it too, instead of closing it (iOS 5d9bb760, audit 2026-12-01 L17).
    // KaPost's composer is drawn inside this same game window, so the round's hold covers it
    // (iOS 46bde0ad `arcade-compose`, audit 2026-12-01-2 L26). Through OnScreenPresence: a round
    // kept but hidden holds no Explorer or challenge link (audit 2026-12-01-3 P2).
    com.kachat.app.ui.screens.OnScreenPresence(
        appear = {
            ArcadeLinkRouter.arcadeRoundOpen.value = true
            com.kachat.app.services.arcade.GameCoverPresence.set("arcade", up = true)
        },
        disappear = {
            ArcadeLinkRouter.arcadeRoundOpen.value = false
            com.kachat.app.services.arcade.GameCoverPresence.set("arcade", up = false)
        },
    )

    fun over(score: Int, seed: Long, moves: String) {
        // it ended by itself behind the question
        asksToEnd = false
        haptic(IosHaptic.ERROR)
        // a game of nothing isn't worth a fee
        finished = if (score <= 0) ArcadeStampJob.notStamped(game) else service.stamp(game, score, seed, moves)
    }

    Dialog(onDismissRequest = close, properties = ArcadeDialogProperties) {
        ArcadeFullScreenWindow()
        Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .background(ArcadePalette.background())
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).heightIn(min = 44.dp)) {
                Box(Modifier.align(Alignment.CenterStart)) {
                    com.kachat.app.ui.screens.SheetBarButton(stringResource(R.string.done), onClick = close)
                }
                Text(
                    ArcadeText.title(game),
                    color = LocalAppColors.current.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            key(round) {
                when (game) {
                    ArcadeGame.SNAKE -> SnakePlay(paused = asksToEnd, score = roundScore, onOver = { score, seed, moves -> over(score, seed, moves) })
                    ArcadeGame.G2048 -> Game2048Play(score = roundScore, onOver = { score, seed, moves -> over(score, seed, moves) })
                    ArcadeGame.BLOCKS -> BlocksPlay(paused = asksToEnd, score = roundScore, onOver = { score, seed, moves -> over(score, seed, moves) })
                }
            }
        }
        IosToastHost()
        }

        if (asksToEnd) {
            com.kachat.app.ui.components.PanelQuestion(
                question = com.kachat.app.ui.components.PanelMenu.Question(
                    stringResource(R.string.s561_end_round_question), stringResource(R.string.s561_end_round_note),
                ),
                choices = listOf(
                    com.kachat.app.ui.components.FloatingActionItem(
                        stringResource(R.string.s561_end_round), Icons.Default.SportsScore, isDestructive = true,
                    ) { onDismiss() },
                    com.kachat.app.ui.components.FloatingActionItem(
                        stringResource(R.string.s561_keep_playing), Icons.Default.PlayArrow, startsGroup = true,
                    ),
                ),
                onDone = { asksToEnd = false },
            )
        }

        finished?.takeIf { composing == null }?.let { job ->
            ArcadeGameOverSheet(
                job = job,
                service = service,
                onPlayAgain = {
                    finished = null
                    round += 1
                },
                onDone = {
                    finished = null
                    onDismiss()
                },
                onShare = {
                    val text = ArcadeText.shareText(context, job.game, job.score, job.id, job.playerAddress)
                    if (text != null) {
                        shareJob = job
                        finished = null
                        composing = job to text
                    }
                },
            )
        }

        composing?.let { (job, text) ->
            // Where the post stands lives on the job and shows on the game-over sheet, which is back
            // over the game by the time it is known: a toast there was hidden under it, and Share
            // stayed on, so a second tap could post it twice (audit 2026-11-24 #8). The toast is
            // only for when the sheet has gone.
            KaPostQuickComposer(
                text = text,
                onPosting = { job.share.value = ArcadeStampJob.ShareState.Posting },
                onResult = { result ->
                    result.fold(
                        onSuccess = {
                            job.share.value = ArcadeStampJob.ShareState.Shared
                            if (latestFinished == null) IosToasts.show(context.getString(R.string.arcade_posted))
                        },
                        onFailure = { error ->
                            if (error is com.kachat.app.services.SendOutcomeUnknownException) {
                                job.share.value = ArcadeStampJob.ShareState.Unconfirmed
                            } else {
                                val message = ChessTournamentService.friendlySendErrorMessage(error)
                                job.share.value = ArcadeStampJob.ShareState.Failed(message)
                                if (latestFinished == null) {
                                    IosToasts.show(ArcadeText.shareFailed(context, message), IosToastStyle.Error)
                                }
                            }
                        },
                    )
                },
                onClose = {
                    composing = null
                    shareJob?.let {
                        shareJob = null
                        finished = it
                    }
                },
            )
        }
    }
}

/** A Compose Dialog's window is only as big as what it measured: asserted full screen, with no
 *  decor fitting so the real insets reach the content (as KaPost's overlays do). */
@Composable
private fun ArcadeFullScreenWindow() {
    // over the bars and into the camera cutout too: without that, a phone with a cutout put the
    // game a status bar lower with its bottom off the screen (2026-11-29)
    com.kachat.app.ui.screens.ForceFullScreenDialogWindow()
}

/** Game over: the score, where its stamp stands, Share to KaPost once it is on Kaspa, Play Again
 *  (iOS `ArcadeGameOverView`, a sheet that can't be swiped away). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArcadeGameOverSheet(
    job: ArcadeStampJob,
    service: ArcadeService,
    onPlayAgain: () -> Unit,
    onDone: () -> Unit,
    onShare: () -> Unit,
) {
    val context = LocalContext.current
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val state by job.state.collectAsState()
    val share by job.share.collectAsState()
    val revision by service.progress.revision.collectAsState()
    val sheetState = androidx.compose.material3.rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden },
    )
    val halfScreen = (LocalConfiguration.current.screenHeightDp / 2).dp

    val shareEnabled = when (share) {
        ArcadeStampJob.ShareState.Posting, ArcadeStampJob.ShareState.Shared, ArcadeStampJob.ShareState.Unconfirmed -> false
        else -> state is ArcadeStampJob.State.Stamped || state is ArcadeStampJob.State.Failed
    }
    val shareTitle = when (share) {
        ArcadeStampJob.ShareState.Posting -> stringResource(R.string.arcade_posting)
        ArcadeStampJob.ShareState.Shared -> stringResource(R.string.arcade_shared)
        ArcadeStampJob.ShareState.Unconfirmed -> stringResource(R.string.swipe_not_confirmed)
        else -> if (state is ArcadeStampJob.State.Failed) stringResource(R.string.arcade_retry_stamp)
        else KaPlayText.string("Share as a Post")
    }

    ModalBottomSheet(
        onDismissRequest = {},
        sheetState = sheetState,
        containerColor = ArcadePalette.background(),
        dragHandle = null,
        windowInsets = WindowInsets(0),
        properties = ModalBottomSheetProperties(
            securePolicy = androidx.compose.ui.window.SecureFlagPolicy.Inherit,
            isFocusable = true,
            shouldDismissOnBackPress = false,
        ),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(min = halfScreen)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(androidx.compose.foundation.layout.WindowInsetsSides.Bottom))
                .padding(bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text(
                stringResource(R.string.arcade_game_over),
                color = colors.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 24.dp),
            )
            Text(ArcadeText.number(job.score), color = KaspaTeal, fontSize = 56.sp, fontWeight = FontWeight.Black)
            revision.let { _ -> service.progress.best(job.game) }?.takeIf { it.gameId != job.id }?.let { best ->
                Text(
                    stringResource(R.string.arcade_your_best, ArcadeText.number(best.score)),
                    color = colors.textSecondary, fontSize = 15.sp,
                )
            }
            // the stamp's line
            ArcadeStatusLine {
                when (val current = state) {
                    ArcadeStampJob.State.Sending -> {
                        CircularProgressIndicator(Modifier.size(16.dp), color = colors.textSecondary, strokeWidth = 2.dp)
                        StatusText(stringResource(R.string.arcade_stamping))
                    }
                    ArcadeStampJob.State.Stamped -> {
                        Icon(Icons.Filled.Verified, contentDescription = null, tint = colors.success, modifier = Modifier.size(16.dp))
                        StatusText(stringResource(R.string.arcade_stamped))
                    }
                    is ArcadeStampJob.State.Failed -> {
                        Icon(Icons.Filled.Warning, contentDescription = null, tint = colors.warning, modifier = Modifier.size(16.dp))
                        StatusText(ArcadeText.message(context, current.message))
                    }
                    is ArcadeStampJob.State.Unconfirmed -> {
                        Icon(Icons.Filled.Schedule, contentDescription = null, tint = colors.warning, modifier = Modifier.size(16.dp))
                        StatusText(ArcadeText.message(context, current.message))
                    }
                    ArcadeStampJob.State.NotSent -> StatusText(stringResource(R.string.arcade_no_score))
                }
            }
            // Why Share to KaPost is off or back on, under the stamp's line (audit 2026-11-24 #8).
            // Posting and shared are the button's own title.
            when (val current = share) {
                ArcadeStampJob.ShareState.Unconfirmed -> ArcadeStatusLine {
                    Icon(Icons.Filled.Schedule, contentDescription = null, tint = colors.warning, modifier = Modifier.size(16.dp))
                    StatusText(ArcadeText.message(context, ArcadeMessages.OUTCOME_UNKNOWN))
                }
                is ArcadeStampJob.ShareState.Failed -> ArcadeStatusLine {
                    Icon(Icons.Filled.Warning, contentDescription = null, tint = colors.warning, modifier = Modifier.size(16.dp))
                    StatusText(ArcadeText.shareFailed(context, current.message))
                }
                else -> Unit
            }
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // With Posts off there's no Share to KaPost; a failed stamp still offers its retry
                // (iOS 46bde0ad, audit 2026-12-01-2 L13).
                val postsOn by com.kachat.app.ui.KaPostsFeature.enabled.collectAsState()
                if (job.score > 0 && (postsOn || state is ArcadeStampJob.State.Failed)) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .clip(CircleShape)
                            .background(KaspaTeal.copy(alpha = if (shareEnabled) 1f else 0.4f))
                            .clickable(enabled = shareEnabled) {
                                if (state is ArcadeStampJob.State.Failed) {
                                    job.retry()
                                } else if (com.kachat.app.ui.KaPostsFeature.isEnabled) {
                                    haptic(IosHaptic.IMPACT_LIGHT)
                                    onShare()
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(shareTitle, color = Color.Black, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .clip(CircleShape)
                        .background(KaspaTeal.copy(alpha = 0.12f))
                        .border(1.5.dp, KaspaTeal, CircleShape)
                        .clickable {
                            haptic(IosHaptic.IMPACT_LIGHT)
                            onPlayAgain()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(stringResource(R.string.arcade_play_again), color = KaspaTeal, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                }
                Text(
                    stringResource(R.string.done),
                    color = KaspaTeal, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onDone)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

/** The game-over sheet's small status lines (the stamp, the post). */
@Composable
private fun ArcadeStatusLine(content: @Composable () -> Unit) {
    Row(
        Modifier.padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) { content() }
}

@Composable
private fun StatusText(text: String) {
    Text(text, color = LocalAppColors.current.textSecondary, fontSize = 13.sp, textAlign = TextAlign.Center)
}

/** Whether K is in front and active: Control Center's Android cousins (the notification shade, a
 *  call, another app) pause Snake and Blocks (audit 2026-11-24 #12, iOS `scenePhase != .active`). */
@Composable
private fun rememberAppActive(): Boolean {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var resumed by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val focused = LocalWindowInfo.current.isWindowFocused
    return resumed && focused
}

/** A swipe of at least 14 (iOS `DragGesture(minimumDistance: 14)`), by where it ended. */
private fun Modifier.arcadeSwipe(minimum: Float, onSwipe: (dx: Float, dy: Float) -> Unit): Modifier =
    pointerInput(Unit) {
        var total = Offset.Zero
        detectDragGestures(
            onDragStart = { total = Offset.Zero },
            onDragEnd = {
                if (hypot(total.x, total.y) >= minimum) onSwipe(total.x, total.y)
            },
        ) { change, amount ->
            change.consume()
            total += amount
        }
    }

private fun swipeDirection(dx: Float, dy: Float): ArcadeDirection =
    if (abs(dx) > abs(dy)) {
        if (dx > 0) ArcadeDirection.RIGHT else ArcadeDirection.LEFT
    } else {
        if (dy > 0) ArcadeDirection.DOWN else ArcadeDirection.UP
    }

// MARK: - Snake

/** Slow to start, faster as it grows: 240 ms a step, 5 ms less per apple, down to 85 (owner,
 *  2026-11-24: 150 ms felt too fast to start on). */
internal fun snakeStepMillis(score: Int): Long = max(85, 240 - score * 5).toLong()

@Composable
private fun SnakePlay(
    /** Done's question is up: nothing falls or moves behind it. */
    paused: Boolean,
    score: Array<() -> Int>,
    onOver: (score: Int, seed: Long, moves: String) -> Unit) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val scope = rememberCoroutineScope()
    val seed = remember { ArcadeRandom.newSeed() }
    val engine = remember { SnakeEngine(seed).also { engine -> score[0] = { engine.score } } }
    /** Bumped on every tick: the engine changes in place. */
    var frame by remember { mutableIntStateOf(0) }
    /** Turns asked for, taken one per tick. */
    val queued = remember { ArrayDeque<ArcadeDirection>() }
    var started by remember { mutableStateOf(false) }
    val loop = remember { arrayOfNulls<Job>(1) }
    val latestOnOver by rememberUpdatedState(onOver)
    val density = LocalDensity.current
    val minimumSwipe = with(density) { 14.dp.toPx() }
    val active = rememberAppActive() && !paused

    fun run() {
        loop[0]?.cancel()
        loop[0] = scope.launch {
            while (isActive && !engine.isOver) {
                delay(snakeStepMillis(engine.score))
                if (!isActive) return@launch
                // the first queued turn that can be taken now
                var turn: ArcadeDirection? = null
                while (queued.isNotEmpty()) {
                    val next = queued.removeFirst()
                    if (engine.canTurn(next)) {
                        turn = next
                        break
                    }
                }
                val ateBefore = engine.score
                engine.tick(turn)
                frame += 1
                if (engine.score > ateBefore) haptic(IosHaptic.IMPACT_LIGHT)
            }
            if (engine.isOver) latestOnOver(engine.score, seed, engine.movesText)
        }
    }

    fun ask(direction: ArcadeDirection) {
        if (engine.isOver) return
        if (queued.size < 3) queued.addLast(direction)
        haptic(IosHaptic.SELECTION)
        if (!started) {
            started = true
            run()
        }
    }

    // The shade, a call or the background pause it: the snake waits for the next swipe or arrow,
    // with the "Swipe ... to start" hint back (audit 2026-11-24 #12).
    LaunchedEffect(active) {
        if (!active && started && !engine.isOver) {
            loop[0]?.cancel()
            loop[0] = null
            queued.clear()
            started = false
        }
    }
    DisposableEffect(Unit) { onDispose { loop[0]?.cancel() } }

    val coin = ImageBitmapCache.coin()
    val kaspa = ImageBitmapCache.kaspa()
    val boardColor = ArcadePalette.secondary()

    Column(
        Modifier.fillMaxSize().padding(top = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        frame.let { _ ->
            Text(
                stringResource(R.string.arcade_score_n, ArcadeText.number(engine.score)),
                color = colors.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
            )
        }
        Box(
            Modifier
                .padding(horizontal = 12.dp)
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(boardColor)
                .border(1.dp, KaspaTeal.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                .arcadeSwipe(minimumSwipe) { dx, dy -> ask(swipeDirection(dx, dy)) },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                frame.let { _ -> }
                val cell = size.width / SnakeEngine.WIDTH
                // Kaspa eats Bitcoin (owner, 2026-11-24): the apple is the Bitcoin logo and the
                // snake's head the Kaspa logo.
                engine.food?.let { food ->
                    val inset = cell * 0.08f
                    val left = food.x * cell + inset
                    val top = food.y * cell + inset
                    val side = cell - inset * 2
                    // the coin image has white corners, not see-through ones: drawn inside its circle
                    val ring = side * 0.03f
                    val circle = Path().apply {
                        addOval(androidx.compose.ui.geometry.Rect(left + ring, top + ring, left + side - ring, top + side - ring))
                    }
                    clipPath(circle) {
                        drawImage(
                            coin,
                            dstOffset = androidx.compose.ui.unit.IntOffset(left.toInt(), top.toInt()),
                            dstSize = IntSize(side.toInt(), side.toInt()),
                        )
                    }
                }
                // tail first, so the head draws over the body
                val pad = 1.dp.toPx()
                for (index in engine.body.indices.reversed()) {
                    val part = engine.body[index]
                    val left = part.x * cell + pad
                    val top = part.y * cell + pad
                    val side = cell - pad * 2
                    if (index == 0) {
                        drawImage(
                            kaspa,
                            dstOffset = androidx.compose.ui.unit.IntOffset((left - 0.5f).toInt(), (top - 0.5f).toInt()),
                            dstSize = IntSize((side + 1).toInt(), (side + 1).toInt()),
                        )
                    } else {
                        drawRoundRect(
                            KaspaTeal.copy(alpha = 0.75f),
                            topLeft = Offset(left, top),
                            size = Size(side, side),
                            cornerRadius = CornerRadius(cell * 0.25f, cell * 0.25f),
                        )
                    }
                }
            }
        }
        if (!started) {
            Text(stringResource(R.string.arcade_snake_start_hint), color = colors.textSecondary, fontSize = 13.sp, textAlign = TextAlign.Center)
        }
        // left is left in every language (iOS 5.7, audit 2026-12-31-2 M4)
        com.kachat.app.ui.theme.LeftToRight { Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SnakeArrow(ArcadeDirection.UP) { ask(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                SnakeArrow(ArcadeDirection.LEFT) { ask(it) }
                SnakeArrow(ArcadeDirection.RIGHT) { ask(it) }
            }
            SnakeArrow(ArcadeDirection.DOWN) { ask(it) }
        } }
        Spacer(Modifier.weight(1f))
    }
}

/** The images Snake draws, decoded once. */
private object ImageBitmapCache {
    @Composable
    fun coin() = androidx.compose.ui.graphics.ImageBitmap.imageResource(R.drawable.ic_coin_btc)

    @Composable
    fun kaspa() = androidx.compose.ui.graphics.ImageBitmap.imageResource(R.drawable.ic_kaspa_logo)
}

@Composable
private fun SnakeArrow(direction: ArcadeDirection, onTap: (ArcadeDirection) -> Unit) {
    val icon = when (direction) {
        ArcadeDirection.UP -> Icons.Filled.KeyboardArrowUp
        ArcadeDirection.DOWN -> Icons.Filled.KeyboardArrowDown
        ArcadeDirection.LEFT -> Icons.Filled.KeyboardArrowLeft
        ArcadeDirection.RIGHT -> Icons.Filled.KeyboardArrowRight
    }
    // icon-only: TalkBack reads the direction (iOS 953af3a1, audit 2026-12-21 R)
    val label = stringResource(
        when (direction) {
            ArcadeDirection.UP -> R.string.arcade_arrow_up
            ArcadeDirection.DOWN -> R.string.arcade_arrow_down
            ArcadeDirection.LEFT -> R.string.arcade_arrow_left
            ArcadeDirection.RIGHT -> R.string.arcade_arrow_right
        }
    )
    Box(
        Modifier
            .size(width = 64.dp, height = 52.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(KaspaTeal.copy(alpha = 0.12f))
            .clickable { onTap(direction) },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = KaspaTeal, modifier = Modifier.size(32.dp))
    }
}

// MARK: - 2048

/** A tile as drawn, with its own identity, so a move slides every tile to where it lands and two
 *  equal tiles run into each other before they become one (owner, 2026-11-24: no fading). */
private data class VisualTile(
    val id: Long,
    val value: Int,
    val cell: Int,
    /** Bumped when it doubles: the tile pops. */
    val pops: Int = 0,
    /** Merged into another tile: it slides there, then goes. */
    val consumed: Boolean = false,
    val isNew: Boolean = false,
)

private const val SLIDE_MILLIS = 110

private val tileIds = java.util.concurrent.atomic.AtomicLong()

private fun tilesFrom(engine: Game2048Engine): List<VisualTile> =
    engine.tiles.mapIndexedNotNull { index, value ->
        if (value == 0) null else VisualTile(tileIds.incrementAndGet(), value, index)
    }

@Composable
private fun Game2048Play(score: Array<() -> Int>, onOver: (score: Int, seed: Long, moves: String) -> Unit) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val scope = rememberCoroutineScope()
    val seed = remember { ArcadeRandom.newSeed() }
    val engine = remember { Game2048Engine(seed).also { engine -> score[0] = { engine.score } } }
    var frame by remember { mutableIntStateOf(0) }
    var reported by remember { mutableStateOf(false) }
    /** Kept equal to `engine.tiles` between moves. */
    var shown by remember { mutableStateOf(tilesFrom(engine)) }
    /** The second half of a move (merges and the new tile), run early if the next swipe comes
     *  before it has. */
    val settle = remember { arrayOfNulls<() -> Unit>(1) }
    var settleToken by remember { mutableIntStateOf(0) }
    val latestOnOver by rememberUpdatedState(onOver)
    val minimumSwipe = with(LocalDensity.current) { 14.dp.toPx() }

    fun settleNow() {
        val pending = settle[0] ?: return
        settle[0] = null
        pending()
    }

    fun swipe(dx: Float, dy: Float) {
        if (engine.isOver) return
        // the last move's merges land now, so this one starts from the board as it is
        settleNow()
        val direction = swipeDirection(dx, dy)
        if (!engine.move(direction)) return
        frame += 1
        haptic(IosHaptic.SELECTION)

        // Where each tile goes, line by line, the way the engine slides them: equal neighbours
        // meet in one cell, nearest the wall first.
        val moved = shown.toMutableList()
        val merges = mutableListOf<Pair<Long, Long>>()
        for (line in 0 until Game2048Engine.SIZE) {
            val cells = Game2048Engine.lineIndices(line, direction)
            val inLine = cells.mapNotNull { cell -> moved.indexOfFirst { it.cell == cell && !it.consumed }.takeIf { it >= 0 } }
            var target = 0
            var i = 0
            while (i < inLine.size) {
                val a = inLine[i]
                if (i + 1 < inLine.size && moved[a].value == moved[inLine[i + 1]].value) {
                    val b = inLine[i + 1]
                    moved[a] = moved[a].copy(cell = cells[target])
                    moved[b] = moved[b].copy(cell = cells[target], consumed = true)
                    merges.add(moved[a].id to moved[b].id)
                    i += 2
                } else {
                    moved[a] = moved[a].copy(cell = cells[target])
                    i += 1
                }
                target += 1
            }
        }
        shown = moved.map { it.copy(isNew = false) }

        // Then they clash: the pair becomes one tile of double the value, and the new tile appears.
        val after = engine.copy()
        settleToken += 1
        val token = settleToken
        settle[0] = {
            var tiles = shown.filter { !it.consumed }.toMutableList()
            for ((keep, _) in merges) {
                val index = tiles.indexOfFirst { it.id == keep }
                if (index >= 0) tiles[index] = tiles[index].copy(value = tiles[index].value * 2, pops = tiles[index].pops + 1)
            }
            val spawn = after.lastSpawn
            if (spawn != null && after.tiles[spawn] != 0) {
                tiles.add(VisualTile(tileIds.incrementAndGet(), after.tiles[spawn], spawn, isNew = true))
            }
            // the board as drawn must be the engine's; if it isn't, the engine wins
            val check = IntArray(16)
            for (tile in tiles) check[tile.cell] = tile.value
            if (check.toList() != after.tiles) tiles = tilesFrom(after).toMutableList()
            shown = tiles
        }
        scope.launch {
            delay(SLIDE_MILLIS.toLong())
            if (settleToken == token) settleNow()
        }

        if (engine.isOver && !reported) {
            reported = true
            scope.launch {
                delay(600)
                latestOnOver(engine.score, seed, engine.moves)
            }
        }
    }

    Column(
        Modifier.fillMaxSize().padding(top = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        frame.let { _ ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ScoreBox(stringResource(R.string.arcade_score), engine.score, Modifier.weight(1f))
                ScoreBox(stringResource(R.string.arcade_best_tile), engine.bestTile, Modifier.weight(1f))
            }
        }
        // left is left in every language (iOS 5.7, audit 2026-12-31-2 M4)
        com.kachat.app.ui.theme.LeftToRight { BoxWithConstraints(
            Modifier
                .padding(horizontal = 16.dp)
                .fillMaxWidth()
                .aspectRatio(1f)
                .arcadeSwipe(minimumSwipe) { dx, dy -> swipe(dx, dy) },
        ) {
            val side = maxWidth
            val gap = 8.dp
            val cell = (side - gap * 5) / 4
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)).background(ArcadePalette.secondary()))
            val fill = ArcadePalette.tertiaryFill()
            for (index in 0 until 16) {
                Box(
                    Modifier
                        .offset(x = gap + (cell + gap) * (index % 4), y = gap + (cell + gap) * (index / 4))
                        .size(cell)
                        .clip(RoundedCornerShape(10.dp))
                        .background(fill),
                )
            }
            // consumed tiles under the ones they merge into
            for (tile in shown.sortedBy { if (it.consumed) 0 else 1 }) {
                key(tile.id) {
                    val x by animateDpAsState(
                        gap + (cell + gap) * (tile.cell % 4),
                        tween(SLIDE_MILLIS, easing = FastOutSlowInEasing),
                        label = "tileX",
                    )
                    val y by animateDpAsState(
                        gap + (cell + gap) * (tile.cell / 4),
                        tween(SLIDE_MILLIS, easing = FastOutSlowInEasing),
                        label = "tileY",
                    )
                    Game2048Tile(tile.value, tile.pops, tile.isNew, Modifier.offset(x = x, y = y).size(cell))
                }
            }
        } }
        Text(stringResource(R.string.arcade_2048_hint), color = colors.textSecondary, fontSize = 13.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun ScoreBox(title: String, value: Int, modifier: Modifier) {
    val colors = LocalAppColors.current
    Column(
        modifier
            .padding(horizontal = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(ArcadePalette.secondary())
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(title, color = colors.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(
            ArcadeText.number(value),
            color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
        )
    }
}

/** SwiftUI's `spring(response:dampingFraction:)` as a Compose spring. */
private fun <T> swiftSpring(response: Float, damping: Float) =
    spring<T>(dampingRatio = damping, stiffness = (2 * Math.PI / response).let { (it * it).toFloat() })

/** One 2048 tile: its colour by value, a pop when it doubles, a grow-in when it's new. */
@Composable
private fun Game2048Tile(value: Int, pops: Int, isNew: Boolean, modifier: Modifier) {
    val colors = LocalAppColors.current
    val level = if (value > 0) log2(value.toDouble()).toInt() else 0
    val scale = remember { Animatable(if (isNew) 0.2f else 1f) }
    LaunchedEffect(Unit) {
        if (isNew) scale.animateTo(1f, swiftSpring(0.22f, 0.7f))
    }
    LaunchedEffect(pops) {
        if (pops == 0) return@LaunchedEffect
        // the clash: a quick swell as the two become one
        scale.snapTo(1.18f)
        scale.animateTo(1f, swiftSpring(0.2f, 0.55f))
    }
    Box(
        modifier
            .scale(scale.value)
            .clip(RoundedCornerShape(10.dp))
            .background(KaspaTeal.copy(alpha = min(1.0, 0.25 + level * 0.07).toFloat()))
            .padding(4.dp),
        contentAlignment = Alignment.Center,
    ) {
        KachatFitText(
            "$value",
            color = if (level >= 7) Color.Black else colors.textPrimary,
            fontSize = if (value >= 1000) 22.sp else 28.sp,
            fontWeight = FontWeight.Black,
            minScale = 0.5f,
            textAlign = TextAlign.Center,
        )
    }
}

// MARK: - Blocks

/** 800 ms a row to start with, faster with every level, never under 90 (iOS 5f571d4d
 *  `BlocksPlayView.stepMillis`). */
internal fun blocksStepMillis(level: Int): Long = max(90.0, 800 * 0.86.pow(level - 1)).toLong()

/** A piece that has landed can still be moved for this long, however fast it's going. */
private const val BLOCKS_REST_MILLIS = 450L

/** Columns a drag of [dx] has gone, a column for every [cell]'s width across: halves away from
 *  zero, as Swift rounds. */
internal fun blocksDragColumns(dx: Float, cell: Float): Int {
    val columns = dx / max(cell, 1f)
    return (columns + if (columns < 0) -0.5f else 0.5f).toInt()
}

/** K's own look: the accent, a little lighter or darker by shape. */
private val blocksStrengths = floatArrayOf(0.85f, 0.45f, 0.7f, 0.55f, 0.38f, 0.62f, 0.78f)

private fun DrawScope.blocksSquare(square: BlocksEngine.Cell, cell: Float, color: Color, left: Float = 0f, top: Float = 0f) {
    val pad = 1.dp.toPx()
    drawRoundRect(
        color,
        topLeft = Offset(left + square.x * cell + pad, top + square.y * cell + pad),
        size = Size(cell - pad * 2, cell - pad * 2),
        cornerRadius = CornerRadius(cell * 0.28f, cell * 0.28f),
    )
}

/** Blocks (iOS 5f571d4d `BlocksPlayView`): the board, what comes next, and the buttons. */
@Composable
private fun BlocksPlay(
    /** Done's question is up: nothing falls behind it. */
    paused: Boolean,
    score: Array<() -> Int>,
    onOver: (score: Int, seed: Long, moves: String) -> Unit) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val scope = rememberCoroutineScope()
    val seed = remember { ArcadeRandom.newSeed() }
    val engine = remember { BlocksEngine(seed).also { engine -> score[0] = { engine.score } } }
    /** Bumped on every change: the engine changes in place. */
    var frame by remember { mutableIntStateOf(0) }
    var running by remember { mutableStateOf(false) }
    val loop = remember { arrayOfNulls<Job>(1) }
    /** Columns this drag has already moved the piece. */
    var dragged by remember { mutableIntStateOf(0) }
    val latestOnOver by rememberUpdatedState(onOver)
    val active = rememberAppActive() && !paused

    fun pause() {
        loop[0]?.cancel()
        loop[0] = null
        running = false
        // a drag cut short never ends (iOS 03fbc59c, audit 2026-12-26)
        dragged = 0
    }

    fun landed(rowsBefore: Int) {
        haptic(if (engine.rows > rowsBefore) IosHaptic.IMPACT_MEDIUM else IosHaptic.IMPACT_LIGHT)
        if (!engine.isOver) return
        pause()
        latestOnOver(engine.score, seed, engine.moves)
    }

    fun run() {
        if (engine.isOver) return
        loop[0]?.cancel()
        running = true
        loop[0] = scope.launch {
            while (isActive && !engine.isOver) {
                val step = blocksStepMillis(engine.level)
                delay(step)
                if (engine.isResting && step < BLOCKS_REST_MILLIS) delay(BLOCKS_REST_MILLIS - step)
                val rows = engine.rows
                val fixed = engine.fall()
                frame += 1
                if (fixed) landed(rows)
            }
        }
    }

    fun act(move: (BlocksEngine) -> Boolean) {
        if (!running || engine.isOver) return
        if (move(engine)) {
            frame += 1
            haptic(IosHaptic.SELECTION)
        }
    }

    fun drop() {
        if (!running || engine.isOver) return
        val rows = engine.rows
        engine.drop()
        frame += 1
        landed(rows)
        // the next piece gets its whole first step
        if (running) run()
    }

    // The shade, a call or the background pause it, with the start card back.
    LaunchedEffect(active) { if (!active) pause() }
    DisposableEffect(Unit) { onDispose { loop[0]?.cancel() } }

    // left is left in every language
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(
            Modifier.fillMaxSize().padding(start = 12.dp, top = 8.dp, end = 12.dp, bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            frame.let { _ ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BlocksBox(stringResource(R.string.arcade_score), engine.score, Modifier.weight(1f))
                    BlocksBox(stringResource(R.string.s561_rows), engine.rows, Modifier.weight(1f))
                    BlocksBox(stringResource(R.string.s561_level), engine.level, Modifier.weight(1f))
                    BlocksNext(engine.nextKind, Modifier.weight(1f))
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                val side = minOf(maxWidth / BlocksEngine.WIDTH, maxHeight / BlocksEngine.HEIGHT)
                val sidePx = with(LocalDensity.current) { side.toPx() }
                val shape = RoundedCornerShape(12.dp)
                Box(
                    Modifier
                        .size(width = side * BlocksEngine.WIDTH, height = side * BlocksEngine.HEIGHT)
                        // a drag from the board's edge moves the piece: it isn't Back, which would
                        // close the game (iPhone's full-screen game has no such swipe)
                        .systemGestureExclusion()
                        .background(ArcadePalette.secondary(), shape)
                        .border(1.dp, KaspaTeal.copy(alpha = 0.4f), shape)
                        .blocksTouches(
                            key = sidePx,
                            onTap = { act { it.turn() } },
                            onDrag = { dx, dy ->
                                // a column for every cell's width across, unless it's going down
                                if (dragged != 0 || abs(dx) > abs(dy)) {
                                    val columns = blocksDragColumns(dx, sidePx)
                                    while (dragged != columns) {
                                        val step = if (columns > dragged) 1 else -1
                                        dragged += step
                                        act { it.shift(step) }
                                    }
                                }
                            },
                            onEnd = { dx, dy, minimumDrop ->
                                val moved = dragged != 0
                                dragged = 0
                                if (!moved && dy > minimumDrop && dy > abs(dx) * 1.5f) drop()
                            },
                            onCancel = { dragged = 0 },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        frame.let { _ -> }
                        val cell = size.width / BlocksEngine.WIDTH
                        engine.cells.forEachIndexed { index, value ->
                            if (value > 0) {
                                blocksSquare(
                                    BlocksEngine.Cell(index % BlocksEngine.WIDTH, index / BlocksEngine.WIDTH),
                                    cell,
                                    KaspaTeal.copy(alpha = blocksStrengths[value - 1]),
                                )
                            }
                        }
                        if (engine.isOver) return@Canvas
                        // where it would land
                        val pad = 2.dp.toPx()
                        for (square in engine.landing.cells) {
                            drawRoundRect(
                                KaspaTeal.copy(alpha = 0.45f),
                                topLeft = Offset(square.x * cell + pad, square.y * cell + pad),
                                size = Size(cell - pad * 2, cell - pad * 2),
                                cornerRadius = CornerRadius(cell * 0.28f, cell * 0.28f),
                                style = Stroke(1.dp.toPx()),
                            )
                        }
                        for (square in engine.piece.cells) blocksSquare(square, cell, KaspaTeal)
                    }
                    // Before the first piece falls, and after a pause.
                    if (!running && !engine.isOver) {
                        Column(
                            Modifier
                                .padding(14.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(ArcadePalette.background().copy(alpha = 0.94f))
                                .padding(18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Text(
                                stringResource(R.string.s561_blocks_how),
                                color = colors.textPrimary, fontSize = 13.sp, textAlign = TextAlign.Center,
                            )
                            Box(
                                Modifier
                                    .height(48.dp)
                                    .clip(CircleShape)
                                    .background(KaspaTeal)
                                    .clickable(role = Role.Button) { run() }
                                    .padding(horizontal = 36.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(stringResource(R.string.kpui_play), color = Color.Black, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
            Row(
                Modifier.alpha(if (running) 1f else 0.4f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val button = Modifier.weight(1f)
                BlocksPadButton(Icons.Filled.KeyboardArrowLeft, stringResource(R.string.arcade_arrow_left), running, button, repeats = true) {
                    act { it.shift(-1) }
                }
                BlocksPadButton(Icons.Filled.KeyboardArrowRight, stringResource(R.string.arcade_arrow_right), running, button, repeats = true) {
                    act { it.shift(1) }
                }
                BlocksPadButton(Icons.Filled.Refresh, stringResource(R.string.s561_turn_piece), running, button) {
                    act { it.turn() }
                }
                // never fixes it: that's the drop's, and time's
                BlocksPadButton(Icons.Filled.KeyboardArrowDown, stringResource(R.string.arcade_arrow_down), running, button, repeats = true) {
                    act {
                        if (it.isResting) {
                            false
                        } else {
                            it.fall()
                            true
                        }
                    }
                }
                BlocksPadButton(Icons.Filled.VerticalAlignBottom, stringResource(R.string.s561_drop_piece), running, button) { drop() }
            }
        }
    }
}

/**
 * The board's touches: a tap, or a drag once it has gone 10 (iOS `onTapGesture` with
 * `DragGesture(minimumDistance: 10)`), told as it moves by how far it is from where it began. One
 * the system took away is neither, and ends in [onCancel].
 */
private fun Modifier.blocksTouches(
    key: Any,
    onTap: () -> Unit,
    onDrag: (dx: Float, dy: Float) -> Unit,
    onEnd: (dx: Float, dy: Float, minimumDrop: Float) -> Unit,
    onCancel: () -> Unit,
): Modifier = pointerInput(key) {
    val minimum = 10.dp.toPx()
    val minimumDrop = 40.dp.toPx()
    awaitEachGesture {
        // Play's own tap is consumed, so it never turns the piece too
        val down = awaitFirstDown()
        var dragging = false
        var finished = false
        try {
            while (!finished) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (change.isConsumed) break
                val total = change.position - down.position
                if (!dragging && hypot(total.x, total.y) >= minimum) dragging = true
                if (dragging) onDrag(total.x, total.y)
                if (!change.pressed) {
                    finished = true
                    if (dragging) onEnd(total.x, total.y, minimumDrop) else onTap()
                }
                change.consume()
            }
        } finally {
            if (!finished) onCancel()
        }
    }
}

@Composable
private fun BlocksBox(title: String, value: Int, modifier: Modifier) {
    val colors = LocalAppColors.current
    Column(
        modifier
            .height(52.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(ArcadePalette.secondary())
            .padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        KachatFitText(title, color = colors.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, minScale = 0.6f)
        KachatFitText(
            ArcadeText.number(value),
            color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace, minScale = 0.6f,
        )
    }
}

/** The piece that comes after this one. */
@Composable
private fun BlocksNext(kind: Int, modifier: Modifier) {
    val label = stringResource(R.string.s561_next_piece)
    Canvas(
        modifier
            .height(52.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(ArcadePalette.secondary())
            .semantics { contentDescription = label },
    ) {
        val cells = BlocksEngine.SHAPES[kind][0]
        val cell = 12.dp.toPx()
        val minX = cells.minOf { it.x }
        val minY = cells.minOf { it.y }
        val left = (size.width - (cells.maxOf { it.x } - minX + 1) * cell) / 2 - minX * cell
        val top = (size.height - (cells.maxOf { it.y } - minY + 1) * cell) / 2 - minY * cell
        for (square in cells) blocksSquare(square, cell, KaspaTeal.copy(alpha = blocksStrengths[kind]), left, top)
    }
}

/** One of Blocks' buttons: acts as it's pressed, and again while it's held when [repeats]. */
@Composable
private fun BlocksPadButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    modifier: Modifier,
    repeats: Boolean = false,
    onPress: () -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    val latestOnPress by rememberUpdatedState(onPress)
    Box(
        modifier
            .height(56.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(KaspaTeal.copy(alpha = if (pressed) 0.28f else 0.12f))
            .semantics {
                contentDescription = label
                role = Role.Button
                if (!enabled) disabled()
                onClick {
                    latestOnPress()
                    true
                }
            }
            // Off (a pause, the end) lets go of it: the touch is started over.
            .pointerInput(enabled, repeats) {
                if (!enabled) return@pointerInput
                coroutineScope {
                    val holder = this
                    awaitEachGesture {
                        awaitFirstDown().consume()
                        pressed = true
                        latestOnPress()
                        val holding = if (!repeats) null else holder.launch {
                            delay(220)
                            while (isActive) {
                                latestOnPress()
                                delay(60)
                            }
                        }
                        try {
                            do {
                                val changes = awaitPointerEvent().changes
                                changes.forEach { it.consume() }
                            } while (changes.any { it.pressed })
                        } finally {
                            pressed = false
                            holding?.cancel()
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // Material's chevrons fill half their box, so they are drawn larger to match iOS's
        val drawn = if (icon == Icons.Filled.Refresh || icon == Icons.Filled.VerticalAlignBottom) 28.dp else 36.dp
        Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(drawn))
    }
}
