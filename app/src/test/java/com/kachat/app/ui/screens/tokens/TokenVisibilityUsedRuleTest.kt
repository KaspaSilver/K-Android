package com.kachat.app.ui.screens.tokens

import com.kachat.app.services.WalletManager
import com.kachat.app.services.WalletService.SpendingAddressEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** kUSDT Address Visibility's Used (iOS 46bde0ad): a stale cached KAS balance doesn't mark a row
 *  Used (K Desktop D2), and a "used" the saved list knew survives the live list landing. */
class TokenVisibilityUsedRuleTest {
    private fun entry(index: Int, address: String, everUsed: Boolean = false, balance: Long = 0, unknown: Boolean = false) =
        SpendingAddressEntry(
            index = index,
            address = address,
            balanceSompi = balance,
            everUsed = everUsed,
            isCurrent = false,
            balanceUnknown = unknown,
        )

    /** As the screen computes it: KAS counts only when known now. */
    private fun knownUsed(e: SpendingAddressEntry): Boolean? = tokenVisibilityKnownUsed(
        units = 0,
        coins = 0,
        everUsed = e.everUsed,
        kasSompi = tokenVisibilityKas(e.balanceSompi, e.balanceUnknown) ?: 0L,
        hasActivity = false,
    )

    @Test
    fun staleCachedKasDoesNotMarkUsed() {
        assertNull(knownUsed(entry(1, "kaspa:a", balance = 500_000_000, unknown = true)))
        assertEquals(true, knownUsed(entry(1, "kaspa:a", balance = 500_000_000, unknown = false)))
    }

    @Test
    fun savedUsedIsKeptWhenLiveListLandsWithout() {
        val saved = mergeTokenVisibilityEntries(emptyMap(), listOf(entry(3, "kaspa:c", everUsed = true)))
        val merged = mergeTokenVisibilityEntries(saved, listOf(entry(3, "kaspa:c", everUsed = false)))
        assertTrue(merged.getValue(3).everUsed)
    }

    @Test
    fun anotherAddressAtTheSlotIsNotInheritedUsed() {
        val saved = mergeTokenVisibilityEntries(emptyMap(), listOf(entry(3, "kaspa:c", everUsed = true)))
        val merged = mergeTokenVisibilityEntries(saved, listOf(entry(3, "kaspa:other")))
        assertFalse(merged.getValue(3).everUsed)
    }

    @Test
    fun slotsMissingFromTheLiveListAreKeptAndQuantumLeftOut() {
        val saved = mergeTokenVisibilityEntries(emptyMap(), listOf(entry(1, "kaspa:a"), entry(2, "kaspa:b")))
        val quantumIndex = WalletManager.QUANTUM_INDEX_BASE + 1
        val merged = mergeTokenVisibilityEntries(saved, listOf(entry(2, "kaspa:b", balance = 1), entry(quantumIndex, "kaspa:q")))
        assertEquals(setOf(1, 2), merged.keys)
        assertEquals(1L, merged.getValue(2).balanceSompi)
    }
}
