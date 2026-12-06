package com.kachat.app.services.invites

import com.kachat.app.services.covenants.CovenantFixtures.Spent
import com.kachat.app.services.covenants.CovenantFixtures.bytes
import com.kachat.app.services.covenants.CovenantFixtures.coin
import com.kachat.app.services.covenants.CovenantFixtures.transaction
import com.kachat.app.services.covenants.CovenantFixtures.txId
import com.kachat.app.services.covenants.CovenantKeys
import com.kachat.app.services.covenants.KaspaGiftLink
import com.kachat.app.util.BroadcastPushPreview
import com.kachat.app.util.KaspaNetwork
import com.kachat.app.util.Schnorr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Gifts and invites after the 2026-12-05 audit (iOS f5def5c8: M1, L1, L2, L3, linkSpend). */
class InviteGiftAuditF5Test {
    private val expiresAt = 1_800_000_000_000L

    @Test
    fun `testnet gifts derive their own secret and mainnet's is unchanged`() {
        assertEquals("gift:$expiresAt", KaspaGiftLink.secretName(expiresAt, testnet = false))
        assertEquals("gift-testnet:$expiresAt", KaspaGiftLink.secretName(expiresAt, testnet = true))
        val root = bytes(0x03)
        val sender = Schnorr.publicKeyXOnly(bytes(0x09))
        val mainnet = KaspaGiftLink.of(CovenantKeys.derive(root, KaspaGiftLink.secretName(expiresAt, testnet = false), 16), sender, expiresAt)!!
        val testnet = KaspaGiftLink.of(CovenantKeys.derive(root, KaspaGiftLink.secretName(expiresAt, testnet = true), 16), sender, expiresAt)!!
        // a testnet link never opens the mainnet gift ending in the same slot
        assertFalse(mainnet.gift.recipient.contentEquals(testnet.gift.recipient))
        // mainnet's own links are the ones given before
        if (!KaspaNetwork.isTestnet) {
            assertEquals(mainnet, KaspaGiftLink.own(root, sender, expiresAt))
            assertEquals(mainnet, KaspaGiftLink.of(CovenantKeys.derive(root, "gift:$expiresAt", 16), sender, expiresAt))
        }
    }

    @Test
    fun `a link's spend is read only from a whole history`() {
        val link = "kaspa:plink"
        // a failed page says nothing
        assertNull(InviteManager.spendIn(null, link))
        assertEquals(InviteManager.LinkSpend.NoSpend, InviteManager.spendIn(emptyList(), link))
        val open = transaction(txId(1), spends = listOf(Spent(txId(9), 0, link, 20_400_000L)), pays = listOf("kaspa:qme" to 20_000_000L))
        val speck = transaction(txId(2), spends = listOf(Spent(txId(8), 0, link, 1_000_000L)), pays = listOf("kaspa:qx" to 900_000L))
        val toIt = transaction(txId(3), pays = listOf(link to 20_400_000L))
        // the one that took the most, whatever came after it
        assertEquals(InviteManager.LinkSpend.Found(open), InviteManager.spendIn(listOf(speck, toIt, open), link))
        assertEquals(InviteManager.LinkSpend.NoSpend, InviteManager.spendIn(listOf(toIt), link))
        // read to the cap: not known to be all of it
        val capped = List(InviteManager.LINK_HISTORY_DEPTH - 1) { toIt } + open
        assertNull(InviteManager.spendIn(capped, link))
        assertEquals(InviteManager.LinkSpend.Found(open), InviteManager.spendIn(capped.drop(1), link))
    }

    @Test
    fun `a link waits only with a whole invite on it`() {
        val script = ByteArray(1)
        assertTrue(InviteManager.holdsInvite(listOf(coin(txId(1), 0, InviteContracts.GIVEN_SOMPI, script))))
        assertTrue(InviteManager.holdsInvite(listOf(coin(txId(1), 0, 10_000_000L, script), coin(txId(2), 0, 10_000_000L, script))))
        assertFalse(InviteManager.holdsInvite(listOf(coin(txId(1), 0, InviteContracts.GIVEN_SOMPI - 1, script))))
        assertFalse(InviteManager.holdsInvite(listOf(coin(txId(1), 0, 1_000_000L, script))))
        assertFalse(InviteManager.holdsInvite(emptyList()))
    }

    @Test
    fun `a room push never shows a gift link from its body`() {
        // read as "New message", but the body as it came holds a gift link
        val shown = BroadcastPushPreview.clean("{\"note\":\"https://share.kdigitalfreedom.app/GIFT/Open#AQIDBAUGBwgJ\"}")
        assertTrue(shown.startsWith("🎁"))
        assertEquals("gm everyone", BroadcastPushPreview.clean("gm everyone"))
    }
}
