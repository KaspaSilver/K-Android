package com.kachat.app.util

import com.kachat.app.ui.components.CycleButtons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Chess's leaderboard cycle button (iOS 518fdc8c ChessHomeView.boardChoices). */
class ChessHomeBoardsTest {
    private val choices = ChessHomeBoards.choices

    @Test
    fun stopsInIosOrder() {
        // online chess off (iOS 47463893 `ChessOnline`): the bots' boards alone, 10 stops; 14 with 1v1 and Tournaments
        val online = if (ChessOnline.isOn) 4 else 0
        assertEquals(online + ChessBot.all.size * 2, choices.size)
        if (ChessOnline.isOn) {
            assertEquals(ChessBoardChoice(ChessBoardChoice.Kind.Duel, ChessLeaderboardPeriod.MONTH), choices[0])
            assertEquals(ChessBoardChoice(ChessBoardChoice.Kind.Duel, ChessLeaderboardPeriod.ALL_TIME), choices[1])
            assertEquals(ChessBoardChoice(ChessBoardChoice.Kind.Tournament, ChessLeaderboardPeriod.MONTH), choices[2])
            assertEquals(ChessBoardChoice(ChessBoardChoice.Kind.Tournament, ChessLeaderboardPeriod.ALL_TIME), choices[3])
        } else {
            assertTrue(choices.all { it.kind is ChessBoardChoice.Kind.Bot })
        }
        val bots = choices.drop(online)
        assertEquals(ChessBot.all.flatMap { listOf(it.level, it.level) }, bots.map { (it.kind as ChessBoardChoice.Kind.Bot).level })
        assertEquals(
            List(ChessBot.all.size) { listOf(ChessLeaderboardPeriod.MONTH, ChessLeaderboardPeriod.ALL_TIME) }.flatten(),
            bots.map { it.period },
        )
        assertEquals(choices.size, choices.toSet().size)
    }

    @Test
    fun cycleShowsACountNotDotsAndWrapsRound() {
        assertFalse(CycleButtons.showsDots(choices.size))
        assertEquals("3/${choices.size}", CycleButtons.positionLabel(choices, choices[2]))
        assertEquals(choices[0], CycleButtons.next(choices, choices.last()))
        assertEquals(choices[1], CycleButtons.next(choices, choices[0]))
    }

    @Test
    fun titlesAndEmptyTextsInEnglish() {
        // No resources in a unit test: the English keys come back, as iOS falls back to the key.
        val duelMonth = ChessBoardChoice(ChessBoardChoice.Kind.Duel, ChessLeaderboardPeriod.MONTH)
        val tournamentsAllTime = ChessBoardChoice(ChessBoardChoice.Kind.Tournament, ChessLeaderboardPeriod.ALL_TIME)
        assertEquals("1v1 · This month", ChessHomeBoards.title(duelMonth))
        assertEquals("Tournaments · All time", ChessHomeBoards.title(tournamentsAllTime))
        val first = ChessBot.all.first()
        val firstMonth = ChessBoardChoice(ChessBoardChoice.Kind.Bot(first.level), ChessLeaderboardPeriod.MONTH)
        val firstAllTime = ChessBoardChoice(ChessBoardChoice.Kind.Bot(first.level), ChessLeaderboardPeriod.ALL_TIME)
        assertEquals("${first.name} · This month", ChessHomeBoards.title(firstMonth))
        assertEquals("No finished 1v1 games this month yet.", ChessHomeBoards.emptyText(duelMonth))
        assertEquals("No finished tournaments yet.", ChessHomeBoards.emptyText(tournamentsAllTime))
        assertEquals("Nobody has beaten ${first.name} yet.", ChessHomeBoards.emptyText(firstAllTime))
    }
}
