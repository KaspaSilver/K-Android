package com.kachat.app.services.covenants

import com.kachat.app.services.TransactionInput
import com.kachat.app.services.TransactionOutput
import com.kachat.app.services.TransactionResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Gifted read from the chain, so a gift from another device shows on every one (iOS bcd0ca51). */
class GiftRequestGiftsTest {
    private val day = 86_400_000L
    private val asker = "kaspa:asker"
    private val mine = setOf("kaspa:mine", "kaspa:minetoo")

    private fun request(id: String, at: Long, address: String = asker, answer: GiftRequestManager.Request.Answer = GiftRequestManager.Request.Answer.Waiting) =
        GiftRequestManager.Request(id = id, address = address, message = "", mark = "", at = at, answer = answer)

    private fun tx(id: String, from: String?, to: String, sompi: Long, at: Long?, accepted: Boolean? = true) = TransactionResponse(
        transactionId = id,
        inputsOrNull = listOf(TransactionInput(previousOutpointHash = "00", previousOutpointIndex = 0, previousOutpointAddress = from,
            previousOutpointAmount = sompi + 10_000L, signatureScript = "")),
        outputs = listOf(TransactionOutput(amount = sompi, scriptPublicKey = "", scriptPublicKeyAddress = to)),
        blockTime = at,
        payload = null,
        isAccepted = accepted,
    )

    @Test
    fun `only waiting requests under 30 days, each asker once, at most ten`() {
        val now = 100 * day
        val requests = listOf(
            request("a", now - day, "kaspa:one"),
            request("b", now - 2 * day, "kaspa:one"),
            request("c", now - 31 * day, "kaspa:old"),
            request("d", now - day, "kaspa:given", GiftRequestManager.Request.Answer.Gifted(5, "t")),
        ) + (1..12).map { request("p$it", now - day, "kaspa:p$it") }
        val people = GiftRequestGifts.peopleToCheck(requests, now)
        assertEquals(GiftRequestGifts.MOST_PEOPLE, people.size)
        assertEquals("kaspa:one", people.first())
        assertTrue("kaspa:old" !in people && "kaspa:given" !in people)
    }

    @Test
    fun `a payment spends one of this account's addresses and pays them, oldest first`() {
        val history = listOf(
            tx("late", "kaspa:minetoo", asker, 2_000, 300L),
            tx("early", "kaspa:mine", asker, 1_000, 100L),
            tx("theirs", "kaspa:someone", asker, 9_000, 50L),
            tx("pending", "kaspa:mine", asker, 9_000, 60L, accepted = false),
            tx("noTime", "kaspa:mine", asker, 9_000, null),
            tx("elsewhere", "kaspa:mine", "kaspa:other", 9_000, 70L),
            tx("counted", "kaspa:mine", asker, 9_000, 80L),
        )
        val payments = GiftRequestGifts.payments(history, asker, mine, used = setOf("counted"))
        assertEquals(listOf("early", "late"), payments.map { it.txId })
        assertEquals(1_000L, payments.first().sompi)
    }

    @Test
    fun `a payment answers the newest waiting request made before it`() {
        val requests = listOf(request("first", 10L), request("second", 20L), request("after", 40L), request("other", 15L, "kaspa:x"))
        assertEquals(1, GiftRequestGifts.requestAnswered(requests, asker, 30L))
        assertNull(GiftRequestGifts.requestAnswered(requests, asker, 5L))
        val oneGifted = requests.toMutableList().also { it[1] = it[1].copy(answer = GiftRequestManager.Request.Answer.Gifted(1, "t")) }
        assertEquals(0, GiftRequestGifts.requestAnswered(oneGifted, asker, 30L))
    }
}
