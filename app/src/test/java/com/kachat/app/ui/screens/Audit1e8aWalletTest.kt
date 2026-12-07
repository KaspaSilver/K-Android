package com.kachat.app.ui.screens

import com.kachat.app.services.covenants.KaspaGiftException
import com.kachat.app.services.covenants.KaspaGiftManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/** iOS 1e8a5e22, audit 2026-12-06: the wallet and sends items with pure logic. */
class Audit1e8aWalletTest {

    /** A gift draft stand-in: its address is "a<slot>". */
    private fun pick(used: Map<String, Boolean?>, lastSlot: Long = Long.MAX_VALUE, asked: MutableList<String> = mutableListOf()): Long =
        runBlocking {
            KaspaGiftManager.pickWithoutHistory(
                first = 0L,
                addressOf = { "a$it" },
                slotOf = { it },
                usedState = { address -> asked += address; used[address] },
                next = { skipped -> ((skipped.maxOrNull() ?: -1L) + 1L).takeIf { it <= lastSlot } },
                pause = {},
            )
        }

    private fun failureOf(block: () -> Unit): KaspaGiftManager.Failure? = try {
        block()
        null
    } catch (e: KaspaGiftException) {
        e.failure
    }

    @Test
    fun `a gift goes to the first address with no history (L13)`() {
        assertEquals(0L, pick(mapOf("a0" to false)))
        assertEquals(2L, pick(mapOf("a0" to true, "a1" to true, "a2" to false)))
    }

    @Test
    fun `the fifth draft is checked too, and used it stops the send (L13)`() {
        val all: Map<String, Boolean?> = (0L..4L).associate { "a$it" to true }
        assertEquals(4L, pick(all + ("a4" to false)))
        assertEquals(KaspaGiftManager.Failure.NO_ADDRESS, failureOf { pick(all) })
        // no other slot to make
        assertEquals(KaspaGiftManager.Failure.NO_ADDRESS, failureOf { pick(mapOf("a0" to true), lastSlot = 0L) })
    }

    @Test
    fun `a read that fails is asked again, never taken as unused (L13)`() {
        val asked = mutableListOf<String>()
        assertEquals(KaspaGiftManager.Failure.NETWORK, failureOf { pick(mapOf("a0" to null), asked = asked) })
        assertEquals(listOf("a0", "a0"), asked)
        if (failureOf { pick(mapOf("a0" to false)) } != null) fail("an unused address sends")
    }

    @Test
    fun `a name that is only their address is no name to save (L17)`() {
        val address = "kaspa:qabc"
        assertEquals("", userInfoComparableName(" KASPA:QABC ", address))
        assertEquals("", userInfoComparableName("", address))
        assertEquals("Bob", userInfoComparableName(" Bob ", address))
        // focusing clears an address-only name: no change, so no Save
        assertEquals(userInfoComparableName(address, address), userInfoComparableName("", address))
    }
}
