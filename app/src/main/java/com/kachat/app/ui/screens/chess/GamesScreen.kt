package com.kachat.app.ui.screens.chess

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import androidx.navigation.compose.currentBackStackEntryAsState
import com.kachat.app.services.arcade.ArcadeLinkRouter
import com.kachat.app.services.chess.ChessBotLinkRouter
import com.kachat.app.ui.screens.HubCard
import com.kachat.app.ui.screens.LocalDockInset
import com.kachat.app.ui.screens.arcade.ArcadeGameIcon
import com.kachat.app.ui.screens.arcade.ArcadeRoutes
import com.kachat.app.ui.screens.arcade.ArcadeText
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.ArcadeGame
import com.kachat.app.util.KaPlayText
import com.kachat.app.viewmodels.WalletViewModel

/**
 * The KaPlay tab (iOS `.games`, KaPlay's Play tab; iOS 518fdc8c `GamesView`): a card per game.
 * Chess, then the arcade (Snake, 2048 and Blocks, since 2026-11-23, ARCADE.md); a new game is one more
 * card here. Its title is "Arcade" in each language (iOS 47631a48; it was "KaPlay"). No connection dot
 * (iOS 518fdc8c: it's on Settings only).
 *
 * A bot challenge from a post (`ChessBotLinks.open`, [ChessBotLinkRouter]) is for chess: this
 * screen opens Chess, and [ChessHomeScreen] takes the challenge from the router. A score challenge
 * ([ArcadeLinkRouter]) opens that game's home with the score to beat. A challenge never pops a
 * game: while a bot game or an online game is on, or an arcade round is up, it waits in its router
 * until that is over (audit 2026-11-24 #11; pages over this screen are
 * [com.kachat.app.ui.screens.arcade.ArcadeChallengeRouting]'s).
 */
@Composable
fun GamesScreen(
    navController: NavController,
    @Suppress("UNUSED_PARAMETER") walletViewModel: WalletViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    // The chess sentences are looked up by their English (normally set up at launch).
    KaPlayText.init(context)
    val chessChallenge by ChessBotLinkRouter.challenge.collectAsState()
    val arcadeChallenge by ArcadeLinkRouter.challenge.collectAsState()
    val roundOpen by ArcadeLinkRouter.arcadeRoundOpen.collectAsState()
    val botGame by ArcadeLinkRouter.botGameToken.collectAsState()
    // This screen's own entry: a challenge is followed only from here, never from under a page
    // already open over it unless that page may be closed for it.
    val ownEntry = androidx.compose.ui.platform.LocalLifecycleOwner.current as? androidx.navigation.NavBackStackEntry
    val top by navController.currentBackStackEntryAsState()
    // Kept alive but hidden in Kaspa Hub (iOS 428a797b): not on screen, so it waits until it shows.
    val hubHidden = com.kachat.app.ui.screens.LocalHubSectionHidden.current

    // A bot challenge opens Chess from here; an arcade round on screen keeps it waiting (audit
    // 2026-11-24 #11). With a page over this screen, [ArcadeChallengeRouting] closes an arcade
    // game's home for it, and ChessHomeScreen takes it when Chess is open.
    LaunchedEffect(chessChallenge, top, hubHidden, roundOpen) {
        if (chessChallenge != null && !hubHidden && !roundOpen && ownEntry != null && top?.id == ownEntry.id) {
            navController.navigate(KaPlayRoutes.HOME)
        }
    }

    // A score challenge from a post: that game's home, with the score to beat - from here, unless
    // a bot game or an arcade round holds it. A page over this screen is
    // [ArcadeChallengeRouting]'s to close.
    LaunchedEffect(arcadeChallenge, top, hubHidden, roundOpen, botGame) {
        val challenge = arcadeChallenge ?: return@LaunchedEffect
        if (hubHidden || ownEntry == null || top?.id != ownEntry.id || roundOpen || botGame != null) return@LaunchedEffect
        ArcadeLinkRouter.challenge.value = null
        navController.navigate(ArcadeRoutes.home(challenge.game, challenge))
    }

    Scaffold(
        containerColor = LocalAppColors.current.background,
        contentWindowInsets = WindowInsets(0),
        // The header every other Hub section and dock tab carries (Posts, Cold Storage, Portfolio):
        // its bar keeps the glass row's 44 height with nothing in it, so the balance and the title
        // sit where theirs do. ChessHomeBar's bar shrank to the balance alone and lifted both
        // (release audit 2026-11-27 E4).
        topBar = { com.kachat.app.ui.screens.MainPageHeader(title = stringResource(com.kachat.app.R.string.tab_arcade)) },
    ) { padding ->
        // Kaspa Hub's page: its title, its cards, two across (iOS 5.7, owner 2026-12-30)
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp, bottom = 24.dp + LocalDockInset.current),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // null: chess, then the arcade's own
            for (row in (listOf<ArcadeGame?>(null) + ArcadeGame.entries).chunked(2)) {
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    for (game in row) {
                        val card = Modifier.weight(1f).fillMaxHeight()
                        if (game == null) {
                            HubCard(
                                title = KaPlayText.string("Chess"),
                                // the bots alone with online chess off (iOS 47463893 `ChessOnline`)
                                blurb = if (com.kachat.app.util.ChessOnline.isOn) {
                                    KaPlayText.string("1v1, tournaments and five bots. Online moves and bot results go on Kaspa.")
                                } else stringResource(com.kachat.app.R.string.s57_chess_blurb),
                                onClick = { navController.navigate(KaPlayRoutes.HOME) },
                                modifier = card,
                            ) { isCorner, color ->
                                Icon(
                                    chessTabIconPainter(), contentDescription = null, tint = color,
                                    modifier = chessTabIconModifier(if (isCorner) 66.dp else 19.dp),
                                )
                            }
                        } else {
                            HubCard(
                                title = ArcadeText.title(game),
                                blurb = ArcadeText.blurb(game),
                                onClick = { navController.navigate(ArcadeRoutes.home(game)) },
                                modifier = card,
                            ) { isCorner, color -> ArcadeGameIcon(game, if (isCorner) 76.dp else 17.dp, color) }
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}
