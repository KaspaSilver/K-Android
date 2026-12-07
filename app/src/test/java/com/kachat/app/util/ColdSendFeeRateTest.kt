package com.kachat.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cold Storage sends are priced at their own per-gram rate, so the Review's fee is what's charged (iOS bf7867f7,
 *  audit 2026-12-07 H1). */
class ColdSendFeeRateTest {
    @Test
    fun `the tier multiplies the base rate, a custom rate never goes under it`() {
        assertEquals(1L, ColdSendFeeModel.chosenFeeRate(1L, 1L, null))
        assertEquals(2L, ColdSendFeeModel.chosenFeeRate(1L, 2L, null))
        assertEquals(15L, ColdSendFeeModel.chosenFeeRate(3L, 5L, null))
        // a custom fee replaces the tier, floored at the base
        assertEquals(7L, ColdSendFeeModel.chosenFeeRate(3L, 5L, 7L))
        assertEquals(3L, ColdSendFeeModel.chosenFeeRate(3L, 5L, 1L))
    }

    @Test
    fun `a typed fee becomes a rate over the mass it was typed for`() {
        // 0.1 KAS typed on a 2,000-gram send: 5,000 sompi a gram
        assertEquals(5_000L, ColdSendFeeModel.customFeeRate(10_000_000L, 2_000L, 1L))
        // rounded up, so the Review never shows less than typed
        assertEquals(2L, ColdSendFeeModel.customFeeRate(2_001L, 2_000L, 1L))
        // under the network's minimum: raised to it
        assertEquals(1L, ColdSendFeeModel.customFeeRate(0L, 2_000L, 1L))
        // a mass of nothing yet is one gram
        assertEquals(500L, ColdSendFeeModel.customFeeRate(500L, 0L, 1L))
    }

    @Test
    fun `the fee on many coins is the rate times their mass, never the preview's fee per one coin`() {
        val oneInput = KaspaMass.calculateMass(numInputs = 1, outputScriptLens = listOf(34, 34), payloadSize = 0)
        val manyInputs = KaspaMass.calculateMass(numInputs = 32, outputScriptLens = listOf(34, 34), payloadSize = 0)
        // a real rate: the network never charges under 100 sompi a gram (KaspaMass.calculateFee floors it there)
        val rate = ColdSendFeeModel.chosenFeeRate(KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM, 5L, null)
        val previewFee = KaspaMass.calculateFee(manyInputs, rate)
        // the preview's mass read back is the transaction's own, not the 1-input reference
        assertEquals(manyInputs, ColdSendFeeModel.previewMass(previewFee, rate))
        assertTrue(manyInputs > oneInput)
        // and the next preview at the same rate costs the same: it doesn't feed on the last one
        assertEquals(previewFee, KaspaMass.calculateFee(ColdSendFeeModel.previewMass(previewFee, rate)!!, rate))
        assertNull(ColdSendFeeModel.previewMass(0L, rate))
        assertNull(ColdSendFeeModel.previewMass(10L, 0L))
    }
}
