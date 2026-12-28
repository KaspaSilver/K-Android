package com.kachat.app.services

import com.kachat.app.services.tokens.TokenHolding
import com.kachat.app.ui.screens.FeeTier
import com.kachat.app.ui.screens.sendFeeShowsAll
import com.kachat.app.util.KaspaNetwork
import com.kachat.app.viewmodels.emptyUsedIndices
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iPhone 5.6.1's sending and address rules (f4e704f4, 0cfb9cd4, 03fbc59c). */
class Sends561Test {

    // The fee's one line, or all of it

    private fun showsAll(
        alwaysFull: Boolean = false,
        isOpen: Boolean = false,
        networkIsBusy: Boolean = false,
        isCustomFee: Boolean = false,
        isEditingFee: Boolean = false,
        feeTier: FeeTier = FeeTier.NORMAL,
        canEditFee: Boolean = true,
    ) = sendFeeShowsAll(alwaysFull, isOpen, networkIsBusy, isCustomFee, isEditingFee, feeTier, canEditFee)

    @Test
    fun `a normal fee on a quiet network is one line`() = assertFalse(showsAll())

    @Test
    fun `everything else shows all of it, a fee that isn't normal above all`() {
        assertTrue(showsAll(alwaysFull = true))
        assertTrue(showsAll(isOpen = true))
        assertTrue(showsAll(networkIsBusy = true))
        assertTrue(showsAll(isCustomFee = true))
        assertTrue(showsAll(isEditingFee = true))
        assertTrue(showsAll(feeTier = FeeTier.FAST))
        assertTrue(showsAll(feeTier = FeeTier.PRIORITY))
        assertTrue(showsAll(canEditFee = false))
    }

    // Whether the network is busy

    private class Node(vararg answers: Boolean?) {
        val answers = ArrayDeque(answers.toList())
        var asked = 0
        var now = 1_000L
        var network = KaspaNetwork.Type.MAINNET
        val pauses = mutableListOf<Long>()
        var onPause: suspend () -> Unit = {}
        val congestion = NetworkCongestion(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            network = { network },
            nowMs = { now },
            pause = { pauses += it; onPause() },
            readsBusy = { asked += 1; this.answers.removeFirstOrNull() },
        )
    }

    @Test
    fun `busy only when a second look says so too`() = runBlocking {
        val twice = Node(true, true)
        twice.congestion.refresh()
        assertTrue(twice.congestion.isBusy.value)
        assertEquals(listOf(NetworkCongestion.SECOND_LOOK_MS), twice.pauses)

        val once = Node(true, false)
        once.congestion.refresh()
        assertFalse(once.congestion.isBusy.value)

        val lost = Node(true, null)
        lost.congestion.refresh()
        assertFalse(lost.congestion.isBusy.value)
    }

    @Test
    fun `asked at most every 20 seconds, and quiet again at one look`() = runBlocking {
        val node = Node(true, true, false)
        node.congestion.refresh()
        node.now += NetworkCongestion.MIN_GAP_MS
        node.congestion.refresh()
        assertEquals(2, node.asked)
        assertTrue(node.congestion.isBusy.value)
        node.now += 1
        node.congestion.refresh()
        assertEquals(3, node.asked)
        assertFalse(node.congestion.isBusy.value)
    }

    @Test
    fun `no answer is not busy, and the next ask looks again at once`() = runBlocking {
        val node = Node(null, true, true)
        node.congestion.refresh()
        assertFalse(node.congestion.isBusy.value)
        node.congestion.refresh()
        assertTrue(node.congestion.isBusy.value)
    }

    @Test
    fun `another network starts over`() = runBlocking {
        val node = Node(true, true, false)
        node.congestion.refresh()
        node.network = KaspaNetwork.Type.TESTNET
        node.congestion.refresh()
        assertEquals(3, node.asked)
        assertFalse(node.congestion.isBusy.value)
    }

    @Test
    fun `the look goes on when the screen that asked closes`() = runBlocking {
        val node = Node(true, true)
        val between = CompletableDeferred<Unit>()
        node.onPause = { between.await() }
        val screen = launch(Dispatchers.Unconfined) { node.congestion.refresh() }
        screen.cancel()
        screen.join()
        assertFalse(node.congestion.isBusy.value)
        between.complete(Unit)
        // its answer stands: the next ask doesn't start another
        node.congestion.refresh()
        assertTrue(node.congestion.isBusy.value)
        assertEquals(2, node.asked)
    }

    // Whether an address is still fresh

    private class Asked(private vararg val answers: Boolean?) {
        var count = 0
        val list = answers.indices.map { at -> FreshAddressCheck.History(5_000L) { count += 1; answers[at] } }
    }

    private fun used(
        known: Boolean? = null,
        skip: Boolean = false,
        nodeIsEnough: Boolean = false,
        histories: List<FreshAddressCheck.History>,
        holds: Boolean?,
    ): Boolean? = runBlocking {
        FreshAddressCheck.usedState(known, skip, nodeIsEnough, histories, holdsCoins = { holds }, pause = {})
    }

    @Test
    fun `the history is asked again until one answers`() {
        val asked = Asked(null, null, false)
        assertEquals(false, used(histories = asked.list, holds = false))
        assertEquals(3, asked.count)
        val first = Asked(true, false, false)
        assertEquals(true, used(histories = first.list, holds = false))
        assertEquals(1, first.count)
    }

    @Test
    fun `a node saying it holds Kaspa makes it used, whatever the history says`() {
        assertEquals(true, used(histories = Asked(false).list, holds = true))
        assertEquals(true, used(histories = Asked(null, null, null).list, holds = true))
        assertEquals(true, used(known = false, histories = emptyList(), holds = true))
    }

    @Test
    fun `nobody could say is never unused`() {
        assertNull(used(histories = Asked(null, null, null).list, holds = null))
        // an empty node alone is only enough when the caller says so
        assertNull(used(histories = Asked(null, null, null).list, holds = false))
        assertEquals(false, used(nodeIsEnough = true, histories = Asked(null, null, null).list, holds = false))
        assertNull(used(nodeIsEnough = true, histories = Asked(null, null, null).list, holds = null))
        // the history's own answer stands with no node
        assertEquals(false, used(histories = Asked(false).list, holds = null))
    }

    @Test
    fun `used stands for good, unused only for this session`() {
        val asked = Asked(true)
        assertEquals(true, used(known = true, skip = true, histories = asked.list, holds = false))
        assertEquals(false, used(known = false, histories = asked.list, holds = false))
        assertEquals(0, asked.count)
        assertEquals(true, used(known = false, skip = true, histories = asked.list, holds = false))
    }

    @Test
    fun `a server that hangs or fails is no answer`() = runBlocking {
        val hangs = FreshAddressCheck.History(20L) { awaitCancellation() }
        val fails = FreshAddressCheck.History(5_000L) { throw IllegalStateException("refused") }
        val answers = FreshAddressCheck.History(5_000L) { false }
        assertEquals(
            false,
            FreshAddressCheck.usedState(null, false, false, listOf(hangs, fails, answers), holdsCoins = { throw IllegalStateException("no node") }, pause = {}),
        )
    }

    // Manage kUSDT > Hide Empty Used Addresses

    @Test
    fun `only used addresses with nothing on them go, never one a fresh look found holding some`() {
        val chatting = TokenHolding(null, "kaspa:chat", 0, 0)
        val listed = listOf(chatting) + (1..4).map { TokenHolding(it, "kaspa:$it", if (it == 1) 5L else 0L, 0) }
        val hidden = emptyUsedIndices(listed, held = setOf(3)) { it.spendingIndex != 4 }
        assertEquals(setOf(2), hidden)
    }
}
