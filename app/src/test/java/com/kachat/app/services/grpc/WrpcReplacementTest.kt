package com.kachat.app.services.grpc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import protowire.Messages
import protowire.Rpc

/** SubmitTransactionReplacement over wRPC (iOS 47463893 `WRPCJSON`): the method, its transaction, and both answers. */
class WrpcReplacementTest {
    private val type = Messages.KaspadRequest.PayloadCase.SUBMITTRANSACTIONREPLACEMENTREQUEST

    @Test
    fun `a replacement goes as submitTransactionReplacement with its transaction, no allowOrphan`() {
        val tx = Rpc.RpcTransaction.newBuilder().setVersion(0).setPayload("6b").build()
        val (method, params) = WrpcJson.request(
            Messages.KaspadRequest.newBuilder().setId(7)
                .setSubmitTransactionReplacementRequest(Rpc.SubmitTransactionReplacementRequestMessage.newBuilder().setTransaction(tx))
                .build()
        )
        assertEquals("submitTransactionReplacement", method)
        assertTrue(params.has("transaction"))
        assertEquals("6b", params["transaction"].asJsonObject["payload"].asString)
        assertTrue(!params.has("allowOrphan"))
    }

    @Test
    fun `its answer and its error come back as gRPC's`() {
        val ok = WrpcJson.decode("""{"id":7,"params":{"transactionId":"ab12"}}""", typeOf = { type })!!
        assertEquals(Messages.KaspadResponse.PayloadCase.SUBMITTRANSACTIONREPLACEMENTRESPONSE, ok.payloadCase)
        assertEquals("ab12", ok.submitTransactionReplacementResponse.transactionId)
        assertEquals(7L, ok.id)
        val refused = WrpcJson.decode("""{"id":8,"error":{"message":"no double spending transaction"}}""", typeOf = { type })!!
        assertTrue(refused.submitTransactionReplacementResponse.hasError())
        assertEquals("no double spending transaction", refused.submitTransactionReplacementResponse.error.message)
    }

    @Test
    fun `field numbers are rusty-kaspa's`() {
        // messages.proto: request 1100, response 1101; rpc.proto: transaction 1, transactionId 1, replacedTransaction 2, error 1000
        assertEquals(1100, Messages.KaspadRequest.SUBMITTRANSACTIONREPLACEMENTREQUEST_FIELD_NUMBER)
        assertEquals(1101, Messages.KaspadResponse.SUBMITTRANSACTIONREPLACEMENTRESPONSE_FIELD_NUMBER)
        assertEquals(1, Rpc.SubmitTransactionReplacementRequestMessage.TRANSACTION_FIELD_NUMBER)
        assertEquals(1, Rpc.SubmitTransactionReplacementResponseMessage.TRANSACTIONID_FIELD_NUMBER)
        assertEquals(2, Rpc.SubmitTransactionReplacementResponseMessage.REPLACEDTRANSACTION_FIELD_NUMBER)
        assertEquals(1000, Rpc.SubmitTransactionReplacementResponseMessage.ERROR_FIELD_NUMBER)
    }
}
