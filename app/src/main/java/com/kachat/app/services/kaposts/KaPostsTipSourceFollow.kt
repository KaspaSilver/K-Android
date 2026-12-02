package com.kachat.app.services

import android.content.Context
import android.util.Log
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@EntryPoint
@InstallIn(SingletonComponent::class)
interface KaPostsTipSourceFollowDeps {
    fun settings(): com.kachat.app.repository.AppSettingsRepository
}

/**
 * Tips From follows a quantum source's change slot (iOS 46bde0ad `followQuantumChange` /
 * `KaPostsTipSourceStore.followChange`, audit 2026-12-01-2 M4). A quantum (KIP-22) source spends
 * every coin and puts its key on chain, with the change on a fresh quantum slot: left behind, the
 * next instant tip failed on an empty address, and anything sent there later sat behind a public
 * key. The chat's Send KAS, which starts from Tips From, did the same.
 */
object KaPostsTipSourceFollow {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Tips From's index after a send from [fromIndex] put its change on [toIndex]: [toIndex] when
     * Tips From ([stored]) was [fromIndex] and [toIndex] is a quantum slot, else null (unchanged).
     */
    fun followed(stored: Int?, fromIndex: Int, toIndex: Int): Int? {
        if (fromIndex < 0 || fromIndex == toIndex || !WalletManager.isQuantumIndex(toIndex)) return null
        return if (stored == fromIndex) toIndex else null
    }

    /**
     * A send from quantum spending slot [fromIndex] of [owner] (the account it was sent from) was
     * taken, and its change landed on [toIndex], now revealed: [owner]'s Tips From moves there
     * when it was [fromIndex]. Only for a quantum source: a regular one keeps its address.
     */
    fun followQuantumChange(context: Context, owner: String?, fromIndex: Int, toIndex: Int) {
        if (owner.isNullOrEmpty() || !WalletManager.isQuantumIndex(fromIndex)) return
        if (followed(fromIndex, fromIndex, toIndex) == null) return
        val settings = runCatching {
            dagger.hilt.android.EntryPointAccessors
                .fromApplication(context.applicationContext, KaPostsTipSourceFollowDeps::class.java)
                .settings()
        }.getOrNull() ?: return
        scope.launch {
            try {
                settings.followKaPostsTipSource(owner, fromIndex, toIndex)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("KaPostsTipSource", "Tips From couldn't follow the change slot", e)
            }
        }
    }
}
