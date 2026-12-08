package com.kachat.app.services.covenants

import com.kachat.app.services.NodeAnswerWatch
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 7d3fc478, audit 2026-12-08-2 L22, L23: a coin read only the REST API answered is no node's answer. */
class NodeAnswer7d3fChat2Test {
    private val script = CovenantFixtures.bytes(7, 35)
    private val nodeCoin = CovenantFixtures.coin(CovenantFixtures.txId(1), 0, CovenantFixtures.KAS, script)
    private val restCoin = nodeCoin.copy(utxoEntry = nodeCoin.utxoEntry.copy(fromRest = true))

    @After
    fun tearDown() = NodeAnswerWatch.reset()

    @Test
    fun unreadPotIsNoNodeAnswer() {
        assertFalse(GiftRequestAsker.nodeAnswered(null))
    }

    @Test
    fun restOnlyReadIsNoNodeAnswer() {
        assertFalse(GiftRequestAsker.nodeAnswered(listOf(restCoin, restCoin)))
    }

    @Test
    fun nodeReadAnswersEmptyOrNot() {
        assertTrue(GiftRequestAsker.nodeAnswered(emptyList()))
        assertTrue(GiftRequestAsker.nodeAnswered(listOf(nodeCoin)))
        assertTrue(GiftRequestAsker.nodeAnswered(listOf(restCoin, nodeCoin)))
    }

    @Test
    fun watchFollowsTheLastRead() {
        assertFalse(NodeAnswerWatch.noNode.value)
        NodeAnswerWatch.noted(nodeAnswered = false)
        assertTrue(NodeAnswerWatch.noNode.value)
        NodeAnswerWatch.noted(nodeAnswered = false)
        assertTrue(NodeAnswerWatch.noNode.value)
        NodeAnswerWatch.noted(nodeAnswered = true)
        assertFalse(NodeAnswerWatch.noNode.value)
    }
}
