package com.kachat.app.services

/** A quantum slot Receive > Kaspa shows: its public index and its address (iOS 4ae506da `(index:, address:)`). */
data class QuantumReceiveSlot(val index: Int, val address: String)

/** What became of the address Receive > Kaspa showed (iOS 4ae506da `WalletManager.QuantumHandOut`). */
sealed class QuantumHandOut {
    /** Handed out: the one shown, or another in its place (the QR changes to it). */
    data class HandedOut(val address: String) : QuantumHandOut()

    /** The one shown was taken or used, and no other could be checked: it must leave the screen. */
    object ShownLost : QuantumHandOut()

    /** Nothing done (an account switch, no keys): the one shown stays, tried again later. */
    object NotNow : QuantumHandOut()
}

/**
 * Receive > Kaspa's rules (iOS 4ae506da `freshQuantumReceiveSlot` / `handOutQuantumReceive`, owner 2026-12-12), pure
 * over what [WalletManager] hands them so they can be tested: a fresh quantum-resistant address, for Kaspa only. The
 * address handed out last time while it's still unused and no send's change, else a fresh slot past the quantum
 * chain's end, checked on chain. Showing writes nothing; the slot shown is the one handed out.
 */
internal object QuantumReceive {
    /** How many taken slots [verifiedFreshSlot] passes over at most (iOS's 20). */
    const val MAX_TAKEN_SKIPS = 20

    /**
     * The slot to show. Rule 1: [pointer] (Receive > Kaspa's own pointer) at once, with nothing asked of the network
     * (iOS 95e4fc40, owner 2026-12-12: it waited on a check every open, and on cellular a failed check showed no address
     * at all), while it's quantum, its address can be worked out, it isn't a send's change in flight and what's known
     * ([cachedUsed]) doesn't say it's used; the network is asked when it's handed out ([handOut]). Then [warm], the slot
     * worked out ahead (the Wallet tab warms it), while nothing has taken it. Rule 2: [fresh] (a slot past the chain's
     * end, checked on chain; an unanswered check doesn't stop it, and the hand-out asks again), kept by [keepWarm]. Null
     * when none could be worked out, or [sameOwner] says the account changed meanwhile.
     */
    suspend fun pick(
        pointer: Int?,
        address: suspend (Int) -> String?,
        changeInFlight: (String) -> Boolean,
        cachedUsed: (String) -> Boolean?,
        warm: () -> QuantumReceiveSlot?,
        sameOwner: () -> Boolean,
        fresh: suspend () -> QuantumReceiveSlot?,
        keepWarm: (QuantumReceiveSlot) -> Unit = {},
    ): QuantumReceiveSlot? {
        if (pointer != null && WalletManager.isQuantumIndex(pointer)) {
            val known = address(pointer)
            if (known != null && !changeInFlight(known) && cachedUsed(known) != true) return QuantumReceiveSlot(pointer, known)
        }
        warm()?.let { return it }
        val slot = fresh() ?: return null
        if (!sameOwner()) return null
        keepWarm(slot)
        return slot
    }

    /** Whether the slot worked out ahead ([warm]) may still be shown: past the chain's end ([nextFresh]), never handed
     *  out elsewhere, and no send's change in flight (iOS 95e4fc40 `quantumReceiveWarm`). */
    fun warmStillFree(warm: QuantumReceiveSlot, nextFresh: Int, handedOut: Set<Int>, changeInFlight: Boolean): Boolean =
        warm.index >= nextFresh && warm.index !in handedOut && !changeInFlight

    /** Whether slot [index] is still free for Receive > Kaspa: the pointer itself, or past the chain's end ([nextFresh])
     *  and never handed out elsewhere; and never a send's change in flight. */
    fun stillOurs(index: Int, pointer: Int?, nextFresh: Int, handedOut: Set<Int>, changeInFlight: Boolean): Boolean =
        (index == pointer || (index >= nextFresh && index !in handedOut)) && !changeInFlight

    /**
     * The slot shown, handed out now (a moment on screen, or copied): exactly that one, through [commit] (remembered as
     * the pointer, watched for payments and hidden until one lands). Only if something else took it meanwhile or it
     * turned out used is another ([fresh]) handed out instead, and returned so the QR changes. An unanswered used check
     * keeps the one shown.
     */
    suspend fun handOut(
        slot: QuantumReceiveSlot,
        stillOurs: () -> Boolean,
        cachedUsed: (String) -> Boolean?,
        isUsedFresh: suspend (String) -> Boolean?,
        sameOwner: () -> Boolean,
        fresh: suspend () -> QuantumReceiveSlot?,
        commit: (QuantumReceiveSlot) -> Unit,
    ): QuantumHandOut {
        var chosen = slot
        var keep = stillOurs() && cachedUsed(slot.address) != true
        if (keep) {
            val used = isUsedFresh(slot.address)
            // checked again after the wait: a payment request or a send's change may have taken it meanwhile
            keep = used != true && stillOurs()
        }
        if (!keep) {
            if (!sameOwner()) return QuantumHandOut.NotNow
            val next = fresh() ?: return if (sameOwner()) QuantumHandOut.ShownLost else QuantumHandOut.NotNow
            chosen = next
        }
        if (!sameOwner()) return QuantumHandOut.NotNow
        commit(chosen)
        return QuantumHandOut.HandedOut(chosen.address)
    }

    /**
     * A fresh quantum slot checked on chain (iOS `verifiedFreshQuantumSlot()`, `unknownIsTaken`): [probe] gives the first
     * unused slot from at least its argument (null: one couldn't be checked, so nothing is handed out). The probe waits,
     * and meanwhile a payment request or a send's change may take the slot, so it's looked at again: one behind
     * [nextFresh] or [taken] sends the probe on past it. [mark] notes the slot given.
     */
    suspend fun verifiedFreshSlot(
        nextFresh: () -> Int,
        probe: suspend (atLeast: Int) -> Int?,
        address: suspend (Int) -> String?,
        taken: (index: Int, address: String) -> Boolean,
        mark: (Int) -> Unit = {},
    ): QuantumReceiveSlot? {
        var atLeast = 0
        repeat(MAX_TAKEN_SKIPS) {
            val index = probe(atLeast) ?: return null
            val found = address(index) ?: return null
            if (index < nextFresh() || taken(index, found)) {
                atLeast = maxOf(index + 1, nextFresh())
                return@repeat
            }
            mark(index)
            return QuantumReceiveSlot(index, found)
        }
        return null
    }
}
