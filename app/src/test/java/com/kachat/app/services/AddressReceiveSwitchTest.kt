package com.kachat.app.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The per-address Received switch (iOS b2d6775c, owner 2026-11-28): Manage Addresses' ⋮ turns one
 * address's ping off or on, the card's tag says Notifies or Silent, and a silenced address leaves
 * the push registration's watched set.
 */
class AddressReceiveSwitchTest {

    private val a = "kaspa:qqAAAA"
    private val b = "kaspa:qqbbbb"

    @Test
    fun `a spending address rings only with every switch on`() {
        assertTrue(AddressActivityNotifier.ringsOnReceive(featureOn = true, addressSwitchOn = true, isChatting = false, spendingOn = true))
        assertFalse(AddressActivityNotifier.ringsOnReceive(featureOn = true, addressSwitchOn = false, isChatting = false, spendingOn = true))
        assertFalse(AddressActivityNotifier.ringsOnReceive(featureOn = true, addressSwitchOn = true, isChatting = false, spendingOn = false))
        assertFalse(AddressActivityNotifier.ringsOnReceive(featureOn = false, addressSwitchOn = true, isChatting = false, spendingOn = true))
    }

    @Test
    fun `the chatting address ignores the spending switch but not its own`() {
        assertTrue(AddressActivityNotifier.ringsOnReceive(featureOn = true, addressSwitchOn = true, isChatting = true, spendingOn = false))
        assertFalse(AddressActivityNotifier.ringsOnReceive(featureOn = true, addressSwitchOn = false, isChatting = true, spendingOn = true))
        assertFalse(AddressActivityNotifier.ringsOnReceive(featureOn = false, addressSwitchOn = true, isChatting = true, spendingOn = true))
    }

    @Test
    fun `switching off adds the address lowercased and switching on removes it`() {
        val off = AddressActivityNotifier.toggledMuted(emptySet(), a, on = false)
        assertEquals(setOf(a.lowercase()), off)
        assertEquals(emptySet<String>(), AddressActivityNotifier.toggledMuted(off, a, on = true))
        // an unchanged switch leaves the set as it was
        assertEquals(off, AddressActivityNotifier.toggledMuted(off, a.uppercase(), on = false))
        assertEquals(emptySet<String>(), AddressActivityNotifier.toggledMuted(emptySet(), b, on = true))
    }

    @Test
    fun `silenced addresses leave the watched set whatever their case`() {
        val watched = setOf(a, b)
        assertEquals(setOf(b), AddressActivityNotifier.withoutMuted(watched, setOf(a.lowercase())))
        assertEquals(watched, AddressActivityNotifier.withoutMuted(watched, emptySet()))
        assertEquals(emptySet<String>(), AddressActivityNotifier.withoutMuted(watched, setOf(a.lowercase(), b)))
        // a muted address that isn't watched changes nothing
        assertEquals(watched, AddressActivityNotifier.withoutMuted(watched, setOf("kaspa:qqother")))
    }

    @Test
    fun `the switches are kept per wallet under the iPhone key`() {
        assertEquals("kachat_receive_notify_muted_kaspa_qqwallet", AddressActivityNotifier.mutedKey("kaspa:qqwallet"))
    }
}
