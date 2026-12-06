package com.kachat.app.services.covenants

import com.kachat.app.services.invites.InviteManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Audit 2026-12-05 M2: gifts and invites made before "Set as Chatting Address" stay this account's. */
class CovenantOwnersTest {
    private val now = "kaspa:qnew"
    private val before = "kaspa:qold"

    @Test
    fun `the current address comes first, each earlier one once`() {
        assertEquals(listOf(now, before), CovenantOwners.addresses(now, listOf(before, "KASPA:QOLD", now, "")))
        assertEquals(listOf(now), CovenantOwners.addresses(now, emptyList()))
    }

    @Test
    fun `a gift saved without a giver was made by the address whose store holds it`() {
        val mine = KaspaGiftGiven("a", 1L, 5L, txId = "t1", createdAt = 1L)
        val older = KaspaGiftGiven("b", 2L, 6L, txId = "t2", createdAt = 2L)
        val merged = CovenantOwners.mergeGiven(listOf(now to listOf(mine), before to listOf(older)))
        assertEquals(listOf(mine.copy(giver = now), older.copy(giver = before)), merged)
        // one already named keeps its name, wherever it's kept
        val named = older.copy(giver = before)
        assertEquals(listOf(named), CovenantOwners.mergeGiven(listOf(now to listOf(named))))
    }

    @Test
    fun `the same gift in two stores is listed once, with what each knew`() {
        val here = KaspaGiftGiven("a", 1L, 5L, createdAt = 1L, checks = 1, giver = before)
        val there = KaspaGiftGiven("a", 1L, 5L, txId = "t", createdAt = 1L, isNoted = true)
        val merged = CovenantOwners.mergeGiven(listOf(now to listOf(here), before to listOf(there)))
        assertEquals(listOf(here.copy(txId = "t", isNoted = true)), merged)
    }

    @Test
    fun `what's over is said by the first store that knows`() {
        val merged = CovenantOwners.mergeTexts(listOf(mapOf("a" to "opened:1"), mapOf("a" to "returned:1", "b" to "returned:2")))
        assertEquals(mapOf("a" to "opened:1", "b" to "returned:2"), merged)
    }

    @Test
    fun `invites made from either address are listed once`() {
        val one = InviteManager.Made(coin = "c:0", address = "x", createdAt = 1L)
        val sameSent = InviteManager.Made(coin = "c:0", address = "x", createdAt = 1L, txId = "t")
        val other = InviteManager.Made(coin = "d:1", address = "y", createdAt = 2L, txId = "u")
        assertEquals(listOf(one.copy(txId = "t"), other), CovenantOwners.mergeMade(listOf(listOf(one), listOf(sameSent, other))))
    }

    @Test
    fun `the giver of a gift is found by its address, then its ending`() {
        val old = KaspaGiftGiven("a", 100L, 5L, createdAt = 1L, giver = before)
        val new = KaspaGiftGiven("b", 100L, 5L, createdAt = 2L, giver = now)
        val onlyOld = KaspaGiftGiven("c", 200L, 5L, createdAt = 3L, giver = before)
        val given = listOf(old, new, onlyOld)
        assertEquals(before, CovenantOwners.giverOf(given, 100L, "A", now))
        assertEquals(now, CovenantOwners.giverOf(given, 100L, "b", now))
        // the same ending from two addresses, no address given: the current one's, as before
        assertEquals(now, CovenantOwners.giverOf(given, 100L, null, now))
        assertEquals(before, CovenantOwners.giverOf(given, 200L, null, now))
        // nothing known of it: the current address
        assertEquals(now, CovenantOwners.giverOf(given, 300L, null, now))
    }

    @Test
    fun `the giver is kept, and gifts saved before it read as they were`() {
        val named = KaspaGiftGiven("a", 1L, 5L, txId = "t", createdAt = 10L, giver = before)
        assertEquals(listOf(named), KaspaGiftStorage.decodeGiven(KaspaGiftStorage.encodeGiven(listOf(named))))
        val saved = """[{"address":"b","expiresAt":2,"amountSompi":6,"createdAt":3,"isNoted":false,"checks":0,"isUnsure":false}]"""
        assertNull(KaspaGiftStorage.decodeGiven(saved).single().giver)
    }
}
