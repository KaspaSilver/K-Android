package com.kachat.app.util

import com.kachat.app.services.tokens.KusdtTransfer
import com.kachat.app.services.tokens.TokenHolding
import com.kachat.app.services.tokens.WalletToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import protowire.Rpc

/** iOS 7612c310, audit 2026-12-08-6 L2, L5, L9: staged kUSDT per chat, and when a gift link waits. */
class ChatStaging7612ChtTest {
    private fun staged(chat: String, txid: String, unknown: Boolean = false) = StagedTokenSend(
        chat = chat,
        token = WalletToken.KUSDT,
        prepared = KusdtTransfer.Prepared(
            txid = txid, fee = 1, kasToRecipient = 150_000_000L, rpc = Rpc.RpcTransaction.getDefaultInstance(),
            spentCoins = emptyList(), changeIndex = null, holding = TokenHolding(null, "kaspa:a", 10, 1),
            recipient = chat, amount = 5, feeFromTokenKas = false, kasBack = 0,
        ),
        outcomeUnknown = unknown,
    )

    @Test
    fun stagingInOneChatNeverReplacesAnothers() {
        val a = staged("kaspa:a", "1".repeat(64))
        val b = staged("kaspa:b", "2".repeat(64))
        val both = ChatStaging.staging(ChatStaging.staging(emptyMap(), a)!!, b)!!
        assertSame(a, ChatStaging.here(both, "KASPA:A"))
        assertSame(b, ChatStaging.here(both, "kaspa:b"))
        assertNull(ChatStaging.here(both, "kaspa:c"))
    }

    @Test
    fun aLostAnswersCardIsNeverReplaced() {
        val lost = staged("kaspa:a", "1".repeat(64), unknown = true)
        assertNull(ChatStaging.staging(mapOf("kaspa:a" to lost), staged("kaspa:a", "3".repeat(64))))
        // this chat's ordinary card gives way to a new one
        val plain = staged("kaspa:a", "1".repeat(64))
        val next = staged("kaspa:a", "3".repeat(64))
        assertSame(next, ChatStaging.here(ChatStaging.staging(mapOf("kaspa:a" to plain), next)!!, "kaspa:a"))
    }

    @Test
    fun anAnswerTouchesOnlyTheCardThatIsStillItsTransaction() {
        val a = staged("kaspa:a", "1".repeat(64))
        val b = staged("kaspa:b", "2".repeat(64))
        val all = mapOf("kaspa:a" to a, "kaspa:b" to b)
        val marked = ChatStaging.updating(all, "1".repeat(64)) { it.copy(outcomeUnknown = true) }
        assertTrue(marked.getValue("kaspa:a").outcomeUnknown)
        assertSame(b, marked["kaspa:b"])
        val gone = ChatStaging.updating(all, "2".repeat(64)) { null }
        assertEquals(setOf("kaspa:a"), gone.keys)
        assertSame(all, ChatStaging.updating(all, "9".repeat(64)) { null })
    }

    @Test
    fun noXOnALostAnswersCard() {
        assertTrue(ChatStaging.canDismiss(staged("kaspa:a", "1".repeat(64)), isSending = false))
        assertFalse(ChatStaging.canDismiss(staged("kaspa:a", "1".repeat(64), unknown = true), isSending = false))
        assertFalse(ChatStaging.canDismiss(staged("kaspa:a", "1".repeat(64)), isSending = true))
    }

    @Test
    fun aGiftLinkWaitsForASendWaitingOnItsEstimate() {
        assertFalse(ChatStaging.holdsGiftLink(isMemo = false, editing = false, cardHere = false, sendWaitsForEstimate = false))
        assertTrue(ChatStaging.holdsGiftLink(isMemo = false, editing = false, cardHere = false, sendWaitsForEstimate = true))
        assertTrue(ChatStaging.holdsGiftLink(isMemo = true, editing = false, cardHere = false, sendWaitsForEstimate = false))
        assertTrue(ChatStaging.holdsGiftLink(isMemo = false, editing = true, cardHere = false, sendWaitsForEstimate = false))
        assertTrue(ChatStaging.holdsGiftLink(isMemo = false, editing = false, cardHere = true, sendWaitsForEstimate = false))
    }

    @Test
    fun aLinkThatWentToItsChatSaysSoOnlyWithAnotherChatOnScreen() {
        assertTrue(ChatStaging.saysLinkWentToItsChat("kaspa:b", "kaspa:a"))
        assertFalse(ChatStaging.saysLinkWentToItsChat(null, "kaspa:a"))
        assertFalse(ChatStaging.saysLinkWentToItsChat("KASPA:A", "kaspa:a"))
    }
}
