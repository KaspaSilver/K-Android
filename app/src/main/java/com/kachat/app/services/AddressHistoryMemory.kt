package com.kachat.app.services

/**
 * The last history read for each address while K runs, so reopening an address's history draws
 * it at once and refreshes underneath (iOS 9e6d97bf `AddressHistoryMemory`). Memory only, a few
 * addresses; cleared when the active account changes. A spending address's page and a Cold
 * Storage address's page keep their own row types, so each is filed under its own key; both
 * share the one limit.
 */
object AddressHistoryMemory {
    private val memory = AddressHistoryLru()

    /** The spending-address page's last complete list for [address] under [account], if any. */
    fun spending(address: String, account: String?): List<AddressHistoryService.AddressTransaction>? =
        memory.get(SPENDING + address, account)?.filterIsInstance<AddressHistoryService.AddressTransaction>()

    fun storeSpending(transactions: List<AddressHistoryService.AddressTransaction>, address: String, account: String?) =
        memory.store(SPENDING + address, transactions, account)

    /** Cold Storage's address page's last complete list for [address] under [account], if any. */
    fun cold(address: String, account: String?): List<ColdStorageAddressDiscovery.AddressTransaction>? =
        memory.get(COLD + address, account)?.filterIsInstance<ColdStorageAddressDiscovery.AddressTransaction>()

    fun storeCold(transactions: List<ColdStorageAddressDiscovery.AddressTransaction>, address: String, account: String?) =
        memory.store(COLD + address, transactions, account)

    private const val SPENDING = "spending:"
    private const val COLD = "cold:"
}

/**
 * [AddressHistoryMemory]'s store: up to [limit] lists, the least recently stored dropped first,
 * all of them dropped when the account asked with differs from the one they were stored under.
 * Keys and accounts compare case-insensitively, as iOS's lowercased ones do.
 */
class AddressHistoryLru(private val limit: Int = LIMIT) {
    private val lists = HashMap<String, List<*>>()
    private val order = ArrayList<String>()
    private var account: String? = null

    private fun checkAccount(current: String?) {
        val normalized = current?.lowercase()
        if (normalized != account) {
            lists.clear()
            order.clear()
            account = normalized
        }
    }

    @Synchronized
    fun get(key: String, account: String?): List<*>? {
        checkAccount(account)
        return lists[key.lowercase()]
    }

    @Synchronized
    fun store(key: String, transactions: List<*>, account: String?) {
        checkAccount(account)
        val normalized = key.lowercase()
        lists[normalized] = transactions
        order.remove(normalized)
        order.add(normalized)
        while (order.size > limit) lists.remove(order.removeAt(0))
    }

    companion object {
        /** iOS 9e6d97bf `AddressHistoryMemory.limit`. */
        const val LIMIT = 12
    }
}

/**
 * The spending-address page's read order (iOS 9e6d97bf `SpendingAddressTransactionHistoryView
 * .loadTransactions`): with nothing on screen, the newest [FIRST_PAGE] first, which come back
 * quickly, then up to 200.
 */
object AddressHistoryLoad {
    const val FIRST_PAGE = 25

    /** Nothing on screen: read the newest [FIRST_PAGE] first. */
    fun readsFirstPage(shownCount: Int): Boolean = shownCount == 0

    /** A complete first page shorter than [FIRST_PAGE] was the whole history: no second read. */
    fun firstPageIsWhole(complete: Boolean, fetchedCount: Int): Boolean = complete && fetchedCount < FIRST_PAGE

    /** The first page failed with nothing: report it at once, without the long read's retries
     *  (iOS ad477625). */
    fun firstPageFailedEmpty(complete: Boolean, fetchedCount: Int): Boolean = !complete && fetchedCount == 0

    /** A read that failed with nothing keeps what's shown. */
    fun replacesShown(complete: Boolean, fetchedCount: Int): Boolean = complete || fetchedCount > 0
}
