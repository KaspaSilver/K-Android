package com.kachat.app.util

import com.kachat.app.models.MessageEntity
import com.kachat.app.repository.groupPhotoIsStorable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 5.6 (95e4fc40..0c5a227d), chats: tips filed in Your Address, unverified notices checked again, group caps. */
class Chats56Test {
    private val me = "kaspa:qphqs4c490zy80q6rjlnetvyv3hclg8zz6h8l774rsprdprryz88xk3qp39k7"
    private val poster = "kaspa:qpk7e6f2h5y8j7zk9v8y09paskdag3r897ymc68u30aq8g7skflwsuqk5wm5g"

    private fun pay(direction: String, contact: String = poster, body: String = "Received 0.2 KAS") = MessageEntity(
        id = "ab".repeat(32), contactId = contact, walletAddress = me, type = "pay", direction = direction,
        plaintextBody = body, encryptedPayload = "", amountSompi = 20_000_000L, blockTimestamp = 1L, isRead = false,
    )

    @Test
    fun receivedTipGoesToYourAddressWithFromLine() {
        val row = OwnChatPayments.tipRow(pay("received"))
        assertEquals(me, row.contactId)
        assertEquals("Received 0.2 KAS\nFrom: $poster", row.plaintextBody)
        assertTrue(row.isRead)
    }

    @Test
    fun sentTipSaysToAndIsNotDoubled() {
        val once = OwnChatPayments.tipRow(pay("sent", body = "Sent 0.2 KAS"))
        assertEquals("Sent 0.2 KAS\nTo: $poster", once.plaintextBody)
        // filed again (a re-read), the line isn't added twice
        val again = OwnChatPayments.tipRow(once.copy(contactId = poster))
        assertEquals("Sent 0.2 KAS\nTo: $poster", again.plaintextBody)
    }

    @Test
    fun onlyPaymentsWithSomeoneElseAreMoved() {
        assertTrue(OwnChatPayments.isPaymentWithOther(pay("received")))
        assertFalse(OwnChatPayments.isPaymentWithOther(pay("received", contact = me)))
        assertFalse(OwnChatPayments.isPaymentWithOther(pay("received").copy(type = "comm")))
    }

    @Test
    fun counterpartyLineIsSplitOff() {
        val split = OwnChatPayments.splitCounterparty("Received 1 KAS — thanks\nFrom: $poster")
        assertEquals("Received 1 KAS — thanks" to poster, split)
        // a translated label works too
        assertEquals(poster, OwnChatPayments.splitCounterparty("Sent 1 KAS\nAn: $poster")?.second)
        // anything else isn't one
        assertNull(OwnChatPayments.splitCounterparty("Received 1 KAS"))
        assertNull(OwnChatPayments.splitCounterparty("Received 1 KAS\nFrom: nobody"))
        assertNull(OwnChatPayments.splitCounterparty("Received 1 KAS\nsee you at 5"))
        assertNull(OwnChatPayments.splitCounterparty(null))
    }

    @Test
    fun unverifiedNoticeLetGoOnlyAfterADayAndTwoLooks() {
        val day = PaymentNoticeProof.NEVER_LANDED_AFTER_MS
        val filed = 1_000_000L
        val later = filed + day + 1
        // too young, or the explorer may still have it, or a node holds it: kept
        assertEquals(PaymentNoticeProof.NeverLanded.KEEP, PaymentNoticeProof.neverLanded(filed, true, false, null, filed + day))
        assertEquals(PaymentNoticeProof.NeverLanded.KEEP, PaymentNoticeProof.neverLanded(filed, false, false, null, later))
        assertEquals(PaymentNoticeProof.NeverLanded.KEEP, PaymentNoticeProof.neverLanded(filed, true, true, null, later))
        // the first look found it nowhere: noted, not removed
        assertEquals(PaymentNoticeProof.NeverLanded.FIRST_LOOK, PaymentNoticeProof.neverLanded(filed, true, false, null, later))
        // a second look too soon: kept; ten minutes on: removed
        assertEquals(PaymentNoticeProof.NeverLanded.KEEP, PaymentNoticeProof.neverLanded(filed, true, false, later, later + 60_000))
        assertEquals(
            PaymentNoticeProof.NeverLanded.REMOVE,
            PaymentNoticeProof.neverLanded(filed, true, false, later, later + PaymentNoticeProof.NEVER_LANDED_LOOKS_APART_MS),
        )
    }

    @Test
    fun groupPhotosOver300KbAreNotStored() {
        assertTrue(groupPhotoIsStorable(null))
        assertTrue(groupPhotoIsStorable("ab".repeat(300_000)))
        assertFalse(groupPhotoIsStorable("ab".repeat(300_001)))
    }
}
