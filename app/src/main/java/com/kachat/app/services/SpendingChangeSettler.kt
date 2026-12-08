package com.kachat.app.services

import android.content.Context
import android.util.Log
import com.kachat.app.repository.AppSettingsRepository
import com.kachat.app.services.kachatnames.KachatNamesRegistry
import com.kachat.app.services.kachatnames.KachatOwnedNamesCache
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What happens to Manage Addresses after a send from a spending address put its change on a fresh
 * slot (iOS 46bde0ad `ChatService.settleSpendingChange`, `WalletManager.replaceSpendingAddress`;
 * owner, 2026-12-01: "It should only add an address to my list if I explicitly added one").
 *
 * Emptied, the source is replaced by the new address: shown, named after it, the primary and Tips
 * From moved, the source hidden as a receive address waiting for a payment. Not emptied (a
 * quantum source leaving coins past its cap), both stay shown; a quantum Tips From follows its
 * key-revealing spend (audit 2026-12-01-2 M4). Cold Storage never comes here. Every write goes to
 * the account the send started on ([owner]), whichever is active by now, and nowhere once it was
 * removed (IOS-109 / AND-056).
 */
@Singleton
class SpendingChangeSettler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val walletManager: WalletManager,
    private val nodePoolManager: NodePoolManager,
    private val settings: AppSettingsRepository,
    private val tokenWallet: dagger.Lazy<com.kachat.app.services.tokens.TokenWallet>,
) {
    /**
     * A send from spending address [sourceIndex] was accepted and its change landed on the fresh
     * slot [changeIndex]. [sourceAddress] and [spentOutpoints] (the send's inputs, "txid:index"):
     * the replacement reads the source once more and keeps it shown if Kaspa is still there
     * (audit 2026-12-01-3 S3). [primaryFollows]: the primary moves to the change even when the
     * source wasn't emptied (a quantum primary's spend).
     */
    suspend fun settle(
        sourceIndex: Int,
        changeIndex: Int,
        sourceEmptied: Boolean,
        owner: String?,
        primaryFollows: Boolean = false,
        sourceAddress: String? = null,
        spentOutpoints: Set<String> = emptySet(),
    ) {
        if (owner.isNullOrEmpty()) return
        if (sourceEmptied) {
            replaceSpendingAddress(sourceIndex, changeIndex, owner, sourceAddress, spentOutpoints)
            followTipsFrom(sourceIndex, changeIndex, owner)
            return
        }
        walletManager.revealSpendingAddress(owner, changeIndex)
        if (primaryFollows) walletManager.setSpendingAddressIndex(owner, changeIndex)
        if (WalletManager.isQuantumIndex(sourceIndex)) followTipsFrom(sourceIndex, changeIndex, owner)
    }

    /**
     * The new address takes the emptied one's place (iOS 46bde0ad `replaceSpendingAddress`). The
     * old one stays shown (audit 2026-12-01-3 S3) when it holds a .kachat name or kUSDT (covenant
     * coins, never in the send's own coin list, so "emptied" can't see them), when that can't be
     * told (kUSDT for an account that isn't the active one), or when a fresh read still finds
     * Kaspa on it beyond [spentOutpoints] and the coins sends from this app hold. A read that
     * fails leaves the hide to the waiting set: a reserved coin whose send never lands is
     * unreserved after its time and brings the address back on the next live read.
     */
    suspend fun replaceSpendingAddress(
        oldIndex: Int,
        newIndex: Int,
        owner: String,
        oldAddress: String? = null,
        spentOutpoints: Set<String> = emptySet(),
    ) {
        if (oldIndex == newIndex || oldIndex < 0 || newIndex < 0 || !walletManager.accountStillSaved(owner)) return
        // the old address as the send knew it; derived here only for the active account
        val sourceAddress = oldAddress ?: if (walletManager.getActiveAccount()?.address == owner) {
            runCatching { walletManager.deriveSpendingAddress(oldIndex) }.getOrNull()
        } else null
        walletManager.revealSpendingAddress(owner, newIndex)
        if (!walletManager.accountStillSaved(owner)) return
        var hidesOld = !mustKeepReplacedAddressShown(oldIndex, sourceAddress, owner)
        if (hidesOld && sourceAddress != null) {
            val fresh = try {
                nodePoolManager.getUtxosByAddress(sourceAddress)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            // the send's own inputs and every coin a send from this app holds count as gone (the
            // node lists them until the spend is in a block); anything else is Kaspa still there
            if (fresh != null && fresh.isNotEmpty() &&
                !SourceEmptiedRule.emptiesSource(fresh, spentOutpoints) { OutpointReservations.shared.isReserved(it.outpoint) }
            ) {
                Log.i(TAG, "Replaced address still holds Kaspa: kept shown")
                hidesOld = false
            }
        }
        walletManager.applySpendingReplacement(owner, oldIndex, newIndex, hidesOld)
    }

    /**
     * Whether a source a send emptied must stay on Manage Addresses (iOS 46bde0ad
     * `mustKeepReplacedAddressShown`, audit 2026-12-01-3 S3), as Manage Addresses' one-time tidy
     * keeps them: it holds a .kachat name, or it holds or is listed for kUSDT. Only what's on the
     * phone is read: the name from the saved identity and Your Usernames' saved names, kUSDT from
     * Manage kUSDT's list, the last balances and the token history. kUSDT is known only for the
     * active account, so for another one the address is kept.
     */
    private fun mustKeepReplacedAddressShown(index: Int, address: String?, owner: String): Boolean {
        // only a regular (P2PK) address holds a name or kUSDT
        if (WalletManager.isQuantumIndex(index)) return false
        if (address != null) {
            val key = KachatNamesRegistry.keyOf(address)
            if (key != null) {
                if (KachatNamesRegistry.cachedIdentityOf(address)?.label != null) return true
                for (saved in listOf(KachatOwnedNamesCache.load(context, owner), KachatOwnedNamesCache.load(context, address))) {
                    if (saved?.names?.any { it.owner.contentEquals(key) } == true) return true
                }
            }
        }
        if (walletManager.getActiveAccount()?.address != owner) return true
        return runCatching { tokenWallet.get().possibleHoldingIndices() }.getOrDefault(emptySet()).contains(index)
    }

    /**
     * A send from the Tips From address put its change on a fresh quantum slot: Tips From moves
     * there with the coins (iOS 46bde0ad `KaPostsTipSourceStore.followChange`, audit
     * 2026-12-01-2 M4). Only when [owner]'s Tips From is [oldIndex].
     */
    private suspend fun followTipsFrom(oldIndex: Int, newIndex: Int, owner: String) {
        // one edit, with the rule [KaPostsTipSourceFollow.followed]: a second follow of the same
        // send (the quantum path's own call) changes nothing
        try {
            settings.followKaPostsTipSource(owner, oldIndex, newIndex)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Tips From didn't follow the change: ${e.message}")
        }
    }

    private companion object {
        const val TAG = "SpendingChangeSettler"
    }
}
