package com.kachat.app.services

import com.kachat.app.viewmodels.generateRecyclePick
import com.kachat.app.viewmodels.receiveRecyclePick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** iOS 7d3fc478: Receive back on the regular chain, fresh hand-outs checked and recorded. */
class ReceiveTok7d3fTest {
    private val q = WalletManager.QUANTUM_INDEX_BASE

    private fun entry(index: Int, kas: Long = 0L, hidden: Boolean = true) =
        WalletService.SpendingAddressEntry(
            index = index, address = "kaspa:a$index", balanceSompi = kas, everUsed = kas > 0,
            isCurrent = false, hidden = hidden, liveChecked = true,
        )

    @Test
    fun `the quantum floor is the quantum pointer, else the retired one`() {
        // builds 10 and 11's quantum pointer, still the pointer
        assertEquals(q + 4, WalletManager.receiveQuantumFloor(q + 4, null))
        // Receive moved back to a regular slot: the retired one stays the floor (audit 2026-12-08-2 L18)
        assertEquals(q + 4, WalletManager.receiveQuantumFloor(7, q + 4))
        assertEquals(q + 9, WalletManager.receiveQuantumFloor(q + 9, q + 4))
        // never a regular pointer
        assertNull(WalletManager.receiveQuantumFloor(7, null))
        assertNull(WalletManager.receiveQuantumFloor(null, null))
    }

    @Test
    fun `fresh quantum slots go past the retired Receive pointer`() {
        // revealed through #2, the retired pointer at #5: change, requests and Generate start at #6
        assertEquals(q + 6, WalletManager.nextFreshQuantumIndex(2, emptyList(), WalletManager.receiveQuantumFloor(3, q + 5)))
        // a retired pointer behind the chain's end changes nothing
        assertEquals(q + 3, WalletManager.nextFreshQuantumIndex(2, emptyList(), WalletManager.receiveQuantumFloor(3, q + 1)))
        // a regular pointer never moves the quantum chain
        assertEquals(q + 3, WalletManager.nextFreshQuantumIndex(2, emptyList(), WalletManager.receiveQuantumFloor(3, null)))
    }

    @Test
    fun `an address that may hold kUSDT is never recycled`() {
        val entries = listOf(entry(1), entry(2), entry(3))
        // Receive's Rule 2 and Generate pass the kUSDT holders in as taken (audit 2026-12-08 M3, 2026-12-08-5 L34)
        assertEquals(2, receiveRecyclePick(entries, taken = setOf(1)))
        assertEquals(3, generateRecyclePick(entries, quantum = false, primaryIndex = null, inFlight = emptySet(), taken = setOf(1, 2))?.index)
        assertNull(receiveRecyclePick(entries, taken = setOf(1, 2, 3)))
    }
}
