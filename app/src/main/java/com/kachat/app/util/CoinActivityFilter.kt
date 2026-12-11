package com.kachat.app.util

/**
 * Whether a coin-activity event (the addresses whose coins moved, [com.kachat.app.services.AddressActivityNotifier.utxoActivityEvents])
 * is a screen's to reload for (iOS 1c54aa68, audit 2026-12-10-2 M7): Manage Addresses, Cold Storage and a multisig wallet
 * reload only for coins on their own addresses, never another's. An event that names no address is everyone's.
 */
object CoinActivityFilter {
    /** Manage Addresses: an address on its list, or the account's chatting address or one of its derived spending
     *  addresses ([isOwnHot]); never Cold Storage's or a multisig's. */
    fun concernsManageAddresses(posted: Set<String>, listed: Collection<String>, isOwnHot: (String) -> Boolean): Boolean {
        if (posted.isEmpty()) return true
        val shown = listed.mapTo(HashSet()) { it.lowercase() }
        return posted.any { it.lowercase() in shown || isOwnHot(it) }
    }

    /** A Cold Storage account's page: one of its listed addresses; anything goes while nothing is listed yet. */
    fun concernsColdAccount(posted: Set<String>, listed: Collection<String>): Boolean {
        if (posted.isEmpty() || listed.isEmpty()) return true
        val shown = listed.mapTo(HashSet()) { it.lowercase() }
        return posted.any { it.lowercase() in shown }
    }

    /** What reloads a Cold Storage account's page (iOS ColdStorageView): the coin-activity event when it concerns the
     *  account ([concernsColdAccount], [listed] read at each event), and the unfiltered `.ownAddressActivity` event
     *  ([ownActivity]) always. */
    fun coldAccountReloads(
        coinActivity: kotlinx.coroutines.flow.Flow<Set<String>>,
        ownActivity: kotlinx.coroutines.flow.Flow<Unit>,
        listed: () -> Collection<String>,
    ): kotlinx.coroutines.flow.Flow<Unit> = kotlinx.coroutines.flow.merge(
        kotlinx.coroutines.flow.flow { coinActivity.collect { if (concernsColdAccount(it, listed())) emit(Unit) } },
        ownActivity,
    )

    /** A multisig wallet's page: an address the wallet [walletId] watches ([watchedBy] names the wallet watching one). */
    fun concernsMultisigWallet(posted: Set<String>, walletId: String, watchedBy: (String) -> String?): Boolean {
        if (posted.isEmpty()) return true
        return posted.any { watchedBy(it) == walletId }
    }
}
