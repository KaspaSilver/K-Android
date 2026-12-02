package com.kachat.app.services

/**
 * Add to Portfolio's duplicate check across every key the same money may be recorded under (iOS
 * 46bde0ad `AddToPortfolioSheet.allDuplicateKeys`, audit 2026-12-01-2 M11). Added from Buy/Sell
 * History a swap is `changenow:<id>` ([SwapService.swapSourceTxId]); added from an address's
 * history the same money is its bare Kaspa txid. The swap-side keys come from
 * [SwapService.kaspaTxIds] and [SwapService.portfolioKeys].
 */
object PortfolioSwapKeys {

    /** Every key a candidate may already be in a portfolio under, its own first, without blanks
     *  or repeats: a swap's key and its Kaspa transactions ([otherKeys]), or for a plain
     *  transaction its txid and the swap it was part of ([swapKeysForTxId], not asked for a
     *  swap). */
    fun duplicateKeys(
        sourceTxId: String,
        otherKeys: List<String>,
        isSwap: Boolean,
        txId: String,
        swapKeysForTxId: (String) -> List<String>,
    ): List<String> {
        val keys = ArrayList<String>()
        keys.add(sourceTxId)
        keys.addAll(otherKeys)
        if (!isSwap) keys.addAll(swapKeysForTxId(txId))
        val seen = HashSet<String>()
        return keys.filter { it.isNotEmpty() && seen.add(it) }
    }
}
