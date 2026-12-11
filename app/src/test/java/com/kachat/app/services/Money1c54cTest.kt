package com.kachat.app.services

import com.kachat.app.services.tokens.TradeBackgroundTime
import com.kachat.app.services.tokens.TradeScreenAwake
import com.kachat.app.ui.screens.WebPageDialogs
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Strict parity with iPhone 1c54aa68 on money paths: how a coin read goes round the nodes, a trade's background time
 *  and screen, share suggestions at Log Out, and page dialogs without document-start scripts. */
class Money1c54cTest {

    // MARK: A coin read goes round up to three nodes (iOS `readUtxos`)

    private class Clock(var now: Long = 0L) { fun read() = now }

    @Test fun `the first node to answer is the one kept`() = runBlocking {
        val asked = ArrayList<String>()
        val read = NodeAsks.readFromNodes(listOf("a", "b", "c"), { true }, { 0L }) { node, _ -> asked += node; node }
        assertEquals("a", read)
        assertEquals(listOf("a"), asked)
    }

    @Test fun `a node that fails gives the next its turn and at most three are asked`() = runBlocking {
        val asked = ArrayList<String>()
        val read = NodeAsks.readFromNodes(listOf("a", "b", "c", "d"), { true }, { 0L }) { node, _ ->
            asked += node
            throw java.io.IOException("down")
        }
        assertNull(read)
        assertEquals(listOf("a", "b", "c"), asked)
    }

    @Test fun `a node that times out gives the next its turn`() = runBlocking {
        val read = NodeAsks.readFromNodes(listOf("a", "b"), { true }, { 0L }) { node, _ ->
            if (node == "a") kotlinx.coroutines.withTimeout(1L) { delay(1_000L) }
            node
        }
        assertEquals("b", read)
    }

    @Test fun `the same node listed twice is asked once`() = runBlocking {
        val asked = ArrayList<String>()
        NodeAsks.readFromNodes(listOf("a", "a", "b"), { true }, { 0L }) { node, _ -> asked += node; throw IllegalStateException() }
        assertEquals(listOf("a", "b"), asked)
    }

    @Test fun `each ask gets 15 s or what's left of the 20`() = runBlocking {
        val clock = Clock()
        val limits = ArrayList<Long>()
        NodeAsks.readFromNodes(listOf("a", "b", "c"), { true }, clock::read) { _, timeout ->
            limits += timeout
            clock.now += timeout
            throw java.io.IOException("slow")
        }
        // 15 s, then the 5 s left; nothing for the third
        assertEquals(listOf(15_000L, 5_000L), limits)
    }

    @Test fun `a node not yet connected is skipped with too little time left to dial it`() = runBlocking {
        val clock = Clock()
        val asked = ArrayList<String>()
        val read = NodeAsks.readFromNodes(listOf("a", "far", "near"), { it != "far" }, clock::read) { node, _ ->
            asked += node
            if (node == "a") {
                clock.now += 15_000L
                throw java.io.IOException("slow")
            }
            node
        }
        // 5 s left: the unconnected one isn't dialled, the connected one after it still answers
        assertEquals("near", read)
        assertEquals(listOf("a", "near"), asked)
    }

    @Test fun `no node is asked once a second or less is left`() = runBlocking {
        val clock = Clock()
        val asked = ArrayList<String>()
        NodeAsks.readFromNodes(listOf("a", "b"), { true }, clock::read) { node, _ ->
            asked += node
            clock.now += 19_000L
            throw java.io.IOException("slow")
        }
        assertEquals(listOf("a"), asked)
    }

    @Test fun `no nodes is no answer`() = runBlocking {
        assertNull(NodeAsks.readFromNodes(emptyList(), { true }, { 0L }) { node, _ -> node })
    }

    // MARK: A mempool copy from the first node to answer (iOS `getMempoolEntry`)

    @Test fun `the first node holding it answers even when an earlier one is slower`() = runBlocking {
        val answer = NodeAsks.firstAnswer<List<String>>(listOf(
            { delay(500L); listOf("slow:0") },
            { delay(10L); listOf("fast:1") },
        ))
        assertEquals(listOf("fast:1"), answer)
    }

    @Test fun `a node without it or failing is no answer and none holding it is null`() = runBlocking {
        val answer = NodeAsks.firstAnswer<List<String>>(listOf(
            { null },
            { throw java.io.IOException("down") },
            { delay(20L); listOf("x:0") },
        ))
        assertEquals(listOf("x:0"), answer)
        assertNull(NodeAsks.firstAnswer<List<String>>(listOf({ null }, { throw IllegalStateException() })))
        assertNull(NodeAsks.firstAnswer<List<String>>(emptyList()))
    }

    @Test fun `a copy naming no coins still answers, and offers nothing`() = runBlocking {
        val answer = NodeAsks.firstAnswer<List<String>>(listOf({ emptyList() }, { delay(200L); listOf("late:0") }))
        // as iPhone: the first copy is the answer, and a copy with no inputs records none
        assertEquals(emptyList<String>(), answer)
    }

    // MARK: A trade's background time and screen (iOS `MediaPartsBackgroundTask`, `holdScreenAwake`)

    @Test fun `only the first of a run of holds starts the background time and the last ends it`() {
        assertTrue(TradeBackgroundTime.acquire())
        assertTrue(TradeBackgroundTime.held.value)
        assertFalse(TradeBackgroundTime.acquire())
        assertFalse(TradeBackgroundTime.releaseOne())
        assertTrue(TradeBackgroundTime.isHeld())
        assertTrue(TradeBackgroundTime.releaseOne())
        assertFalse(TradeBackgroundTime.isHeld())
        assertFalse(TradeBackgroundTime.held.value)
        // never below none
        assertTrue(TradeBackgroundTime.releaseOne())
    }

    @Test fun `once the system's time ran out it isn't started again until the trades are over`() {
        assertTrue(TradeBackgroundTime.acquire())
        assertFalse(TradeBackgroundTime.acquire())
        TradeBackgroundTime.noteExpired()
        assertFalse(TradeBackgroundTime.releaseOne())
        // another trade while one still runs: no new time
        assertFalse(TradeBackgroundTime.acquire())
        assertFalse(TradeBackgroundTime.releaseOne())
        assertTrue(TradeBackgroundTime.releaseOne())
        // a new trade after: its own time
        assertTrue(TradeBackgroundTime.acquire())
        assertTrue(TradeBackgroundTime.releaseOne())
    }

    @Test fun `the trade's notice is forgotten with the last hold`() {
        TradeBackgroundTime.summary = "10 kUSDT → 52.3 KAS"
        assertTrue(TradeBackgroundTime.acquire())
        assertEquals("10 kUSDT → 52.3 KAS", TradeBackgroundTime.summary)
        assertTrue(TradeBackgroundTime.releaseOne())
        assertEquals("", TradeBackgroundTime.summary)
    }

    @Test fun `the screen stays on while the trade runs and is let go after`() {
        TradeScreenAwake.hold(true)
        assertTrue(TradeScreenAwake.on.value)
        TradeScreenAwake.hold(false)
        assertFalse(TradeScreenAwake.on.value)
    }

    // MARK: Share suggestions at Log Out and every switch (iOS `forgetShareSuggestions`)

    private val owner = "kaspa:qqtk9u6alm8vz7tp5a425x9cacad7nezhpwmvz890yndpt9f07e0udw59l300"
    private val other = "kaspa:qpzry9x8gf2tvdw0s3jn54khce6mua7lqpzry9x8gf2tvdw0s3jn5qq8v4xe"
    private val chat = "kaspa:qqcontactaddress00000000000000000000000000000000000"

    @Test fun `signed out every share target goes`() {
        val ids = listOf(ShareShortcutsManager.shortcutId(owner, chat), ShareShortcutsManager.shortcutId(other, chat), chat)
        assertEquals(ids, ShareShortcutsManager.idsNotOfAccount(ids, null))
    }

    @Test fun `signed in the other accounts' and the unowned ones go and this account's stay`() {
        val mine = ShareShortcutsManager.shortcutId(owner, chat)
        val theirs = ShareShortcutsManager.shortcutId(other, chat)
        val ids = listOf(mine, theirs, chat, "")
        assertEquals(listOf(theirs, chat), ShareShortcutsManager.idsNotOfAccount(ids, owner))
        // the same account named in another case is still this account
        assertEquals(emptyList<String>(), ShareShortcutsManager.idsNotOfAccount(listOf(ShareShortcutsManager.shortcutId(owner.uppercase(), chat)), owner))
    }

    // MARK: Page dialogs without document-start scripts

    @Test fun `the frames fallback answers as the document-start script does and leaves the main frame alone`() {
        val script = WebPageDialogs.FRAMES_FALLBACK_SCRIPT
        assertTrue(script.contains("confirm:function(){return false;}"))
        assertTrue(script.contains("prompt:function(){return null;}"))
        assertTrue(script.contains("alert:function(){}"))
        assertTrue(script.contains("w===window"))
        assertTrue(script.contains("MutationObserver"))
        assertTrue(script.contains("addEventListener('load'"))
        assertTrue(script.contains("configurable:false"))
        // balanced, so it parses
        assertEquals(script.count { it == '(' }, script.count { it == ')' })
        assertEquals(script.count { it == '{' }, script.count { it == '}' })
    }
}
