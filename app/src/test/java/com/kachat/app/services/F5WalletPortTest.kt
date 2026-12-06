package com.kachat.app.services

import com.kachat.app.util.UtxoMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * iOS f5def5c8 (audit 2026-12-05 and the sister apps' findings), the wallet's part: the bell holds
 * a payment whose senders REST hasn't named and looks deeper when needed; Cold Storage change
 * prefers what the unit reads as change; shown sums never wrap.
 */
class F5WalletPortTest {

    private val native = "0000000000000000000000000000000000000000"
    private val now = 10_000_000_000L
    private val me = "kaspa:me"

    private fun tx(
        id: String,
        blockTime: Long?,
        senders: List<String?>,
        to: String = me,
        payload: String? = null,
    ) = TransactionResponse(
        transactionId = id,
        inputsOrNull = senders.map { TransactionInput("00".repeat(32), 0, it, 1_000L, "") },
        outputs = listOf(TransactionOutput(500L, "20" + "ab".repeat(32) + "ac", to)),
        blockTime = blockTime,
        payload = payload,
        subnetworkId = native,
        isAccepted = true,
    )

    private fun undecided(
        txs: List<TransactionResponse>,
        isChatting: Boolean = false,
        floor: Long = now - 60_000L,
        handled: Set<String> = emptySet(),
        own: Set<String> = emptySet(),
    ) = AddressActivityNotifier.undecidedTransactions(
        txs, me, isChatting, floor, now,
        isHandled = { it in handled },
        isOwn = { named -> named.any { it in own } },
    )

    @Test
    fun `a recent payment with an unnamed sender waits`() {
        val waiting = tx("a", now - 5_000L, listOf(null))
        val named = tx("b", now - 5_000L, listOf("kaspa:someone"))
        assertEquals(setOf("a"), undecided(listOf(waiting, named)))
        assertTrue(AddressActivityNotifier.hasUnresolvedInputs(waiting))
        assertFalse(AddressActivityNotifier.hasUnresolvedInputs(named))
    }

    @Test
    fun `it doesn't wait when a named sender is yours, it's old, handled, or below the floor`() {
        assertEquals(emptySet<String>(), undecided(listOf(tx("a", now - 5_000L, listOf("kaspa:mine", null))), own = setOf("kaspa:mine")))
        assertEquals(emptySet<String>(), undecided(listOf(tx("a", now - 11 * 60_000L, listOf(null))), floor = 0L))
        assertEquals(emptySet<String>(), undecided(listOf(tx("a", now - 5_000L, listOf(null))), handled = setOf("a")))
        assertEquals(emptySet<String>(), undecided(listOf(tx("a", now - 90_000L, listOf(null)))))
        // not to this address
        assertEquals(emptySet<String>(), undecided(listOf(tx("a", now - 5_000L, listOf(null), to = "kaspa:other"))))
        // the chatting address: plain transfers only
        assertEquals(emptySet<String>(), undecided(listOf(tx("a", now - 5_000L, listOf(null), payload = "6b")), isChatting = true))
        assertEquals(setOf("a"), undecided(listOf(tx("a", now - 5_000L, listOf(null))), isChatting = true))
        // no block time yet: it's that new
        assertEquals(setOf("a"), undecided(listOf(tx("a", null, listOf(null)))))
    }

    @Test
    fun `the floor stays below a payment that waits`() {
        val waiting = tx("a", now - 5_000L, listOf(null))
        val later = tx("b", now - 1_000L, listOf("kaspa:someone"))
        val floor = now - 60_000L
        assertEquals(now - 1_000L, AddressActivityNotifier.nextChattingFloor(listOf(waiting, later), floor, now))
        assertEquals(now - 5_001L, AddressActivityNotifier.nextChattingFloor(listOf(waiting, later), floor, now, setOf("a")))
        // one with no block time is held as now: the floor never passes it
        val unknown = tx("c", null, listOf(null))
        assertEquals(now - 1_000L, AddressActivityNotifier.nextChattingFloor(listOf(unknown, later), floor, now, setOf("c")))
        assertEquals(floor, AddressActivityNotifier.nextChattingFloor(listOf(unknown), floor, now, setOf("c")))
    }

    @Test
    fun `a balance drop's first look only sets the floor`() {
        assertTrue(AddressActivityNotifier.isFirstLookOnly(storedFloor = null, isChatting = false, rings = true, fell = true))
        assertFalse(AddressActivityNotifier.isFirstLookOnly(storedFloor = null, isChatting = false, rings = true, fell = false))
        assertFalse(AddressActivityNotifier.isFirstLookOnly(storedFloor = now, isChatting = false, rings = true, fell = true))
    }

    @Test
    fun `another address looks deeper when its newest three are all new`() {
        val floor = now - 60_000L
        val three = listOf(tx("a", now - 3_000L, listOf("x")), tx("b", now - 2_000L, listOf("x")), tx("c", now - 1_000L, listOf("x")))
        assertTrue(AddressActivityNotifier.needsDeeperLook(three, isChatting = false, knownFloor = floor))
        assertFalse(AddressActivityNotifier.needsDeeperLook(three, isChatting = true, knownFloor = floor))
        assertFalse(AddressActivityNotifier.needsDeeperLook(three, isChatting = false, knownFloor = 0L))
        assertFalse(AddressActivityNotifier.needsDeeperLook(three.take(2), isChatting = false, knownFloor = floor))
        val oneOld = three.take(2) + tx("d", floor - 1L, listOf("x"))
        assertFalse(AddressActivityNotifier.needsDeeperLook(oneOld, isChatting = false, knownFloor = floor))
    }

    @Test
    fun `Cold Storage change prefers what the unit reads as change, unnumbered last`() {
        fun q(chain: Int, unitIndex: Long?) = ColdStorageManager.ColdQuantumAddress(address = "kaspa:p", unitIndex = unitIndex, chain = chain)
        val change = ColdStorageManager.ColdQuantumAddress.CHAIN_CHANGE
        val receive = ColdStorageManager.ColdQuantumAddress.CHAIN_RECEIVE
        assertEquals(0, ColdStorageSendEngine.quantumChangeRank(q(change, 3L)))
        assertEquals(1, ColdStorageSendEngine.quantumChangeRank(q(change, 9L)))
        assertEquals(2, ColdStorageSendEngine.quantumChangeRank(q(receive, 0L)))
        assertEquals(3, ColdStorageSendEngine.quantumChangeRank(q(change, null)))
        assertEquals(3, ColdStorageSendEngine.quantumChangeRank(q(receive, null)))
    }

    @Test
    fun `shown sums stop at the top instead of wrapping`() {
        assertEquals(5L, UtxoMath.addingSaturated(2L, 3L))
        assertEquals(Long.MAX_VALUE, UtxoMath.addingSaturated(Long.MAX_VALUE - 1L, 5L))
        assertEquals(Long.MAX_VALUE, UtxoMath.addingSaturated(-1L, 5L))
        assertEquals(Long.MAX_VALUE, UtxoMath.saturatedTotal(listOf(Long.MAX_VALUE, Long.MAX_VALUE)))
        assertEquals(6L, UtxoMath.saturatedTotal(listOf(1L, 2L, 3L)))
    }
}
