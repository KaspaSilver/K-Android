package com.kachat.app.services

import org.bitcoinj.crypto.DeterministicKey

/**
 * The signed-in account's spending and quantum chain nodes (m/44'/111111'/1'/0 and m/22'/111111'/0'/0), held in memory
 * only and for a minute at most (iOS 1c54aa68 `DerivedNodeCache`, audit 2026-12-10-2 L11): every spending key, address
 * and sweep worked the seed out again (PBKDF2). Never written anywhere. Gone a minute after it was kept, not only when
 * next asked for, and at once when K goes to the background (audit 2026-12-10-3 R6); [reset] at Log Out, a switch and
 * Delete Account (`WalletManager.clearIdentityKeyCache`), as [com.kachat.app.services.covenants.CovenantKeys]' root is.
 */
internal class DerivedNodeCache(
    private val lifetimeMs: Long = LIFETIME_MS,
    private val now: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    /** Runs [action] after [delayMs]; the default posts to the main thread. Null for tests: nothing scheduled. */
    private val schedule: ((delayMs: Long, action: () -> Unit) -> Unit)? = ::postDelayed,
) {
    enum class Chain { SPENDING, QUANTUM }

    private class Held(val owner: String, val node: DeterministicKey, val at: Long)

    private val held = HashMap<Chain, Held>()
    @Volatile private var watchingBackground = false

    /** [owner]'s node of [chain], if kept within the last minute. */
    @Synchronized
    fun node(chain: Chain, owner: String): DeterministicKey? {
        val entry = held[chain] ?: return null
        if (entry.owner != owner || now() - entry.at >= lifetimeMs) {
            held.remove(chain)
            return null
        }
        return entry.node
    }

    fun keep(chain: Chain, owner: String, node: DeterministicKey) {
        val at = now()
        synchronized(this) { held[chain] = Held(owner, node, at) }
        val schedule = schedule ?: return
        schedule(lifetimeMs) {
            synchronized(this) { if (held[chain]?.at == at) held.remove(chain) }
        }
        if (!watchingBackground) {
            watchingBackground = true
            schedule(0L) { watchBackground() }
        }
    }

    @Synchronized
    fun reset() {
        held.clear()
    }

    private fun watchBackground() {
        runCatching {
            androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(
                androidx.lifecycle.LifecycleEventObserver { _, event ->
                    if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) reset()
                }
            )
        }
    }

    companion object {
        const val LIFETIME_MS = 60_000L

        private fun postDelayed(delayMs: Long, action: () -> Unit) {
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(action, delayMs)
        }
    }
}
