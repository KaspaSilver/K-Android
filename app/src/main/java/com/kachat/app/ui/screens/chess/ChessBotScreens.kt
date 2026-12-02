package com.kachat.app.ui.screens.chess

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.navigation.NavController
import com.kachat.app.services.chess.ChessBotChallenge
import com.kachat.app.services.chess.ChessBotGame
import com.kachat.app.services.chess.ChessBotLinks
import com.kachat.app.services.chess.ChessBotProgress
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.ChessBot
import com.kachat.app.util.ChessBotCodec
import com.kachat.app.util.ChessBotResult
import com.kachat.app.util.ChessBotSidePreference
import com.kachat.app.util.ChessColor
import com.kachat.app.util.ChessEngine
import com.kachat.app.util.ChessMove
import com.kachat.app.util.ChessPiece
import com.kachat.app.util.ChessPieceType
import com.kachat.app.util.ChessSquare
import com.kachat.app.util.ChessText
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.rememberHaptics
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Inject
import com.kachat.app.ui.screens.SheetBarButton
import com.kachat.app.ui.screens.LocalDockInset
import com.kachat.app.ui.screens.ChessPieceGlyph
import com.kachat.app.ui.screens.ChessLightSquareColor
import com.kachat.app.ui.screens.ChessDarkSquareColor
import com.kachat.app.ui.screens.ActionSheetContainer

// Play > Bots (iOS ChessBotsView / ChessBotGameView, c3c04a1, ddec987): the ladder of five bots, one
// bot's page, and a game against it. The rules and the stamp on chain are ChessBotGame's.

@HiltViewModel
class ChessBotsViewModel @Inject constructor(
    val progress: ChessBotProgress,
    private val arena: com.kachat.app.services.chess.ChessArenaChannel,
) : ViewModel() {
    /** A fresh game. Its stamp runs on the app's own scope, not this screen's: a resignation on
     *  the way out still goes on chain after the board has closed (iOS's Task does the same). */
    fun newGame(bot: ChessBot, playerColor: ChessColor): ChessBotGame =
        ChessBotGame(bot, playerColor, arena, progress, gameScope)

    /** The game for this screen's [round], kept here so a dark-mode, language or font change
     *  (which rebuilds the screen) carries on the same game rather than dealing a new one. A
     *  random side is drawn once, with the game. */
    private var current: Pair<Int, ChessBotGame>? = null

    fun gameFor(round: Int, bot: ChessBot, side: com.kachat.app.util.ChessBotSidePreference): ChessBotGame {
        current?.let { (r, game) -> if (r == round && game.bot.level == bot.level) return game }
        return newGame(bot, side.resolve()).also { current = round to it }
    }

    /** This board's mark in [com.kachat.app.services.arcade.ArcadeLinkRouter] while a bot game is
     *  up (iOS `ChessBotBusyToken`, audit 2026-11-24 #11). */
    private val busyToken = java.util.UUID.randomUUID().toString()
    private var holdsChallenges = false

    /**
     * While the bot's board is up, an arcade challenge link waits instead of popping it: through
     * the game, and past its end too, so a win isn't swept away while its stamp goes out or its
     * result is read. Done or Back lets it through: cleared when the screen goes ([onCleared]),
     * not when it is merely hidden (a Kaspa Hub section kept alive), as iOS clears it in the
     * token's deinit.
     */
    fun holdArcadeChallenges() {
        holdsChallenges = true
        com.kachat.app.services.arcade.ArcadeLinkRouter.botGame(busyToken, running = true)
    }

    override fun onCleared() {
        if (holdsChallenges) com.kachat.app.services.arcade.ArcadeLinkRouter.botGame(busyToken, running = false)
    }

    private companion object {
        val gameScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    }
}

/** Whether the game on screen holds its player - a bot game, or a 1v1 or tournament game being
 *  played rather than watched, still on. The dock stays hidden until it is over, as iOS hides the
 *  tab bar while the player is locked in (the dock reads it: kaPlayShowsDock). */
object ChessGameDock {
    var lockedIn by mutableStateOf(false)
        private set
    /** The screen that last set [lockedIn]: one game screen opening straight over another (the
     *  next round's board) is set before the old one leaves, and the old one must not clear it. */
    private var holder: Any? = null

    /** Holds the dock away from the screen calling it while [locked], for as long as it is shown. */
    @Composable
    fun Hold(locked: Boolean) {
        DisposableEffect(locked) {
            val token = Any()
            holder = token
            lockedIn = locked
            onDispose { if (holder === token) lockedIn = false }
        }
    }
}

/** Play > Bots: the five bots as a ladder, level 1 to 5. Each level opens when the one before it
 *  is beaten; a locked bot shows who to beat first. */
@Composable
fun ChessBotsScreen(
    navController: NavController,
    /** A challenge from a post that opened here because its bot is still locked. */
    challenge: ChessBotChallenge? = null,
) {
    val vm: ChessBotsViewModel = hiltViewModel()
    val records by vm.progress.records.collectAsState()
    val colors = LocalAppColors.current
    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0),
        topBar = { ChessHomeBar(onBack = { navController.popBackStack() }, showConnectionDot = false, title = ChessText.string("Bots")) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(bottom = LocalDockInset.current + 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Default.Memory, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(48.dp))
                Text(ChessText.string("Climb the ladder"), color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 22.sp)
                Text(
                    ChessText.string("Five bots, level 1 to 5. Beat one to unlock the next. Each game's result is stamped on Kaspa when it ends."),
                    color = colors.textSecondary, fontSize = 15.sp, lineHeight = 20.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 32.dp),
                )
            }
            if (challenge != null) ChessBotChallengeBanner(challenge, Modifier.padding(horizontal = 16.dp))
            for (bot in ChessBot.all) {
                val unlocked = vm.progress.isUnlocked(bot, records)
                val record = vm.progress.record(bot, records)
                Row(
                    Modifier
                        .padding(horizontal = 16.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(colors.surface)
                        .clickable(enabled = unlocked) { navController.navigate("chess_bot/${bot.level}") }
                        .padding(14.dp)
                        .alpha(if (unlocked) 1f else 0.6f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChessBotAvatar(bot, 56.dp, greyed = !unlocked)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(bot.name, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(ChessText.format("Level %d · %s", bot.level, ChessText.string(bot.title)), color = colors.textSecondary, fontSize = 15.sp)
                        if (unlocked) {
                            ChessBotLevelStars(bot.level)
                            if (record.wins + record.losses + record.draws > 0) ChessBotRecordLine(record)
                        } else {
                            ChessBot.forLevel(bot.level - 1)?.let { previous ->
                                Text(ChessText.format("Beat %s to unlock", previous.name), color = colors.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    Icon(
                        if (unlocked) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.Default.Lock,
                        contentDescription = null, tint = colors.textSecondary,
                        modifier = Modifier.size(if (unlocked) 24.dp else 18.dp),
                    )
                }
            }
        }
    }
}

/** One bot before a game: who they are, the record against them, which side to play, what a
 *  game costs on chain - then Play. */
@Composable
fun ChessBotDetailScreen(
    level: Int,
    navController: NavController,
    /** The challenge from a post that opened this screen. */
    challenge: ChessBotChallenge? = null,
) {
    val bot = ChessBot.forLevel(level) ?: return
    val vm: ChessBotsViewModel = hiltViewModel()
    val records by vm.progress.records.collectAsState()
    val record = vm.progress.record(bot, records)
    val colors = LocalAppColors.current
    var side by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(ChessBotSidePreference.WHITE) }
    val haptic = rememberHaptics()
    // One whole sentence with the fee, another without it (iOS 077d777).
    val feeLine = remember(bot) {
        val fee = ChessBotCodec.stampFeeText()
        if (fee == null) {
            ChessText.string("The game itself is free. When it ends, win or lose, its result is stamped on Kaspa: one transaction from your wallet, one small fee.")
        } else {
            ChessText.format("The game itself is free. When it ends, win or lose, its result is stamped on Kaspa: one transaction from your wallet, about %s.", fee)
        }
    }
    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0),
        topBar = { ChessHomeBar(onBack = { navController.popBackStack() }, showConnectionDot = false, title = bot.name) },
        bottomBar = {
            Box(
                Modifier.fillMaxWidth().background(colors.background)
                    .padding(bottom = LocalDockInset.current)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(KaspaTeal)
                        .clickable {
                            haptic(IosHaptic.IMPACT_MEDIUM)
                            navController.navigate("chess_bot_game/${bot.level}/${side.name}")
                        }
                        .padding(vertical = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(ChessText.format("Play %s", bot.name), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1)
                }
            }
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(top = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ChessBotAvatar(bot, 104.dp)
                Text(bot.name, color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 22.sp, textAlign = TextAlign.Center)
                Text(ChessText.format("Level %d · %s", bot.level, ChessText.string(bot.title)), color = colors.textSecondary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                ChessBotLevelStars(bot.level)
                Text(
                    ChessText.string(bot.bio), color = colors.textSecondary, fontSize = 15.sp, lineHeight = 20.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 24.dp).padding(top = 4.dp),
                )
            }
            if (challenge != null) ChessBotChallengeBanner(challenge, Modifier.padding(horizontal = 16.dp))
            Row(
                Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.surface).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(ChessText.string("Your record"), color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                ChessBotRecordLine(record)
            }
            Column(
                Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.surface).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(ChessText.string("Play as"), color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                ChessSegmentedPicker(
                    titles = ChessBotSidePreference.entries.map { ChessText.string(it.label) },
                    selected = side.ordinal,
                    onSelect = { side = ChessBotSidePreference.entries[it] },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(Modifier.padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Default.Link, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(18.dp))
                Text(feeLine, color = colors.textSecondary, fontSize = 13.sp, lineHeight = 18.sp)
            }
        }
    }
}

/** Where the player was headed when a failed win stamp stopped them (iOS da59726). */
private enum class ChessBotLeaveAction { PLAY_AGAIN, DONE }

/** A game against a bot. Play again starts a fresh game (and a fresh [ChessBotGame]) in place. */
@Composable
fun ChessBotGameScreen(level: Int, sideName: String, navController: NavController) {
    val bot = ChessBot.forLevel(level) ?: return
    val side = runCatching { ChessBotSidePreference.valueOf(sideName) }.getOrDefault(ChessBotSidePreference.WHITE)
    var round by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    val vm: ChessBotsViewModel = hiltViewModel()
    key(round) {
        val game = vm.gameFor(round, bot, side)
        ChessBotMatch(game, navController, onPlayAgain = { round += 1 })
    }
}

/** The board against the bot, laid out like the online board: who you play and where the game
 *  stands, the board, then where the game's stamp on chain stands and the moves so far. */
@Composable
private fun ChessBotMatch(game: ChessBotGame, navController: NavController, onPlayAgain: () -> Unit) {
    val vm: ChessBotsViewModel = hiltViewModel()
    val bot = game.bot
    val playerColor = game.playerColor
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val board by game.board.collectAsState()
    val moves by game.moves.collectAsState()
    val result by game.result.collectAsState()
    val isThinking by game.isThinking.collectAsState()
    val stamp by game.stamp.collectAsState()
    var selectedSquare by remember { mutableStateOf<ChessSquare?>(null) }
    var pendingPromotion by remember { mutableStateOf<ChessMove?>(null) }
    var showResignConfirm by remember { mutableStateOf(false) }
    /** The back button while the game is on: leaving means resigning, and it asks. */
    var showLeaveWarning by remember { mutableStateOf(false) }
    var showEnd by remember { mutableStateOf(false) }
    /** Done, Play again or Back with a win whose stamp failed: leaving loses the stamp, so it asks. */
    var pendingLeave by remember { mutableStateOf<ChessBotLeaveAction?>(null) }
    val winStampFailed = result is ChessBotResult.Won && stamp is ChessBotGame.Stamp.Failed
    /** Share to KaPost: KaPost's composer over the board, with the post written (iOS 518fdc8c,
     *  owner 2026-11-24: you stay in KaPlay). */
    var shareText by remember { mutableStateOf<String?>(null) }
    /** Where Share to KaPost stands: posting, shared or not confirmed keep it off, so the win is
     *  never posted twice (audit 2026-11-24 #8). */
    var share by remember { mutableStateOf<ChessBotShareState>(ChessBotShareState.None) }
    val shareContext = androidx.compose.ui.platform.LocalContext.current
    fun perform(action: ChessBotLeaveAction) {
        when (action) {
            ChessBotLeaveAction.PLAY_AGAIN -> onPlayAgain()
            ChessBotLeaveAction.DONE -> navController.popBackStack()
        }
    }
    fun leave(action: ChessBotLeaveAction) {
        if (winStampFailed) pendingLeave = action else perform(action)
    }
    // Drawn from the player's side: playing black puts black at the bottom.
    val flipped = playerColor == ChessColor.BLACK
    val lockedIn = result == null
    val canPlayerMove = result == null && board.sideToMove == playerColor && !isThinking

    LaunchedEffect(Unit) {
        game.start()
        vm.holdArcadeChallenges()
    }
    // The board, and KaPost's composer over it (drawn in this same screen), hold Explorer links
    // until the board is left (iOS 46bde0ad, audit 2026-12-01-2 L26, L27). Through
    // OnScreenPresence, so a board kept but hidden holds nothing (audit 2026-12-01-3 P2).
    val presenceId = "chess-bot-${game.id}"
    com.kachat.app.ui.screens.OnScreenPresence(
        appear = { com.kachat.app.services.arcade.GameCoverPresence.set(presenceId, up = true) },
        disappear = { com.kachat.app.services.arcade.GameCoverPresence.set(presenceId, up = false) },
    )
    ChessGameDock.Hold(lockedIn)
    LaunchedEffect(result) {
        val r = result ?: return@LaunchedEffect
        selectedSquare = null
        haptic(
            when (r) {
                is ChessBotResult.Won -> IosHaptic.SUCCESS
                is ChessBotResult.Lost -> IosHaptic.ERROR
                is ChessBotResult.Drawn -> IosHaptic.IMPACT_MEDIUM
            }
        )
        showEnd = true
    }
    androidx.activity.compose.BackHandler(enabled = lockedIn || winStampFailed) {
        if (lockedIn) showLeaveWarning = true else leave(ChessBotLeaveAction.DONE)
    }

    // One whole sentence per way the game can end (ChessBotGame.finish's reasons, iOS 077d777).
    val statusText = when (val r = result) {
        // The player wins only by checkmate.
        is ChessBotResult.Won -> if (game.playerMoveCount == 1) {
            ChessText.string("You won by checkmate in 1 move.")
        } else {
            ChessText.format("You won by checkmate in %d moves.", game.playerMoveCount)
        }
        is ChessBotResult.Lost ->
            if (r.reason == "resignation") ChessText.format("You resigned. %s wins.", bot.name)
            else ChessText.format("%s won by checkmate.", bot.name)
        is ChessBotResult.Drawn -> when (r.reason) {
            "stalemate" -> ChessText.string("Draw by stalemate.")
            "insufficient material" -> ChessText.string("Draw by insufficient material.")
            "the fifty-move rule" -> ChessText.string("Draw by the fifty-move rule.")
            "threefold repetition" -> ChessText.string("Draw by threefold repetition.")
            else -> ChessText.string("Draw.")
        }
        null -> when {
            isThinking -> ChessText.format("%s is thinking…", bot.name)
            board.sideToMove == playerColor ->
                ChessText.string(if (ChessEngine.isKingInCheck(playerColor, board)) "Check. Your move." else "Your move")
            else -> ChessText.format("%s to move", bot.name)
        }
    }

    val legalDestinations: List<ChessSquare> = selectedSquare?.takeIf { canPlayerMove }?.let { from ->
        ChessEngine.legalMoves(from, board).map { it.to }
    } ?: emptyList()

    // The king of the side to move, when it is in check - tinted red.
    val checkedKing: ChessSquare? = run {
        val sideToMove = board.sideToMove
        if (!ChessEngine.isKingInCheck(sideToMove, board)) return@run null
        for (rank in 0..7) for (file in 0..7) {
            val square = ChessSquare(file, rank)
            val piece = board.piece(square)
            if (piece?.type == ChessPieceType.KING && piece.color == sideToMove) return@run square
        }
        null
    }

    fun tap(sq: ChessSquare) {
        if (!canPlayerMove) return
        val from = selectedSquare
        if (from != null) {
            if (sq in legalDestinations) {
                val move = ChessMove(from, sq, null)
                selectedSquare = null
                if (board.piece(from)?.type == ChessPieceType.PAWN && sq.rank == (if (playerColor == ChessColor.WHITE) 7 else 0)) {
                    pendingPromotion = move
                } else {
                    haptic(IosHaptic.IMPACT_LIGHT)
                    game.play(move)
                }
                return
            }
            selectedSquare = if (board.piece(sq)?.color == playerColor) sq else null
            return
        }
        if (board.piece(sq)?.color == playerColor) selectedSquare = sq
    }

    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            ChessHomeBar(
                onBack = { if (lockedIn) showLeaveWarning = true else leave(ChessBotLeaveAction.DONE) },
                showConnectionDot = false,
                centerTitle = ChessText.format("Level %d", bot.level),
            ) {
                if (lockedIn) SheetBarButton(ChessText.string("Resign"), onClick = { showResignConfirm = true }, color = colors.danger)
            }
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(top = 8.dp).padding(bottom = LocalDockInset.current),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Header: who you play and where the game stands.
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ChessBotAvatar(bot, 44.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(bot.name, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (playerColor == ChessColor.WHITE) {
                                ChessText.format("Level %d · %s · You play white", bot.level, ChessText.string(bot.title))
                            } else {
                                ChessText.format("Level %d · %s · You play black", bot.level, ChessText.string(bot.title))
                            },
                            color = colors.textSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (isThinking) com.kachat.app.ui.theme.IosActivityIndicator(color = colors.textSecondary, modifier = Modifier.size(20.dp))
                }
                Text(
                    statusText,
                    color = if (result != null) colors.textSecondary else colors.textPrimary,
                    fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                )
            }

            // The board.
            BoxWithConstraints(
                Modifier.padding(horizontal = 16.dp).fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                val size = maxWidth / 8
                val ranks = if (flipped) (0..7).toList() else (7 downTo 0).toList()
                val files = if (flipped) (7 downTo 0).toList() else (0..7).toList()
                val last = moves.lastOrNull()?.move
                Column(Modifier.matchParentSize()) {
                    for (rank in ranks) {
                        Row {
                            for (file in files) {
                                val sq = ChessSquare(file, rank)
                                val isLight = (file + rank) % 2 != 0
                                Box(
                                    Modifier.size(size).background(if (isLight) ChessLightSquareColor else ChessDarkSquareColor).clickable { tap(sq) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (last != null && (last.from == sq || last.to == sq)) Box(Modifier.fillMaxSize().background(Color.Yellow.copy(alpha = 0.35f)))
                                    if (checkedKing == sq) Box(Modifier.fillMaxSize().background(Color.Red.copy(alpha = 0.45f)))
                                    if (selectedSquare == sq) Box(Modifier.fillMaxSize().background(KaspaTeal.copy(alpha = 0.35f)))
                                    board.piece(sq)?.let { ChessPieceGlyph(it, fontSize = (size.value * 0.7f).sp) }
                                    if (sq in legalDestinations) {
                                        Box(Modifier.size(size * 0.3f).clip(CircleShape).background(KaspaTeal.copy(alpha = 0.55f)))
                                    }
                                }
                            }
                        }
                    }
                }
                val r = result
                androidx.compose.animation.AnimatedVisibility(
                    visible = showEnd && r != null, enter = fadeIn(), exit = fadeOut(),
                    modifier = Modifier.matchParentSize(),
                ) {
                    if (r != null) {
                        ChessBotEndOverlay(
                            bot = bot,
                            result = r,
                            statusText = statusText,
                            stamp = stamp,
                            share = share,
                            onShare = {
                                haptic(IosHaptic.IMPACT_LIGHT)
                                // No wallet, no challenge to share (iOS shareText returns nil).
                                val byAddress = vm.progress.address
                                if (byAddress.isNotEmpty()) shareText = ChessBotLinks.shareText(bot, game.playerMoveCount, byAddress, game.id)
                            },
                            onRetryStamp = { game.retry() },
                            unlocked = if (r is ChessBotResult.Won && vm.progress.record(bot).wins == 1) ChessBot.forLevel(bot.level + 1) else null,
                            onPlayAgain = { leave(ChessBotLeaveAction.PLAY_AGAIN) },
                            onDone = { leave(ChessBotLeaveAction.DONE) },
                            onSeeBoard = { showEnd = false },
                        )
                    }
                }
            }

            // Where the stamp stands: a spinner while it goes out, a check once it is on chain,
            // Retry when it failed, a question mark (no Retry) when it may have gone through
            // (iOS 4922804).
            Column(
                Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.surface).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Link, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        ChessText.string(when (stamp) {
                            ChessBotGame.Stamp.None -> "The result goes on Kaspa when the game ends"
                            ChessBotGame.Stamp.Sending -> "Stamping the result on Kaspa…"
                            ChessBotGame.Stamp.Stamped -> "Result stamped on Kaspa"
                            is ChessBotGame.Stamp.Failed -> "Couldn't stamp the result on Kaspa"
                            is ChessBotGame.Stamp.Unconfirmed -> "The stamp may have gone through"
                        }),
                        color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    when (stamp) {
                        ChessBotGame.Stamp.None -> Unit
                        ChessBotGame.Stamp.Sending -> com.kachat.app.ui.theme.IosActivityIndicator(color = colors.textSecondary, modifier = Modifier.size(16.dp))
                        ChessBotGame.Stamp.Stamped -> Icon(Icons.Default.CheckCircle, contentDescription = null, tint = colors.success, modifier = Modifier.size(18.dp))
                        is ChessBotGame.Stamp.Failed -> Text(
                            ChessText.string("Retry"), color = KaspaTeal, fontWeight = FontWeight.Bold, fontSize = 12.sp,
                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { game.retry() }.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                        // iOS "questionmark.circle.fill" in orange
                        is ChessBotGame.Stamp.Unconfirmed -> Box(
                            Modifier.size(18.dp).clip(CircleShape).background(Color(0xFFFF9500)),
                            contentAlignment = Alignment.Center,
                        ) { Text("?", color = colors.surface, fontWeight = FontWeight.Bold, fontSize = 12.sp) }
                    }
                }
                // A key or a message already written for the reader: looked up either way (iOS 077d777).
                (stamp as? ChessBotGame.Stamp.Failed)?.let { Text(ChessText.string(it.error), color = colors.danger, fontSize = 11.sp, maxLines = 3) }
                (stamp as? ChessBotGame.Stamp.Unconfirmed)?.let { Text(ChessText.string(it.note), color = colors.textSecondary, fontSize = 11.sp, maxLines = 3) }
            }

            // The moves in short notation, numbered in pairs, following the newest.
            val moveScroll = rememberScrollState()
            LaunchedEffect(moves.size) { moveScroll.animateScrollTo(moveScroll.maxValue) }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(moveScroll).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                val style = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                if (moves.isEmpty()) {
                    Text(if (playerColor == ChessColor.WHITE) ChessText.string("You move first.") else ChessText.format("%s moves first.", bot.name), color = colors.textSecondary, style = style)
                }
                for (index in moves.indices step 2) {
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("${index / 2 + 1}.", color = colors.textSecondary, style = style)
                        Text(notation(moves[index]), color = colors.textPrimary, style = style)
                        moves.getOrNull(index + 1)?.let { Text(notation(it), color = colors.textPrimary, style = style) }
                    }
                }
            }
        }

        pendingPromotion?.let { move ->
            Dialog(onDismissRequest = { pendingPromotion = null }) {
                Column(
                    Modifier.clip(RoundedCornerShape(16.dp)).background(colors.surface).padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(ChessText.string("Promote to"), color = colors.textPrimary, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        listOf(ChessPieceType.QUEEN, ChessPieceType.ROOK, ChessPieceType.BISHOP, ChessPieceType.KNIGHT).forEach { type ->
                            // named for TalkBack (iOS 46bde0ad, audit 2026-12-01-2 L40)
                            val pieceName = androidx.compose.ui.res.stringResource(ChessText.pieceNameRes(type))
                            Box(
                                Modifier.size(60.dp).clip(RoundedCornerShape(12.dp)).background(colors.surfaceVariant).clickable {
                                    pendingPromotion = null
                                    haptic(IosHaptic.IMPACT_LIGHT)
                                    game.play(ChessMove(move.from, move.to, type))
                                }.semantics(mergeDescendants = true) { contentDescription = pieceName },
                                contentAlignment = Alignment.Center,
                            ) { ChessPieceGlyph(ChessPiece(type, playerColor), fontSize = 44.sp) }
                        }
                    }
                }
            }
        }
    }

    shareText?.let { text ->
        com.kachat.app.ui.screens.KaPostQuickComposer(
            text = text,
            onPosting = {
                share = ChessBotShareState.Posting
                com.kachat.app.ui.screens.IosToasts.show(shareContext.getString(com.kachat.app.R.string.arcade_posting))
            },
            onResult = { outcome ->
                outcome.fold(
                    onSuccess = {
                        share = ChessBotShareState.Shared
                        com.kachat.app.ui.screens.IosToasts.show(shareContext.getString(com.kachat.app.R.string.arcade_posted))
                    },
                    onFailure = { error ->
                        if (error is com.kachat.app.services.SendOutcomeUnknownException) {
                            share = ChessBotShareState.Unconfirmed
                            com.kachat.app.ui.screens.IosToasts.error(com.kachat.app.util.UserFacingError.message(error, shareContext.getString(com.kachat.app.R.string.send_outcome_unknown)))
                        } else {
                            val message = com.kachat.app.services.chess.ChessTournamentService.friendlySendErrorMessage(error)
                            share = ChessBotShareState.Failed(message)
                            com.kachat.app.ui.screens.IosToasts.error(ChessText.string(message))
                        }
                    },
                )
            },
            onClose = { shareText = null },
        )
    }

    // iOS's alert, its three buttons stacked as iOS stacks them.
    pendingLeave?.let { action ->
        val hairline = colors.textSecondary.copy(alpha = 0.3f)
        @Composable
        fun alertButton(title: String, color: Color, weight: FontWeight, onClick: () -> Unit) {
            Box(
                Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 11.dp),
                contentAlignment = Alignment.Center,
            ) { Text(title, color = color, fontWeight = weight, fontSize = 17.sp) }
        }
        com.kachat.app.ui.theme.IosAlertDialog(
            onDismissRequest = { pendingLeave = null },
            title = { Text(ChessText.string("Your win isn't on Kaspa yet")) },
            text = { Text(ChessText.string("The stamp failed. If you leave now it can't be sent again, and this win won't count on the leaderboard.")) },
            confirmButton = {
                Column(Modifier.fillMaxWidth()) {
                    alertButton(ChessText.string("Retry the stamp"), KaspaTeal, FontWeight.Normal) {
                        pendingLeave = null
                        game.retry()
                    }
                    Box(Modifier.fillMaxWidth().height(0.5.dp).background(hairline))
                    alertButton(ChessText.string("Leave anyway"), colors.danger, FontWeight.Normal) {
                        pendingLeave = null
                        perform(action)
                    }
                    Box(Modifier.fillMaxWidth().height(0.5.dp).background(hairline))
                    alertButton(ChessText.string("Stay"), KaspaTeal, FontWeight.SemiBold) { pendingLeave = null }
                }
            },
        )
    }

    // One sheet behind Resign - and behind the back button while the game is on, where leaving
    // means resigning.
    if (showResignConfirm || showLeaveWarning) {
        val leaving = showLeaveWarning
        // One whole text per case, so a translation can order it as its language needs (iOS 077d777).
        val consequence = if (leaving) {
            ChessText.format("If you leave, you resign the game. It counts as a loss against %s, and the result goes on Kaspa in one transaction.", bot.name)
        } else {
            ChessText.format("It counts as a loss against %s, and the result goes on Kaspa in one transaction.", bot.name)
        }
        val dismiss = { showResignConfirm = false; showLeaveWarning = false }
        ActionSheetContainer(
            title = ChessText.string(if (leaving) "Leave the game?" else "Resign this game?"),
            subtitle = null,
            onDismiss = dismiss,
        ) {
            Icon(
                if (leaving) Icons.AutoMirrored.Filled.ExitToApp else Icons.Default.Flag,
                contentDescription = null, tint = colors.danger,
                modifier = Modifier.size(34.dp).align(Alignment.CenterHorizontally),
            )
            Spacer(Modifier.height(10.dp))
            Text(
                consequence,
                color = colors.textSecondary, fontSize = 14.sp, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
            Spacer(Modifier.height(16.dp))
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(colors.danger)
                    .clickable {
                        dismiss()
                        game.resign()
                        if (leaving) navController.popBackStack()
                    }
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) { Text(ChessText.string(if (leaving) "Resign and leave" else "Resign"), color = Color.White, fontWeight = FontWeight.SemiBold) }
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(colors.surfaceVariant)
                    .clickable { dismiss() }.padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) { Text(ChessText.string(if (leaving) "Stay" else "Keep playing"), color = colors.textPrimary, fontWeight = FontWeight.SemiBold) }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** Where Share to KaPost stands for a bot win (iOS 518fdc8c `ShareState`, audit 2026-11-24 #8). */
internal sealed class ChessBotShareState {
    data object None : ChessBotShareState()
    data object Posting : ChessBotShareState()
    data object Shared : ChessBotShareState()
    /** The post may have gone out: no second Share. */
    data object Unconfirmed : ChessBotShareState()
    /** It definitely didn't go: Share is on again. */
    data class Failed(val message: String) : ChessBotShareState()

    val allowsShare: Boolean get() = this is None || this is Failed
}

@Composable
private fun ChessBotEndOverlay(
    bot: ChessBot,
    result: ChessBotResult,
    statusText: String,
    stamp: ChessBotGame.Stamp,
    share: ChessBotShareState,
    onShare: () -> Unit,
    onRetryStamp: () -> Unit,
    unlocked: ChessBot?,
    onPlayAgain: () -> Unit,
    onDone: () -> Unit,
    onSeeBoard: () -> Unit,
) {
    val colors = LocalAppColors.current
    val (icon, headline, tint) = when (result) {
        is ChessBotResult.Won -> Triple(Icons.Default.EmojiEvents, ChessText.string("You won!"), Color(0xFFFF9500))
        is ChessBotResult.Lost -> Triple(Icons.Default.Flag, ChessText.string("You lost"), colors.danger)
        is ChessBotResult.Drawn -> Triple(Icons.Default.DragHandle, ChessText.string("Draw"), colors.textSecondary)
    }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
        Column(
            Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(44.dp))
            Text(headline, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 22.sp)
            Text(statusText, color = Color.White.copy(alpha = 0.85f), fontSize = 15.sp, textAlign = TextAlign.Center)
            if (unlocked != null) {
                Text(ChessText.format("%s is unlocked!", unlocked.name), color = Color(0xFFFF9500), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }
            // Share to KaPost (the KaPost composer), once the win is on chain: what the post shows off can be looked up.
            // Posts off: no Share to KaPost once stamped; stamping and its retry still show (iOS
            // 46bde0ad, audit 2026-12-01-2 L13).
            val postsOn by com.kachat.app.ui.KaPostsFeature.enabled.collectAsState()
            if (result is ChessBotResult.Won && (postsOn || stamp != ChessBotGame.Stamp.Stamped)) {
                // Nothing to do while it goes out, or once it may have gone through: no second
                // stamp of the same game (iOS 4922804).
                val waiting = stamp == ChessBotGame.Stamp.None || stamp == ChessBotGame.Stamp.Sending ||
                    stamp is ChessBotGame.Stamp.Unconfirmed || !share.allowsShare
                Row(
                    Modifier.padding(top = 6.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFFFF9500))
                        .clickable(enabled = !waiting) {
                            when {
                                stamp is ChessBotGame.Stamp.Failed -> onRetryStamp()
                                com.kachat.app.ui.KaPostsFeature.isEnabled -> onShare()
                                else -> Unit
                            }
                        }
                        .padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        when (stamp) {
                            ChessBotGame.Stamp.Stamped -> when (share) {
                                ChessBotShareState.Posting -> androidx.compose.ui.res.stringResource(com.kachat.app.R.string.arcade_posting)
                                ChessBotShareState.Shared -> androidx.compose.ui.res.stringResource(com.kachat.app.R.string.arcade_shared)
                                ChessBotShareState.Unconfirmed -> ChessText.string("Not confirmed")
                                else -> ChessText.string("Share to KaPost")
                            }
                            is ChessBotGame.Stamp.Failed -> ChessText.string("Retry the stamp")
                            is ChessBotGame.Stamp.Unconfirmed -> ChessText.string("Not confirmed")
                            else -> ChessText.string("Stamping the result…")
                        },
                        color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                    )
                }
            }
            Row(
                Modifier.padding(top = if (result is ChessBotResult.Won) 0.dp else 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(KaspaTeal).clickable { onPlayAgain() }.padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(ChessText.string("Play again"), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.2f)).clickable { onDone() }.padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(ChessText.string("Done"), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
            }
            Text(
                ChessText.string("See the board"), color = Color.White.copy(alpha = 0.8f), fontWeight = FontWeight.SemiBold, fontSize = 12.sp,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { onSeeBoard() }.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

/** What a challenge from a post asks, at the top of the screen it opened. */
@Composable
private fun ChessBotChallengeBanner(challenge: ChessBotChallenge, modifier: Modifier = Modifier) {
    val vm: ChessBotsViewModel = hiltViewModel()
    val names: ChessTournamentViewModel = hiltViewModel()
    val records by vm.progress.records.collectAsState()
    val contacts by names.contacts.collectAsState()
    val colors = LocalAppColors.current
    val orange = Color(0xFFFF9500)
    // One whole text per case: who is known or not, moves or not, locked or not (iOS 077d777).
    val who = challenge.by?.let { chessName(it, contacts) }
    val bot = challenge.bot
    val moves = challenge.moves
    val claim = when {
        who != null && moves != null -> ChessText.format("%s beat %s in %d moves. Can you do it in fewer?", who, bot.name, moves)
        moves != null -> ChessText.format("Someone beat %s in %d moves. Can you do it in fewer?", bot.name, moves)
        who != null -> ChessText.format("%s challenges you to beat %s.", who, bot.name)
        else -> ChessText.format("Someone challenges you to beat %s.", bot.name)
    }
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(orange.copy(alpha = 0.14f)).padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Default.Flag, contentDescription = null, tint = orange, modifier = Modifier.size(22.dp))
        Text(
            // Its own sentence after the claim, never part of it.
            if (vm.progress.isUnlocked(bot, records)) claim
            else claim + " " + ChessText.format("%s is still locked: climb the ladder to reach it.", bot.name),
            color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
        )
    }
}

/** Short notation for a played move: O-O, Nf3, exd5, e8=Q. */
private fun notation(played: ChessBotGame.PlayedMove): String {
    val move = played.move
    if (played.piece == ChessPieceType.KING && kotlin.math.abs(move.to.file - move.from.file) == 2) {
        return if (move.to.file == 6) "O-O" else "O-O-O"
    }
    val letter = when (played.piece) {
        ChessPieceType.PAWN -> if (played.captured != null) move.from.algebraic.take(1) else ""
        ChessPieceType.KNIGHT -> "N"
        ChessPieceType.BISHOP -> "B"
        ChessPieceType.ROOK -> "R"
        ChessPieceType.QUEEN -> "Q"
        ChessPieceType.KING -> "K"
    }
    val promotion = move.promotion?.let { "=" + (it.promotionLetter ?: "q").uppercase() } ?: ""
    return letter + (if (played.captured != null) "x" else "") + move.to.algebraic + promotion
}

/** A bot's face: initials on its gradient, its level in a badge. */
@Composable
fun ChessBotAvatar(bot: ChessBot, size: Dp, greyed: Boolean = false) {
    val colors = LocalAppColors.current
    val gradient = if (greyed) bot.colors.map { c -> val g = 0.3f * c.red + 0.59f * c.green + 0.11f * c.blue; Color(g, g, g) } else bot.colors
    Box(Modifier.size(size)) {
        Box(
            Modifier.matchParentSize().clip(CircleShape).background(Brush.verticalGradient(gradient)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                bot.initials,
                color = Color.White,
                fontWeight = FontWeight.Black,
                fontSize = (size.value * 0.36f).sp,
                style = TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.25f), offset = androidx.compose.ui.geometry.Offset(0f, 2f), blurRadius = 2f)),
            )
        }
        Box(
            Modifier.align(Alignment.BottomEnd).size(size * 0.36f).clip(CircleShape).background(colors.background)
                .border(1.5.dp, gradient.last(), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text("${bot.level}", color = colors.textPrimary, fontWeight = FontWeight.Black, fontSize = (size.value * 0.2f).sp)
        }
    }
}

/** Five stars, [level] of them filled. */
@Composable
fun ChessBotLevelStars(level: Int) {
    val colors = LocalAppColors.current
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (star in 1..5) {
            Icon(
                if (star <= level) Icons.Default.Star else Icons.Default.StarBorder,
                contentDescription = if (star == 1) ChessText.format("Level %d of 5", level) else null,
                tint = if (star <= level) Color(0xFFFF9500) else colors.textSecondary.copy(alpha = 0.5f),
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

@Composable
fun ChessBotRecordLine(record: ChessBotProgress.Record) {
    val colors = LocalAppColors.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val style = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
        Text(ChessText.format("%d W", record.wins), color = colors.success, style = style)
        Text(ChessText.format("%d L", record.losses), color = colors.danger, style = style)
        Text(ChessText.format("%d D", record.draws), color = colors.textSecondary, style = style)
    }
}
