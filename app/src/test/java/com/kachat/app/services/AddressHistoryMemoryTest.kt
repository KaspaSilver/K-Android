package com.kachat.app.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 9e6d97bf `AddressHistoryMemory` and `SpendingAddressTransactionHistoryView.loadTransactions`. */
class AddressHistoryMemoryTest {

    private val account = "kaspa:account-a"

    @Test
    fun `holds twelve lists and drops the least recently stored`() {
        val lru = AddressHistoryLru()
        for (i in 0 until 13) lru.store("addr$i", listOf(i), account)
        assertNull(lru.get("addr0", account))
        for (i in 1 until 13) assertEquals(listOf(i), lru.get("addr$i", account))
    }

    @Test
    fun `storing again makes a list the most recent`() {
        val lru = AddressHistoryLru(limit = 3)
        lru.store("a", listOf(1), account)
        lru.store("b", listOf(2), account)
        lru.store("c", listOf(3), account)
        lru.store("a", listOf(10), account)
        lru.store("d", listOf(4), account)
        assertNull(lru.get("b", account))
        assertEquals(listOf(10), lru.get("a", account))
        assertEquals(listOf(3), lru.get("c", account))
        assertEquals(listOf(4), lru.get("d", account))
    }

    @Test
    fun `reading does not refresh a list's place`() {
        val lru = AddressHistoryLru(limit = 2)
        lru.store("a", listOf(1), account)
        lru.store("b", listOf(2), account)
        lru.get("a", account)
        lru.store("c", listOf(3), account)
        assertNull(lru.get("a", account))
    }

    @Test
    fun `another account clears every list`() {
        val lru = AddressHistoryLru()
        lru.store("a", listOf(1), account)
        assertNull(lru.get("a", "kaspa:account-b"))
        // back on the first account: gone, not restored
        assertNull(lru.get("a", account))
    }

    @Test
    fun `no account is an account of its own`() {
        val lru = AddressHistoryLru()
        lru.store("a", listOf(1), null)
        assertEquals(listOf(1), lru.get("a", null))
        assertNull(lru.get("a", account))
    }

    @Test
    fun `addresses and accounts compare case-insensitively`() {
        val lru = AddressHistoryLru()
        lru.store("Kaspa:QAbc", listOf(1), "KASPA:Account-A")
        assertEquals(listOf(1), lru.get("kaspa:qabc", account))
    }

    @Test
    fun `spending and Cold Storage lists are kept apart`() {
        val owner = "kaspa:memory-test-account"
        val address = "kaspa:memory-test-address"
        val spending = listOf(AddressHistoryService.AddressTransaction("tx1", sent = true, amountSompi = 5L, blockTimeMillis = 1L))
        AddressHistoryMemory.storeSpending(spending, address, owner)
        assertEquals(spending, AddressHistoryMemory.spending(address, owner))
        assertNull(AddressHistoryMemory.cold(address, owner))
        val cold = listOf(ColdStorageAddressDiscovery.AddressTransaction("tx2", sent = false, amountSompi = 7L, blockTimeMillis = 2L))
        AddressHistoryMemory.storeCold(cold, address, owner)
        assertEquals(cold, AddressHistoryMemory.cold(address, owner))
        assertEquals(spending, AddressHistoryMemory.spending(address, owner))
    }

    @Test
    fun `nothing shown reads the newest 25 first`() {
        assertTrue(AddressHistoryLoad.readsFirstPage(0))
        assertFalse(AddressHistoryLoad.readsFirstPage(1))
        assertEquals(25, AddressHistoryLoad.FIRST_PAGE)
    }

    @Test
    fun `a short complete first page is the whole history`() {
        assertTrue(AddressHistoryLoad.firstPageIsWhole(complete = true, fetchedCount = 0))
        assertTrue(AddressHistoryLoad.firstPageIsWhole(complete = true, fetchedCount = 24))
        // a full page may have more behind it
        assertFalse(AddressHistoryLoad.firstPageIsWhole(complete = true, fetchedCount = 25))
        // a failed read says nothing about the length
        assertFalse(AddressHistoryLoad.firstPageIsWhole(complete = false, fetchedCount = 0))
    }

    @Test
    fun `a read that failed with nothing keeps what's shown`() {
        assertFalse(AddressHistoryLoad.replacesShown(complete = false, fetchedCount = 0))
        assertTrue(AddressHistoryLoad.replacesShown(complete = false, fetchedCount = 3))
        assertTrue(AddressHistoryLoad.replacesShown(complete = true, fetchedCount = 0))
    }
}
