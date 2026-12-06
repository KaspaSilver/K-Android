package com.kachat.app.models

import com.kachat.app.R
import com.kachat.app.services.grpc.KaspadConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Bots keep their own names (iOS 7e0a520b `BotNames`); node answers up to 32 MB over gRPC. */
class KaChatBotNamesTest {
    @Test
    fun `every bot address has its own name, whatever its case`() {
        assertEquals(R.string.bot_block_rewards_name, KaChatBot.nameRes("kaspa:qram07v34rnfwthwc7vssvgapxtdy9mheg8mz0v0yudqtm8z94sv5upwasd8q"))
        assertEquals(R.string.bot_wallet_name, KaChatBot.nameRes("kaspa:qzh3m296f44ez75avxd4k0dyvv5hj6sf06cuzaty5hk89w9nsprr6nngjsfvq"))
        assertEquals(R.string.bot_price_name, KaChatBot.nameRes("KASPA:QZK2JRK7WQ3ZDW2N0260V87FGLKY82CG5U3PWY73WPKTK3U864YECM5DJLL40"))
        assertEquals(R.string.bot_kaspa_answers_name, KaChatBot.nameRes("kaspa:qqj0vdfxv66xad0j382jeur2jpdpsjej2qzqzwaxtw66h2f3zg0djndh8ypq8"))
    }

    @Test
    fun `anyone else has no bot name`() {
        val someone = "kaspa:qpzpfwcsqsxhxwup26r55fd0ghqlhyugz8cp6y3wxuddc02vcxtjg75pspnwz"
        assertNull(KaChatBot.nameRes(someone))
        assertNull(KaChatBot.name(someone))
    }

    @Test
    fun `grpc takes node answers up to 32 MB`() {
        assertEquals(32 * 1024 * 1024, KaspadConnection.GRPC_MAX_INBOUND_BYTES)
    }
}
