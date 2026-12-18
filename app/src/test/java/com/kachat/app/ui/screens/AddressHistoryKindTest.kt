package com.kachat.app.ui.screens

import com.kachat.app.R
import com.kachat.app.services.ColdStorageAddressDiscovery
import com.kachat.app.services.TransactionInput
import com.kachat.app.services.TransactionOutput
import com.kachat.app.services.TransactionResponse
import com.kachat.app.services.explorer.ExplorerTxKind
import com.kachat.app.services.historyKind
import com.kachat.app.services.tokens.Kusdt
import com.kachat.app.util.KaspaNetwork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What an address's history says each transaction was (iOS e36493c5 `AddressHistoryKind`), and what Add to
 *  Portfolio records of a row (iOS 7d1617b9, audit 2026-12-04 M16). */
class AddressHistoryKindTest {
    private val own = "kaspa:qown"

    private fun hex(text: String) = text.toByteArray().joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun tx(payload: String?, covenant: String? = null, spentCovenant: String? = null) = TransactionResponse(
        transactionId = "t",
        inputsOrNull = listOf(TransactionInput("p", 0, own, 10_000L, "", covenantId = spentCovenant)),
        outputs = listOf(TransactionOutput(9_000L, "", own, covenantId = covenant)),
        blockTime = 1L,
        payload = payload?.let { hex(it) },
    )

    @Test
    fun `a transaction is told from its payload and covenants`() {
        assertEquals(ExplorerTxKind.PAYMENT, tx(null).historyKind)
        assertEquals(ExplorerTxKind.KACHAT_MESSAGE, tx("kchat:1:comm:alias:sealed").historyKind)
        assertEquals(ExplorerTxKind.PUBLIC_CHAT, tx("kchat:1:bcast:general:hello").historyKind)
        val token = Kusdt.deployment(KaspaNetwork.Type.MAINNET).covenantIdHex
        assertEquals(ExplorerTxKind.KUSDT_TRANSFER, tx(null, covenant = token).historyKind)
        // the coin it spends counts too
        assertEquals(ExplorerTxKind.KUSDT_TRANSFER, tx(null, spentCovenant = token).historyKind)
    }

    @Test
    fun `a cold address's message has a kind and no amount`() {
        val row = ColdStorageAddressDiscovery.HistoryRows.historyRow(own, tx("kchat:1:comm:alias:sealed"), setOf(own))
        assertEquals(ExplorerTxKind.KACHAT_MESSAGE, row.kind)
        assertEquals(0L, row.amountSompi)
    }

    @Test
    fun `a payment goes by where the Kaspa went`() {
        fun title(kind: ExplorerTxKind, out: Boolean?, moved: Boolean = false) = AddressHistoryRules.title(kind, out, moved)
        assertEquals(R.string.sent, title(ExplorerTxKind.PAYMENT, true))
        assertEquals(R.string.payment_received, title(ExplorerTxKind.PAYMENT, false))
        assertEquals(R.string.history_moved, title(ExplorerTxKind.PAYMENT, true, moved = true))
        // a payment nothing left but the fee only moved; someone else's payload says nothing
        assertEquals(R.string.history_moved, title(ExplorerTxKind.PAYMENT, null))
        assertEquals(R.string.transaction, title(ExplorerTxKind.OTHER, null))
        // K's own go by their kind, whichever way
        assertEquals(R.string.panelsbb_kind_post, title(ExplorerTxKind.KAPOST, null))
        assertEquals(R.string.panelsbb_kind_swap, title(ExplorerTxKind.KUSDT_SWAP, false))
        assertEquals(R.string.panelsbb_kind_gift_sent, title(ExplorerTxKind.GIFT_SENT, true))
        // Timed and Inheritance Vaults go by their own name (iOS 0c5a227d ExplorerModels "Timed Vault" / "Inheritance Vault")
        assertEquals(R.string.ex56_history_timed_vault, title(ExplorerTxKind.WAITING_HELD, null))
        assertEquals(R.string.ex56_history_inheritance_vault, title(ExplorerTxKind.INHERITANCE_CLAIMED, null))
        // a send that waited reaches whoever it was for as any payment does (iOS 77cb89a5)
        assertEquals(R.string.payment_received, title(ExplorerTxKind.WAITING_SENT, false))
        assertEquals(R.string.history_moved, title(ExplorerTxKind.WAITING_SENT, null))
    }

    @Test
    fun `its icon matches`() {
        assertEquals(AddressHistoryRules.Symbol.UP, AddressHistoryRules.symbol(ExplorerTxKind.PAYMENT, true, false))
        assertEquals(AddressHistoryRules.Symbol.DOWN, AddressHistoryRules.symbol(ExplorerTxKind.OTHER, null, false))
        assertEquals(AddressHistoryRules.Symbol.MOVED, AddressHistoryRules.symbol(ExplorerTxKind.PAYMENT, null, false))
        assertEquals(AddressHistoryRules.Symbol.MOVED, AddressHistoryRules.symbol(ExplorerTxKind.OTHER, true, true))
        assertEquals(AddressHistoryRules.Symbol.KIND, AddressHistoryRules.symbol(ExplorerTxKind.CHESS_MOVE, null, false))
    }

    @Test
    fun `Add to Portfolio records the row's own figures`() {
        // 1 sent, 8.99 of change to another of the wallet's addresses: the transaction alone says 9.99
        val row = TransactionRow.of(isOutgoing = true, sompi = 100L, moved = false)
        assertEquals(TransactionRow.Amount(true, 100L), row.recorded(sent = true, sompi = 999L))
        // a swap that paid the wallet, in a transaction it sent
        assertEquals(TransactionRow.Amount(false, 50L), TransactionRow.of(false, 50L, false).recorded(sent = true, sompi = 999L))
        assertEquals(TransactionRow.Amount(true, 999L), TransactionRow.Unread.recorded(sent = true, sompi = 999L))
    }

    @Test
    fun `what only moved, or left nothing but a fee, isn't offered`() {
        assertNull(TransactionRow.of(true, 999L, moved = true).recorded(sent = true, sompi = 999L))
        assertNull(TransactionRow.of(null, 0L, moved = false).recorded(sent = true, sompi = 0L))
    }
}
