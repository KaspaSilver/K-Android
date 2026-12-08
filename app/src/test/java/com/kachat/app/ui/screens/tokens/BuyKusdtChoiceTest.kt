package com.kachat.app.ui.screens.tokens

import com.kachat.app.R
import com.kachat.app.services.tokens.CardBuy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 7dcef32f: Buy kUSDT asks Kaspa or a debit card first; the card purchase in kUSDT-only mode. */
class BuyKusdtChoiceTest {

    @Test
    fun buyKusdtOpensTheChoiceOnlyWhenTheCardIsOffered() {
        assertEquals(SwapStep.BuyKusdtHow, buyKusdtFirstStep(cardOffered = true))
        // testnet: straight to the address that pays with Kaspa, as before
        assertEquals(SwapStep.BuyKusdtFirst, buyKusdtFirstStep(cardOffered = false))
    }

    @Test
    fun theChoiceIsItsOwnScreenWithBack() {
        assertTrue(SwapStep.BuyKusdtHow.canGoBack)
        assertEquals("buyKusdtHow", SwapStep.BuyKusdtHow.key)
    }

    @Test
    fun arrivedLineInKusdtOnlyModeSaysItArrivedOnTheAddress() {
        assertEquals(R.string.buy7dc_arrived_on_address, BuyKaspaStatus.arrivedLine(kusdtOnly = true))
        // Buy Kaspa with Debit Card still offers the swap
        assertEquals(R.string.buykaspa_arrived, BuyKaspaStatus.arrivedLine(kusdtOnly = false))
    }

    private fun buy(stage: CardBuy.Stage, paid: Boolean? = true, kusdtOnly: Boolean? = true) = CardBuy(
        session = "s1",
        address = "kaspa:a1",
        label = "Address #1",
        spendingIndex = 1,
        startedAtMs = 0L,
        stage = stage,
        mintedUnits = if (stage == CardBuy.Stage.ARRIVED) 5_000_000L else null,
        paidSeen = paid,
        kusdtOnly = kusdtOnly,
    )

    /** iOS 46bde0ad, audit 2026-12-01-3 W6: Buy kUSDT never picks up a Buy Kaspa order, whatever
     *  its stage (nor one saved before orders were marked), so it starts its own. */
    @Test
    fun aBuyKaspaOrderIsNeverResumedByBuyKusdt() {
        for (stage in CardBuy.Stage.values()) {
            assertEquals(stage.name, DebitCardBuy.KusdtOnlyOpening.START, DebitCardBuy.kusdtOnlyOpening(buy(stage, kusdtOnly = false)))
            assertEquals(stage.name, DebitCardBuy.KusdtOnlyOpening.START, DebitCardBuy.kusdtOnlyOpening(buy(stage, kusdtOnly = null)))
        }
    }

    /** iOS 46bde0ad, audit 2026-12-01-2 L7: each Buy row shows only an order of its own kind. */
    @Test
    fun eachRowShowsOnlyItsOwnKindOfOrder() {
        val kaspaOrder = buy(CardBuy.Stage.BRIDGING, kusdtOnly = null)
        val kusdtOrder = buy(CardBuy.Stage.BRIDGING, kusdtOnly = true)
        assertTrue(kaspaOrder.isKusdtOnly.not())
        assertTrue(kusdtOrder.isKusdtOnly)
        assertNull(DebitCardBuy.kaspaOrderLine(kusdtOrder))
        assertNull(DebitCardBuy.kusdtOrderLine(kaspaOrder))
        assertNull(DebitCardBuy.kaspaOrderLine(null))
        assertNull(DebitCardBuy.kusdtOrderLine(null))
    }

    @Test
    fun noOrderStartsANewPurchase() {
        assertEquals(DebitCardBuy.KusdtOnlyOpening.START, DebitCardBuy.kusdtOnlyOpening(null))
        // one never paid isn't shown, so a new one starts
        val unpaid = DebitCardBuy.shownOrder(buy(CardBuy.Stage.WAITING_PAYMENT, paid = null))
        assertEquals(DebitCardBuy.KusdtOnlyOpening.START, DebitCardBuy.kusdtOnlyOpening(unpaid))
    }

    @Test
    fun anOrderOnItsWayOrRefundedResumesOnItsPage() {
        for (stage in listOf(CardBuy.Stage.WAITING_PAYMENT, CardBuy.Stage.PAID, CardBuy.Stage.BRIDGING, CardBuy.Stage.SIGN_AGAIN, CardBuy.Stage.REFUNDED)) {
            assertEquals(stage.name, DebitCardBuy.KusdtOnlyOpening.RESUME, DebitCardBuy.kusdtOnlyOpening(buy(stage)))
        }
    }

    @Test
    fun aFinishedOrderIsClearedAndANewOneStarts() {
        // arrived too: Buy kUSDT never goes on to Swap
        for (stage in listOf(CardBuy.Stage.ARRIVED, CardBuy.Stage.REJECTED, CardBuy.Stage.EXPIRED)) {
            assertEquals(stage.name, DebitCardBuy.KusdtOnlyOpening.CLEAR_AND_START, DebitCardBuy.kusdtOnlyOpening(buy(stage)))
        }
        // a refused order shows even unpaid, and is cleared
        val rejected = DebitCardBuy.shownOrder(buy(CardBuy.Stage.REJECTED, paid = null))
        assertEquals(DebitCardBuy.KusdtOnlyOpening.CLEAR_AND_START, DebitCardBuy.kusdtOnlyOpening(rejected))
    }
}
