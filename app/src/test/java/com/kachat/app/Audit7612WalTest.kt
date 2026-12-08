package com.kachat.app

import com.kachat.app.repository.KaPostsTipAsset
import com.kachat.app.services.WalletService
import com.kachat.app.services.covenants.GiftRequestAsker
import com.kachat.app.services.covenants.GiftRequestChat
import com.kachat.app.services.covenants.GiftRequestManager
import com.kachat.app.services.invites.InviteManager
import com.kachat.app.services.tokens.TokenWallet
import com.kachat.app.ui.screens.tokens.sellFromChoices
import com.kachat.app.ui.screens.tokens.sellFromDefaultPick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 7612c310, audit 2026-12-08-6: the wallet, kUSDT, invites and gift-request findings (M4, M6, L20, L26, L27, L35). */
class Audit7612WalTest {

    @Test
    fun `Discover announces what lands on listed addresses, quiet on a first look and past the list (M4)`() {
        // the account's first look on this phone: everything learned quietly
        assertTrue(TokenWallet.discoverIsQuiet(lookedBefore = false, spendingIndex = null, revealedBefore = 3))
        assertTrue(TokenWallet.discoverIsQuiet(lookedBefore = false, spendingIndex = 2, revealedBefore = 3))
        // looked before: the Chatting Address and the listed addresses announce what's new
        assertFalse(TokenWallet.discoverIsQuiet(lookedBefore = true, spendingIndex = null, revealedBefore = 3))
        assertFalse(TokenWallet.discoverIsQuiet(lookedBefore = true, spendingIndex = 3, revealedBefore = 3))
        // past the list: history found again
        assertTrue(TokenWallet.discoverIsQuiet(lookedBefore = true, spendingIndex = 4, revealedBefore = 3))
        // nothing revealed yet (-1): slot 0 is past it
        assertTrue(TokenWallet.discoverIsQuiet(lookedBefore = true, spendingIndex = 0, revealedBefore = -1))
    }

    @Test
    fun `the invite book is seen only once the history shows each vanished coin spent (M6)`() {
        assertTrue(InviteManager.historyShowsSpent(emptySet(), emptySet()))
        assertTrue(InviteManager.historyShowsSpent(setOf("a:0"), setOf("a:0", "b:1")))
        assertFalse(InviteManager.historyShowsSpent(setOf("a:0", "c:0"), setOf("a:0")))
        assertFalse(InviteManager.historyShowsSpent(setOf("a:0"), emptySet()))
    }

    @Test
    fun `the same link asked again with other words waits for the first (L26)`() {
        val waiting = GiftRequestAsker.Pending("kaspa:qme", "kaspa:qyou", "hi", since = 1_000L)
        // the same words: this one again (a resumed request)
        assertFalse(GiftRequestAsker.blocksAnother(waiting, "kaspa:qyou", 2_000L, "hi"))
        assertTrue(GiftRequestAsker.blocksAnother(waiting, "kaspa:qyou", 2_000L, "hello again"))
        // past its day it no longer counts
        assertFalse(GiftRequestAsker.blocksAnother(waiting, "kaspa:qyou", 1_000L + 86_400_000L, "hello again"))
        // another link still blocks, whatever the words
        assertTrue(GiftRequestAsker.blocksAnother(waiting, "kaspa:qother", 2_000L, "hi"))
    }

    private fun request(id: String, at: Long, answer: GiftRequestManager.Request.Answer = GiftRequestManager.Request.Answer.Waiting) =
        GiftRequestManager.Request(id = id, address = "kaspa:q$id", message = "m", mark = "k", at = at, answer = answer)

    @Test
    fun `answered requests trimmed from the record keep their answer (L27)`() {
        val gifted = request("G1", 1L, GiftRequestManager.Request.Answer.Gifted(500L, "tx"))
        val ignored = request("I1", 2L, GiftRequestManager.Request.Answer.Ignored)
        val zeroGift = request("Z1", 3L, GiftRequestManager.Request.Answer.Gifted(0L, null))
        val waiting = request("W1", 4L)
        val newest = request("N1", 5L, GiftRequestManager.Request.Answer.Ignored)
        val all = listOf(newest, waiting, zeroGift, ignored, gifted)
        val kept = GiftRequestManager.kept(all, most = 2)
        assertEquals(setOf("W1", "N1"), kept.map { it.id }.toSet())
        val dropped = GiftRequestManager.droppedAfterTrim(all, kept, emptyMap())
        assertEquals(mapOf("g1" to 500L, "i1" to 0L, "z1" to 1L), dropped)
        // the oldest recorded go first past the cap
        assertEquals(listOf("i1", "g1"), GiftRequestManager.droppedAfterTrim(all, kept, emptyMap(), most = 2).keys.toList())

        // saved and read back
        val saved = GiftRequestManager.Saved(kept, emptyList(), null, dropped)
        assertEquals(saved, GiftRequestManager.decode(GiftRequestManager.encode(saved)))
        assertEquals(emptyMap<String, Long>(), GiftRequestManager.decode(GiftRequestManager.encode(GiftRequestManager.Saved(kept))).droppedAnswers)

        // a trimmed row draws as it was answered, never as waiting
        fun card(id: String) = GiftRequestChat.card(
            id, isOutgoing = false, ids = setOf("g1", "i1", "x1"), account = "kaspa:me", phase = null, countdownAccount = null,
            countdownRowId = null, failures = emptyMap(), requests = kept, dropped = dropped,
        )
        assertEquals(GiftRequestChat.Card.Gifted(500L), card("G1"))
        assertEquals(GiftRequestChat.Card.Ignored, card("I1"))
        assertTrue(card("X1") is GiftRequestChat.Card.Waiting)
    }

    @Test
    fun `switching the instant tip off keeps Tip In on Kaspa when it read Kaspa (L35)`() {
        assertEquals(KaPostsTipAsset.KASPA, KaPostsTipAsset.keptAfterInstantTipOff(KaPostsTipAsset.ASK, KaPostsTipAsset.KASPA))
        assertNull(KaPostsTipAsset.keptAfterInstantTipOff(KaPostsTipAsset.KASPA, KaPostsTipAsset.KASPA))
        assertNull(KaPostsTipAsset.keptAfterInstantTipOff(KaPostsTipAsset.ASK, KaPostsTipAsset.ASK))
        assertNull(KaPostsTipAsset.keptAfterInstantTipOff(KaPostsTipAsset.KUSDT, KaPostsTipAsset.KUSDT))
    }

    @Test
    fun `Buy kUSDT's addresses read an unknown balance as unknown, never 0 (L20)`() {
        val entries = listOf(
            WalletService.SpendingAddressEntry(index = 1, address = "kaspa:a1", balanceSompi = 0L, everUsed = true, isCurrent = false, balanceUnknown = true),
            WalletService.SpendingAddressEntry(index = 2, address = "kaspa:a2", balanceSompi = 0L, everUsed = true, isCurrent = false),
        )
        val choices = sellFromChoices("kaspa:chat", "Chatting Address", null, entries, emptyList(), emptySet())
        // the unknown one is listed, with no balance; the known empty one isn't
        assertEquals(listOf("kaspa:a1", "kaspa:chat"), choices.map { it.id })
        assertNull(choices[0].kasSompi)
        assertNull(choices[1].kasSompi)
        // nothing known to buy with: the first usable one
        assertEquals("kaspa:a1", sellFromDefaultPick(choices, null)?.address)
    }
}
