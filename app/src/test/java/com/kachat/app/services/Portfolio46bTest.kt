package com.kachat.app.services

import com.kachat.app.models.SwapTransaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 46bde0ad (audit 2026-12-01-2 M9, M11; 2026-12-01-3 W2) and 5213b7a2 (the last portfolio
 *  can be deleted; an empty saved list is never seeded again). */
class Portfolio46bTest {

    private fun swap(id: String, kasSendTxId: String? = null, trestly: Boolean = false) = SwapTransaction(
        id = id,
        fromTicker = "kas", fromNetwork = "kas", toTicker = "usdt", toNetwork = "trx",
        fromAmount = "100", toAmount = "5",
        payinAddress = "", payoutAddress = "",
        status = "finished", createdAtMillis = 0L,
        kasSendTxId = kasSendTxId,
        provider = if (trestly) SwapTransaction.TRESTLY else null,
    )

    // 5213b7a2: seeding

    @Test
    fun seedsOnlyAWalletThatNeverHadAList() {
        assertTrue(PortfolioManager.shouldSeed(existingCount = 0, hasSavedList = false))
        // every portfolio deleted: stays empty until the person makes one
        assertFalse(PortfolioManager.shouldSeed(existingCount = 0, hasSavedList = true))
        assertFalse(PortfolioManager.shouldSeed(existingCount = 1, hasSavedList = false))
        assertFalse(PortfolioManager.shouldSeed(existingCount = 2, hasSavedList = true))
    }

    // M9: the default name

    @Test
    fun defaultNameFillsTheTranslatedFormatInWesternDigits() {
        assertEquals("Portfolio 1", PortfolioManager.formatDefaultName("Portfolio %1\$d", 1))
        assertEquals("Placements 3", PortfolioManager.formatDefaultName("Placements %1\$d", 3))
        assertEquals("ポートフォリオ 2", PortfolioManager.formatDefaultName("ポートフォリオ %1\$d", 2))
    }

    @Test
    fun aBrokenFormatFallsBackToEnglish() {
        assertEquals("Portfolio 4", PortfolioManager.formatDefaultName("Portfolio %1\$s %2\$d", 4))
    }

    // W2: Import Address skips the Kaspa txids of swaps the portfolio already holds, through
    // SwapService's pure check (the same one Add to Portfolio and Buy/Sell History use)

    @Test
    fun importAddressSkipsTheKaspaTxOfASwapAlreadyHeld() {
        val history = listOf(swap("cn1", kasSendTxId = "dep"), swap("tx9", trestly = true), swap("cn3", kasSendTxId = "dep3"))
        val held = SwapService.kaspaTxIdsHeldAsSwaps(setOf("changenow:cn1", "changenow:tx9", "plain"), history)
        assertEquals(setOf("dep", "tx9"), held)
        assertEquals(emptySet<String>(), SwapService.kaspaTxIdsHeldAsSwaps(emptySet(), history))
    }

    // M11: Add to Portfolio's duplicate keys

    @Test
    fun duplicateKeysOwnFirstWithoutBlanksOrRepeats() {
        val plain = PortfolioSwapKeys.duplicateKeys("dep", emptyList(), isSwap = false, txId = "dep") {
            listOf("changenow:dep", "changenow:cn1")
        }
        assertEquals(listOf("dep", "changenow:dep", "changenow:cn1"), plain)
        var asked = false
        val ofSwap = PortfolioSwapKeys.duplicateKeys("changenow:cn1", listOf("dep", "", "dep"), isSwap = true, txId = "cn1") {
            asked = true; emptyList()
        }
        assertEquals(listOf("changenow:cn1", "dep"), ofSwap)
        assertFalse(asked)
    }
}
