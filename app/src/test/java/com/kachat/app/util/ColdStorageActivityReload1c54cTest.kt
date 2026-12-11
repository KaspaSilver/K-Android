package com.kachat.app.util

import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** Cold Storage reloads on the coin-activity event for its own addresses and on the unfiltered `.ownAddressActivity`
 *  event always (iOS ColdStorageView at 1c54aa68). */
class ColdStorageActivityReload1c54cTest {
    private val listed = listOf("kaspa:qcold1", "kaspa:qcold2")

    @Test
    fun `the unfiltered event always reloads`() = runBlocking {
        val reloads = CoinActivityFilter.coldAccountReloads(emptyFlow(), flowOf(Unit, Unit)) { listed }.toList()
        assertEquals(2, reloads.size)
    }

    @Test
    fun `coin activity reloads only for this account addresses`() = runBlocking {
        val coins = flowOf(setOf("kaspa:qother"), setOf("KASPA:QCOLD2"), emptySet())
        val reloads = CoinActivityFilter.coldAccountReloads(coins, emptyFlow()) { listed }.toList()
        // another's coins: no; one of its own (any case): yes; an event naming nothing: yes
        assertEquals(2, reloads.size)
    }

    @Test
    fun `both events together`() = runBlocking {
        val reloads = CoinActivityFilter.coldAccountReloads(flowOf(setOf("kaspa:qother")), flowOf(Unit)) { listed }.toList()
        assertEquals(1, reloads.size)
    }

    @Test
    fun `nothing listed yet takes any coin activity`() = runBlocking {
        val reloads = CoinActivityFilter.coldAccountReloads(flowOf(setOf("kaspa:qother")), emptyFlow()) { emptyList() }.toList()
        assertEquals(1, reloads.size)
    }
}
