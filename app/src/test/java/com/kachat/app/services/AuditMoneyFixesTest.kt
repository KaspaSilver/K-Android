package com.kachat.app.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The money fixes of iOS d88891ea (audit 2026-11-27): Kasshi's sheetless sign-in only for its own
 * challenge (M2), a lost send held (M3), the card-buy poll loop's token and week cap (M4), the
 * permit capped at the order (L2), and Swap's deposit end states (M1, L18).
 */
class AuditMoneyFixesTest {

    private val address = "kaspa:qpk4m2abcdefghijklmnopqrstuvwxyz0123456789abcdefghijklmno"
    private val now = 1_800_000_000_000L

    private fun challenge(
        address: String = this.address,
        timestamp: Long = now,
        nonce: String = "9f2c4a7e1b3d5f60",
        head: String = "Sign this message to authenticate with KasShi.",
    ) = "$head\n\nAddress: $address\nTimestamp: $timestamp\nNonce: $nonce"

    // M2: the challenge shape

    @Test
    fun `Kasshi's own fresh challenge for the connected address is the sign-in`() {
        assertTrue(KaChatSiteWallet.isKasshiSignInChallenge(challenge(), address, now))
        // the address in another case, CRLF line ends, a timestamp a few minutes off
        assertTrue(KaChatSiteWallet.isKasshiSignInChallenge(challenge(address.uppercase()), address, now))
        assertTrue(KaChatSiteWallet.isKasshiSignInChallenge(challenge().replace("\n", "\r\n"), address, now))
        assertTrue(KaChatSiteWallet.isKasshiSignInChallenge(challenge(timestamp = now - 599_999L), address, now))
        assertTrue(KaChatSiteWallet.isKasshiSignInChallenge(challenge(nonce = "ABCDEF12"), address, now))
    }

    @Test
    fun `any other text gets the Sign sheet`() {
        val check = { text: String -> KaChatSiteWallet.isKasshiSignInChallenge(text, address, now) }
        // another site's login, another address, an old or future timestamp
        assertFalse(check("Welcome to OtherSite! Sign to log in.\nNonce: 1234abcd"))
        assertFalse(check(challenge(head = "Sign this message to authenticate with OtherSite.")))
        assertFalse(check(challenge(address = "kaspa:qqother")))
        assertFalse(check(challenge(timestamp = now - 600_000L)))
        assertFalse(check(challenge(timestamp = now + 600_000L)))
        assertFalse(check(challenge(timestamp = Long.MIN_VALUE)))
        assertFalse(check(challenge(timestamp = now + Long.MIN_VALUE)))
        assertFalse(check(challenge().replace("Timestamp: $now", "Timestamp: soon")))
        // a nonce too short, too long or not hex
        assertFalse(check(challenge(nonce = "abc123")))
        assertFalse(check(challenge(nonce = "a".repeat(129))))
        assertFalse(check(challenge(nonce = "zzzzzzzz")))
        // anything added
        assertFalse(check(challenge() + "\nAlso: transfer"))
        assertFalse(check("x\n" + challenge()))
        assertFalse(check(challenge().replace("\n\n", "\nhidden\n")))
    }

    @Test
    fun `only kasshi io and www kasshi io sign in without a sheet`() {
        assertEquals(setOf("kasshi.io", "www.kasshi.io"), KaChatSiteWallet.SIGN_IN_HOSTS)
        with(KaChatSiteWallet) {
            val approval = signInApproval("kasshi.io", nowMs = 0L)
            assertTrue(approval.coversSignIn("www.kasshi.io", nowMs = 1L, idle = true))
            assertFalse(approval.coversSignIn("user.kasshi.io", nowMs = 1L, idle = true))
        }
    }

    // M3: a lost send

    @Test
    fun `a send whose answer was lost holds the page's next one for ten minutes`() {
        assertEquals(600_000L, KaChatSiteWallet.SEND_HOLD_MS)
        val until = now + KaChatSiteWallet.SEND_HOLD_MS
        assertTrue(KaChatSiteWallet.sendHeld(until, now))
        assertTrue(KaChatSiteWallet.sendHeld(until, until - 1))
        assertFalse(KaChatSiteWallet.sendHeld(until, until))
        assertFalse(KaChatSiteWallet.sendHeld(null, now))
    }

    // M4 (the card-buy poll loop and its week cap) and L2 (the permit cap): their tests left with
    // the debit card buy (iOS cf8b57dd).

    // M1, L18: Swap's deposit

    @Test
    fun `the deposit screen stops polling at any end state`() {
        for (status in listOf("finished", "failed", "refunded", "expired", "FAILED")) {
            assertTrue(status, SwapService.isEndStatus(status))
        }
        for (status in listOf("new", "waiting", "confirming", "exchanging", "sending", "verifying")) {
            assertFalse(status, SwapService.isEndStatus(status))
        }
    }

    @Test
    fun `Send KAS from K shows only while ChangeNOW waits and K hasn't sent it`() {
        assertTrue(SwapService.offersDepositSend("new", null))
        assertTrue(SwapService.offersDepositSend("Waiting", null))
        // sent from K (a txid, or a send cancelled mid-submit that may still land)
        assertFalse(SwapService.offersDepositSend("waiting", "ab".repeat(32)))
        assertFalse(SwapService.offersDepositSend("waiting", ""))
        // ChangeNOW has seen a deposit, or it's over
        assertFalse(SwapService.offersDepositSend("confirming", null))
        assertFalse(SwapService.offersDepositSend("exchanging", null))
        assertFalse(SwapService.offersDepositSend("expired", null))
    }

    @Test
    fun `a lost-answer error reaches the page with its txid`() {
        val error = KaChatSiteWallet.SiteError(KaChatSiteWallet.Code.MAYBE_SENT, "may", txid = "cd".repeat(32))
        assertEquals("cd".repeat(32), error.txid)
        assertNull(KaChatSiteWallet.SiteError(KaChatSiteWallet.Code.REJECTED, "no").txid)
        // the page script carries a txid on its error
        assertTrue(KaChatSiteWallet.script.contains("d.error.txid"))
    }
}
