package com.kachat.app.services

import com.kachat.app.models.MessageEntity
import com.kachat.app.repository.ChatRepository
import com.kachat.app.services.publicchats.PushedRoomWindows
import com.kachat.app.services.publicchats.RoomLateUnread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iPhone e0ecf6ec (audit 2026-11-29): chats, rooms and groups. */
class E0eChatsPortTest {

    // PushKindReliability

    @Test
    fun `three found messages with no push make a kind unreliable until a push comes`() {
        val kind = PushKindReliability("test")
        val now = 10_000_000L
        assertTrue(kind.isReliable)
        repeat(3) { i ->
            assertEquals(PushKindReliability.GRACE_MS, kind.admit("tx$i", now, now))
            kind.settle(pushCame = false)
        }
        assertFalse(kind.isReliable)
        kind.notePush("txz")
        assertTrue(kind.isReliable)
    }

    @Test
    fun `a found message whose push came clears the misses`() {
        val kind = PushKindReliability("test")
        kind.settle(false)
        kind.settle(false)
        kind.settle(true)
        kind.settle(false)
        kind.settle(false)
        assertTrue(kind.isReliable)
    }

    @Test
    fun `old, timeless or already judged messages are not judged`() {
        val kind = PushKindReliability("test")
        val now = 100_000_000L
        assertNull(kind.admit("old", now - PushKindReliability.MAX_AGE_MS, now))
        assertNull(kind.admit("notime", 0L, now))
        assertNull(kind.admit("", now, now))
        // mined 20 s ago: judged 40 s from now
        assertEquals(40_000L, kind.admit("TxA", now - 20_000L, now))
        assertNull(kind.admit("txa", now - 20_000L, now))
        // mined 2 minutes ago: judged at once
        assertEquals(0L, kind.admit("txb", now - 120_000L, now))
    }

    @Test
    fun `reset forgets the misses`() {
        val kind = PushKindReliability("test")
        repeat(3) { kind.settle(false) }
        assertFalse(kind.isReliable)
        kind.reset()
        assertTrue(kind.isReliable)
    }

    // Pushed room windows

    @Test
    fun `a pushed room's window lasts at least one beat and ends when its message is in`() {
        assertEquals(35_000L, PushedRoomWindows.windowLengthMs(30_000L))
        assertEquals(65_000L, PushedRoomWindows.windowLengthMs(60_000L))
        val windows = PushedRoomWindows()
        windows.open("kaspa", "AA", nowMs = 0L, lengthMs = 35_000L)
        windows.open("kaspa", "bb", nowMs = 10_000L, lengthMs = 35_000L)
        assertEquals(setOf("kaspa"), windows.live(40_000L))
        assertEquals(setOf("aa", "bb"), windows.waitingFor("kaspa"))
        windows.settle("kaspa", setOf("aa"))
        assertEquals(setOf("bb"), windows.waitingFor("kaspa"))
        windows.settle("kaspa", setOf("bb"))
        assertEquals(emptySet<String>(), windows.live(40_000L))
    }

    @Test
    fun `a push with no txid keeps its window until it ends`() {
        val windows = PushedRoomWindows()
        windows.open("kaspa", null, nowMs = 0L, lengthMs = 35_000L)
        assertNull(windows.waitingFor("kaspa"))
        windows.settle("kaspa", emptySet())
        assertEquals(setOf("kaspa"), windows.live(34_000L))
        assertEquals(emptySet<String>(), windows.live(35_000L))
    }

    // Late room rows

    private fun late(
        blockTime: Long,
        marker: Long? = 1_000_000_000L,
        joinedAt: Long = 0L,
        own: Boolean = false,
        viewing: Boolean = false,
        control: Boolean = false,
        service: Boolean = false,
    ) = RoomLateUnread.isLate(blockTime, marker, joinedAt, own, viewing, control, service)

    @Test
    fun `a row up to 10 minutes older than the marker that arrives late is unread`() {
        val marker = 1_000_000_000L
        assertTrue(late(marker))
        assertTrue(late(marker - 60_000L))
        assertFalse(late(marker - RoomLateUnread.WINDOW_MS))
        // newer than the marker counts anyway, not as late
        assertFalse(late(marker + 1))
        assertFalse(late(marker, marker = null))
    }

    @Test
    fun `own rows, open rooms, control rows, machinery rooms and history before joining are not late`() {
        val t = 1_000_000_000L - 60_000L
        assertFalse(late(t, own = true))
        assertFalse(late(t, viewing = true))
        assertFalse(late(t, control = true))
        assertFalse(late(t, service = true))
        assertFalse(late(t, joinedAt = t + 1))
    }

    @Test
    fun `at most 200 late rows are kept per room`() {
        val full = (1..RoomLateUnread.CAP_PER_ROOM).map { "id$it" }.toSet()
        assertEquals(full, RoomLateUnread.added(full, listOf("more")))
        val some = RoomLateUnread.added(setOf("a"), (1..300).map { "id$it" })
        assertEquals(RoomLateUnread.CAP_PER_ROOM, some.size)
        assertTrue("a" in some)
    }

    // Failed 1:1 rows

    private fun row(id: String, body: String, status: String, ts: Long) = MessageEntity(
        id = id, contactId = "kaspa:them", walletAddress = "kaspa:me", type = "comm", direction = "sent",
        plaintextBody = body, encryptedPayload = "", amountSompi = 0L, blockTimestamp = ts, deliveryStatus = status,
    )

    @Test
    fun `a failed row is taken over only by a copy within 5 minutes of it`() {
        val t = 10 * 60 * 60 * 1000L
        val failed = row("pending_a", "ok", "failed", t)
        assertEquals(5 * 60 * 1000L, ChatRepository.PROVISIONAL_OWN_COPY_WINDOW_MS)
        assertEquals(
            ChatRepository.ProvisionalMatch.Exact(failed),
            ChatRepository.matchProvisionalCandidates(listOf(failed), "ok", t + 4 * 60_000L),
        )
        assertEquals(
            ChatRepository.ProvisionalMatch.None,
            ChatRepository.matchProvisionalCandidates(listOf(failed), "ok", t + 6 * 60_000L),
        )
    }

    @Test
    fun `a copy with no time yet is judged as sent now`() {
        val t = 10 * 60 * 60 * 1000L
        val failed = row("pending_a", "ok", "failed", t)
        assertEquals(
            ChatRepository.ProvisionalMatch.Exact(failed),
            ChatRepository.matchProvisionalCandidates(listOf(failed), "ok", 0L, nowMs = t + 60_000L),
        )
        assertEquals(
            ChatRepository.ProvisionalMatch.None,
            ChatRepository.matchProvisionalCandidates(listOf(failed), "ok", 0L, nowMs = t + 60 * 60_000L),
        )
    }
}
