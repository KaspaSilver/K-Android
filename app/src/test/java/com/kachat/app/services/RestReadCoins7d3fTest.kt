package com.kachat.app.services

import com.kachat.app.models.FeaturedBroadcastChannels
import com.kachat.app.services.kachatnames.KachatNames.Codec
import com.kachat.app.services.kachatnames.KachatNamesService
import com.kachat.app.services.kachatnames.Utxo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.kachat.app.services.kachatnames.Outpoint as NamesOutpoint
import com.kachat.app.services.kachatnames.UtxoEntry as NamesUtxoEntry

/**
 * iOS 7d3fc478, audits 2026-12-07-3 M6 and 2026-12-07-4 M3, L14, L24: a coin read from the REST API is shown, never spent;
 * the machinery rooms list nowhere.
 */
class RestReadCoins7d3fTest {
    private fun coin(i: Int, covenant: String? = null) = UtxoEntry(
        address = "kaspa:qtest",
        outpoint = Outpoint("%064x".format(i), 0),
        utxoEntry = UtxoData(amount = 100_000_000L, scriptPublicKey = ScriptPublicKey("20aa"), blockDaaScore = 10, isCoinbase = false, covenantId = covenant),
    )

    @Test
    fun aNodeReadCoinIsPlainUnlessACovenantBindsIt() {
        assertTrue(coin(1).utxoEntry.isPlainSpendable)
        assertTrue(coin(1, covenant = "").utxoEntry.isPlainSpendable)
        assertFalse(coin(1, covenant = "ab".repeat(32)).utxoEntry.isPlainSpendable)
    }

    @Test
    fun aRestReadCoinIsNeverPlainSpendable() {
        val marked = listOf(coin(1), coin(2)).markedFromRest()
        assertTrue(marked.all { it.utxoEntry.fromRest })
        assertTrue(marked.none { it.utxoEntry.isPlainSpendable })
        // the rest of the coin as it was
        assertEquals(listOf(coin(1), coin(2)).map { it.outpoint }, marked.map { it.outpoint })
        assertEquals(100_000_000L, marked[0].utxoEntry.amount)
    }

    @Test
    fun onlyAnAllRestReadSaysNoNodeAnswered() {
        assertFalse(emptyList<UtxoEntry>().allFromRest())
        assertTrue(listOf(coin(1), coin(2)).markedFromRest().allFromRest())
        assertFalse((listOf(coin(1)).markedFromRest() + coin(2)).allFromRest())
        assertFalse(listOf(coin(1)).allFromRest())
    }

    @Test
    fun noNodeAnsweringFailsWithRetryNotRequeued() {
        // audit 2026-12-08 L13: never re-queued as coins on their way
        assertFalse(ChatPaymentSender.isNoConfirmedInputsError(NO_NODE_ANSWERED))
        assertTrue(com.kachat.app.util.UserFacingError.KNOWN_SENTENCES.containsKey(NO_NODE_ANSWERED))
    }

    @Test
    fun aNameTransactionNeverFundsItselfFromARestReadCoin() {
        val me = KachatNamesService.xonlyKey(ByteArray(32) { 3 })
        val mine = Codec.p2pkScript(me)
        fun u(i: Int, fromRest: Boolean) =
            Utxo(NamesOutpoint(ByteArray(32) { i.toByte() }, 0), NamesUtxoEntry(amount = 1_000, script = mine, blockDaaScore = 10, fromRest = fromRest))
        val picked = KachatNamesService.fundingUtxos(listOf(u(1, false), u(2, true)), me, virtualDaaScore = 10_000)
            .map { it.outpoint.txid[0].toInt() }
        assertEquals(listOf(1), picked)
        // not part of a coin's identity
        assertEquals(u(3, false).entry, u(3, true).entry)
    }

    @Test
    fun everyMachineryRoomIsReservedAndOnlyTheStraysAreLeft() {
        assertTrue(FeaturedBroadcastChannels.isReservedRoom(FeaturedBroadcastChannels.ARENA_CHANNEL))
        assertTrue(FeaturedBroadcastChannels.HIDDEN_INDEXER_ROOMS.all { FeaturedBroadcastChannels.isReservedRoom(it) })
        assertFalse(FeaturedBroadcastChannels.isReservedRoom("kaspa"))
        val joined = listOf("kaspa", FeaturedBroadcastChannels.ARENA_CHANNEL) + FeaturedBroadcastChannels.HIDDEN_INDEXER_ROOMS
        val strays = FeaturedBroadcastChannels.strayMachineryRooms(joined)
        // the arena K joins itself and keeps; the others go
        assertFalse(FeaturedBroadcastChannels.ARENA_CHANNEL in strays)
        assertFalse("kaspa" in strays)
        assertEquals((FeaturedBroadcastChannels.HIDDEN_INDEXER_ROOMS - FeaturedBroadcastChannels.SERVICE_CHANNELS).toSet(), strays.toSet())
    }
}
