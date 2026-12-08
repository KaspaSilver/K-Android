package com.kachat.app.util

/**
 * The custom fee a message's first try went with, by its pending row's id, so its Retry (and a
 * wait-for-a-coin retry) goes with the same fee instead of the network's (iOS 7d3fc478
 * `retryFeeByPending`, audit 2026-12-08 L5). On Android the custom fee is a fee rate, so the rate
 * is kept. At most [capacity] are kept: a new one makes room by dropping the oldest, never the
 * one being set.
 */
class RetryFeeMemory(private val capacity: Int = 500) {
    private val fees = LinkedHashMap<String, Long>()

    /** [fee] for [pendingId]'s retries when it has one; without one, the fee its first try had
     *  (null for none). Returns the fee to send with. */
    @Synchronized
    fun remember(fee: Long?, pendingId: String): Long? {
        if (fee == null) return fees[pendingId]
        if (!fees.containsKey(pendingId) && fees.size >= capacity) {
            fees.keys.firstOrNull()?.let { fees.remove(it) }
        }
        fees[pendingId] = fee
        return fee
    }

    /** The fee [pendingId]'s first try had; null for none. */
    @Synchronized
    fun feeFor(pendingId: String): Long? = fees[pendingId]

    /** Sent, or never to be retried: nothing kept for it. */
    @Synchronized
    fun forget(pendingId: String) {
        fees.remove(pendingId)
    }

    @Synchronized
    fun clear() = fees.clear()

    @get:Synchronized
    val size: Int get() = fees.size
}
