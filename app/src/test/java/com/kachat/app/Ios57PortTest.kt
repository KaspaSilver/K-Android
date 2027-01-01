package com.kachat.app

import com.kachat.app.models.MessageEditEntity
import com.kachat.app.models.KaPostDraft
import com.kachat.app.repository.ChatRepository
import com.kachat.app.services.AccountKind
import com.kachat.app.services.AddressActivityNotifier
import com.kachat.app.services.AskedAddresses
import com.kachat.app.services.OutgoingEdits
import com.kachat.app.services.ScanPastFloor
import com.kachat.app.services.WalletOnly
import com.kachat.app.services.wordsOnly
import com.kachat.app.ui.AppTab
import com.kachat.app.ui.screens.KaPostComposerThread
import com.kachat.app.ui.screens.KaPostTextCuts
import com.kachat.app.util.UtxoMath
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 5.7 (6a7f2fe9 to 712ac6ae): account kinds, threads being written, failed edits, scans and waiting payments. */
class Ios57PortTest {

    // MARK: account kinds

    @Test
    fun `an account is All Features unless it's on a list, wallet only first`() {
        val names = setOf("kaspa:a", "kaspatest:a")
        assertEquals(AccountKind.SOCIAL, AccountKind.kindOf(names, walletOnly = setOf("kaspa:b"), chatOnly = emptySet()))
        assertEquals(AccountKind.CHAT_ONLY, AccountKind.kindOf(names, walletOnly = emptySet(), chatOnly = setOf("kaspatest:a")))
        assertEquals(AccountKind.WALLET_ONLY, AccountKind.kindOf(names, walletOnly = setOf("kaspa:a"), chatOnly = setOf("kaspa:a")))
    }

    @Test
    fun `a chat-only account has its chats, names, contacts, Settings and Profile`() {
        assertEquals(listOf(AppTab.KACHAT_NAMES, AppTab.ADDRESS_BOOK, AppTab.CHATS, AppTab.SETTINGS, AppTab.PROFILE), AppTab.CHAT_ONLY_DOCK)
        val kind = AccountKind.CHAT_ONLY
        for (tab in AppTab.CHAT_ONLY_DOCK + AppTab.EXPLORER) assertEquals(tab, tab.onAccount(kind))
        for (tab in listOf(
            AppTab.WALLET, AppTab.PORTFOLIO, AppTab.COLD_STORAGE, AppTab.COVENANTS, AppTab.KAPOSTS, AppTab.HUB,
            AppTab.GAMES, AppTab.APPS, AppTab.KASSHI, AppTab.TRESTLY,
        )) assertNull(tab.key, tab.onAccount(kind))
        assertEquals(AppTab.CHATS, AppTab.NOTIFICATIONS.onAccount(kind))
        for (tab in AppTab.entries) assertEquals(tab, tab.onAccount(AccountKind.SOCIAL))
    }

    @Test
    fun `a chat-only account never reads of a place it doesn't have`() {
        assertEquals(R.string.s57_find_gift_profile, WalletOnly.wordFor(AccountKind.CHAT_ONLY, R.string.a7db734_find_gift_again))
        assertEquals(R.string.chatting_address, WalletOnly.wordFor(AccountKind.CHAT_ONLY, R.string.chatting_address))
        assertEquals(R.string.wo56_main_address, WalletOnly.wordFor(AccountKind.WALLET_ONLY, R.string.chatting_address))
        assertEquals(R.string.a7db734_find_gift_again, WalletOnly.wordFor(AccountKind.SOCIAL, R.string.a7db734_find_gift_again))
    }

    // MARK: a thread being written

    @Test
    fun `a post of the thread comes back into the editor and the editor's takes its place`() {
        val thread = KaPostComposerThread().stack("one").stack("two")
        assertEquals(KaPostComposerThread(listOf("one", "two")), thread)
        val (back, text) = thread.bringBack(0, "three")!!
        assertEquals("one", text)
        assertEquals(KaPostComposerThread(listOf("two", "three"), 0), back)
        assertEquals(listOf("one!", "two", "three"), back.all("one!"))
        assertEquals(listOf(2, 3), listOf(back.number(0), back.number(1)))
        // and on to one after it
        val (next, second) = back.bringBack(1, "one!")!!
        assertEquals("three", second)
        assertEquals(KaPostComposerThread(listOf("one!", "two")), next)
        assertEquals(listOf("one!", "two", "three"), next.all(second))
        assertNull(thread.bringBack(2, ""))
    }

    @Test
    fun `an empty editor leaves nothing behind in the thread`() {
        val (back, text) = KaPostComposerThread(listOf("one", "two")).bringBack(1, "")!!
        assertEquals("two", text)
        assertEquals(KaPostComposerThread(listOf("one")), back)
        assertEquals(listOf("one"), back.all(""))
    }

    @Test
    fun `a post taken out keeps the editor where it was`() {
        val thread = KaPostComposerThread(listOf("one", "three", "four"), 1)
        assertEquals(KaPostComposerThread(listOf("three", "four"), 0), thread.remove(0))
        assertEquals(KaPostComposerThread(listOf("one", "four"), 1), thread.remove(1))
        // the last one after it gone: it's at the end again
        assertEquals(KaPostComposerThread(listOf("one")), KaPostComposerThread(listOf("one", "three"), 1).remove(1))
        assertEquals(thread, thread.remove(9))
        // stacked from the middle, the next is written at the end
        assertEquals(KaPostComposerThread(listOf("one", "two", "three", "four")), thread.stack("two"))
    }

    // MARK: a post's text

    @Test
    fun `names lose their ending and every place after one moves with it`() {
        val text = "hi @ann.kachat and @bob.KACHAT!"
        val ann = 3..13
        val bob = 19..29
        assertEquals("@ann.kachat", text.substring(ann))
        assertEquals("@bob.KACHAT", text.substring(bob))
        val cuts = KaPostTextCuts.of(text, listOf(ann, bob))
        assertEquals("hi @ann and @bob!", cuts.text)
        for (i in text.indices) {
            val isCut = i in 7..13 || i in 23..29
            if (!isCut) assertEquals("at $i", text[i], cuts.text[cuts.at(i)])
        }
        assertEquals(7, cuts.at(10))
        assertEquals(cuts.text.length, cuts.at(text.length))
        assertEquals("nothing to cut", 5, KaPostTextCuts.of(text, emptyList()).at(5))
    }

    @Test
    fun `a style is drawn around what's blocked`() {
        val blocked = listOf(2..4, 8..9)
        assertEquals(listOf(0..1, 5..7, 10..12), KaPostTextCuts.outside(blocked, 0..12))
        assertEquals(listOf(5..6), KaPostTextCuts.outside(blocked, 3..6))
        assertEquals(emptyList<IntRange>(), KaPostTextCuts.outside(blocked, 2..4))
        assertEquals(listOf(10..11), KaPostTextCuts.outside(blocked, 10..11))
        assertEquals(emptyList<IntRange>(), KaPostTextCuts.outside(blocked, IntRange.EMPTY))
    }

    // MARK: edits that never left

    private fun edit(text: String, status: String = "sent") =
        MessageEditEntity(targetTxId = "m", walletAddress = "w", editorAddress = "w", text = text, blockTimestamp = 1L, deliveryStatus = status)

    @Test
    fun `a failed edit goes back to what the message read, and its text waits for Retry`() {
        val edits = OutgoingEdits()
        val first = edit("first")
        edits.begin("m", 10L, first)
        edits.begin("m", 20L, edit("second", "pending"))
        assertNull("a later one is on its way", edits.neverLeft("m", "second", 10L))
        assertEquals(first, edits.neverLeft("m", "third", 20L)!!.edit)
        assertEquals("third", edits.failedText("m"))
        // trying again takes the mark off
        edits.begin("m", 30L, first)
        assertNull(edits.failedText("m"))
        edits.went(edit("third"), 30L)
        assertTrue(edits.state.value.goingOut.isEmpty())
    }

    @Test
    fun `a try that went is what a later one goes back to`() {
        val edits = OutgoingEdits()
        edits.begin("m", 10L, null)
        edits.begin("m", 20L, edit("a", "pending"))
        edits.went(edit("a"), 10L)
        assertEquals("a", edits.neverLeft("m", "b", 20L)!!.edit!!.text)
        // never edited before: back to the message itself
        edits.begin("n", 10L, null)
        val before = edits.neverLeft("n", "x", 10L)
        assertNotNull(before)
        assertNull(before!!.edit)
        edits.clear()
        assertNull(edits.failedText("n"))
    }

    @Test
    fun `a stored edit cut off on its way is Not confirmed`() {
        val none = OutgoingEdits.State()
        assertNull(OutgoingEdits.asRead(edit("a", "failed"), none))
        assertEquals("sent", OutgoingEdits.asRead(edit("a"), none)!!.deliveryStatus)
        assertEquals("warning", OutgoingEdits.asRead(edit("a", "pending"), none)!!.deliveryStatus)
        assertEquals("pending", OutgoingEdits.asRead(edit("a", "pending"), OutgoingEdits.State(goingOut = mapOf("m" to 1L)))!!.deliveryStatus)
        assertEquals("failed", OutgoingEdits.rowStatus(edit("a", "warning"), "b"))
        assertEquals("warning", OutgoingEdits.rowStatus(edit("a", "warning"), null))
        assertNull(OutgoingEdits.rowStatus(edit("a"), null))
    }

    // MARK: looking for addresses

    private fun window(range: IntRange) = range.map { it to "a$it" }

    private fun scan(used: Set<Int>, max: Int, fails: Boolean = false) = runBlocking {
        ScanPastFloor.goOn(
            window(0..9), AskedAddresses.EverUsed(used.filter { it < 10 }.map { "a$it" }.toSet(), false), gapLimit = 5, step = 10, max = max,
            derive = { indexes -> indexes.map { it to "a$it" } },
            ask = { asked -> if (fails) null else AskedAddresses.EverUsed(asked.filter { it.drop(1).toInt() in used }.toSet(), false) },
        )
    }

    @Test
    fun `a scan goes on while the last addresses are used`() {
        val quiet = scan(setOf(1, 2), max = 100)
        assertEquals(10, quiet.window.size)
        assertFalse(quiet.stoppedEarly)
        val busy = scan(setOf(8, 12, 17), max = 100)
        assertEquals("a17 is within the last five of the second part", 30, busy.window.size)
        assertEquals(setOf("a8", "a12", "a17"), busy.activity.used)
        assertFalse(busy.stoppedEarly)
    }

    @Test
    fun `a scan that couldn't finish says so`() {
        assertTrue(scan(setOf(8), max = 100, fails = true).stoppedEarly)
        assertTrue("the end came before the gap", scan(setOf(8, 18), max = 20).stoppedEarly)
        assertFalse(scan(setOf(8), max = 20).stoppedEarly)
    }

    // MARK: payments and times a server gave

    @Test
    fun `a payment that isn't accepted is waited for a day`() {
        val now = 1_800_000_000_000L
        assertTrue(ChatRepository.mayStillLand(now - 3_600_000L, now))
        assertTrue("no time yet", ChatRepository.mayStillLand(null, now))
        assertFalse(ChatRepository.mayStillLand(now - 25 * 3_600_000L, now))
        assertEquals(listOf(20_000L, 40_000L, 80_000L, 160_000L, 300_000L, 300_000L), (0..5).map(ChatRepository::waitingLookDelayMs))
        assertEquals(300_000L, ChatRepository.waitingLookDelayMs(1_000))
    }

    @Test
    fun `a time over a day ahead is no time`() {
        val now = 1_800_000_000_000L
        assertTrue(AddressActivityNotifier.isPlausibleTime(null, now))
        assertTrue(AddressActivityNotifier.isPlausibleTime(now + 3_600_000L, now))
        assertFalse(AddressActivityNotifier.isPlausibleTime(now + 90_000_000L, now))
        assertNull(AddressActivityNotifier.floorValue(0L, now))
        assertNull(AddressActivityNotifier.floorValue(Long.MAX_VALUE, now))
        assertEquals(now, AddressActivityNotifier.floorValue(now, now))
        assertTrue(UtxoMath.isPlausibleDaaScore(300_000_000L))
        assertFalse(UtxoMath.isPlausibleDaaScore(-1L))
        assertFalse(UtxoMath.isPlausibleDaaScore(Long.MAX_VALUE))
    }

    // MARK: poll votes and translations (iOS 712ac6ae)

    private fun poll(counts: List<Int>, myVote: Int? = null) =
        KaPostDraft.KaPostPoll(options = listOf("a", "b", "c"), counts = counts, closesAtMs = Long.MAX_VALUE, myVote = myVote)

    @Test
    fun `a poll vote counts once and moves an earlier one`() {
        val voted = poll(listOf(2, 0, 0)).votedFor(1)
        assertEquals(listOf(2, 1, 0), voted.counts)
        assertEquals(1, voted.myVote)
        assertEquals("already in what the feed brought", voted, voted.votedFor(1))
        assertEquals(listOf(2, 0, 1), voted.votedFor(2).counts)
    }

    @Test
    fun `a poll's numbers from the server are never trusted to be in range`() {
        assertEquals(listOf(0, 1), poll(listOf(0, 0), myVote = 0).votedFor(1).counts)
        assertEquals(listOf(1), poll(listOf(0), myVote = 9).votedFor(0).counts)
        val outside = poll(listOf(4), myVote = 0).votedFor(2)
        assertEquals(listOf(3), outside.counts)
        assertEquals(2, outside.myVote)
        assertEquals(listOf(KaPostDraft.KaPostPoll.MAX_COUNT), poll(listOf(Int.MAX_VALUE)).votedFor(0).counts)
    }

    @Test
    fun `a translation with the same words is none`() {
        assertEquals(wordsOnly("Carpe diem \uD83C\uDF1E, quam minimum!"), wordsOnly("carpe diem quam  minimum"))
        assertEquals("a letter with its accent apart", wordsOnly("caf\u00E9"), wordsOnly("Cafe\u0301"))
        assertEquals("1 heart, drawn as an emoji", wordsOnly("1"), wordsOnly("1 \u2764\uFE0F"))
        assertNotEquals(wordsOnly("bom dia"), wordsOnly("good morning"))
        assertNotEquals("an accent is part of its word", wordsOnly("\u0915\u093F"), wordsOnly("\u0915\u0940"))
    }
}
