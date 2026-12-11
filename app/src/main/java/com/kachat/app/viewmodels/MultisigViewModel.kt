package com.kachat.app.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kachat.app.models.KaspaExplorer
import com.kachat.app.repository.AppSettingsRepository
import com.kachat.app.services.AddressActivityNotifier
import com.kachat.app.services.ColdStorageManager
import com.kachat.app.services.ColdStorageSendEngine
import com.kachat.app.services.MultisigManager
import com.kachat.app.services.MultisigSpend
import com.kachat.app.services.NameResolution
import com.kachat.app.services.NameServicesClient
import com.kachat.app.services.WalletService
import com.kachat.app.util.MultisigTransaction
import com.kachat.app.util.MultisigTransactionException
import com.kachat.app.util.StartupSafety
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The multisig screens' way to the app's singletons (iOS 345a03c3 reads `MultisigManager.shared` and its
 * neighbours straight from the views).
 */
@HiltViewModel
class MultisigViewModel @Inject constructor(
    val manager: MultisigManager,
    private val work: MultisigSpendWork,
    private val coldStorageManager: ColdStorageManager,
    private val sendEngine: ColdStorageSendEngine,
    private val nameServices: NameServicesClient,
    private val walletService: dagger.Lazy<WalletService>,
    addressActivityNotifier: AddressActivityNotifier,
    settings: AppSettingsRepository,
) : ViewModel() {

    /** Own addresses whose balance just changed, as Cold Storage's screens reload by. */
    val ownAddressActivity: SharedFlow<Set<String>> = addressActivityNotifier.utxoActivityEvents

    /** Own-address balances changed, no addresses named (iOS `.ownAddressActivity`): the wallet's page reloads on it too. */
    val ownAddressActivityUnfiltered: SharedFlow<Unit> = addressActivityNotifier.ownAddressActivityEvents

    /** Whether an address was ever used; null when that couldn't be read. */
    suspend fun usedState(address: String): Boolean? = walletService.get().spendingAddressUsedState(address)

    /** Which explorer a finished send opens in. */
    val kaspaExplorer: StateFlow<KaspaExplorer> = settings.kaspaExplorer
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), KaspaExplorer.default)

    /** Spends going out now, by id. */
    val sending: StateFlow<Set<String>> = work.sending

    /** An account K already watches with this key is a single-key one: certainly the wrong kpub. */
    suspend fun watchesKey(kpub: String): Boolean = withContext(Dispatchers.IO) {
        runCatching { coldStorageManager.getAccounts().any { it.kpub == kpub } }.getOrDefault(false)
    }

    /** What a typed name points to on every service, .kachat first. */
    suspend fun resolveEverywhere(input: String): List<NameResolution> =
        runCatching { nameServices.resolveEverywhere(input) }.getOrDefault(emptyList())

    suspend fun quotedFeeRate(): Long = sendEngine.fetchQuotedFeeRateSompiPerGram()

    /** Reads what a wallet holds, on its own: other wallets and accounts don't wait for it (iOS 345a03c3,
     *  audit 2026-12-03 L3). */
    fun refresh(walletId: String) = work.inBackground { manager.refresh(walletId); Unit }

    /** [refresh] for every wallet, each on its own. */
    fun refreshAll() = work.inBackground {
        if (MultisigManager.isAvailable) {
            coroutineScope { manager.currentWallets().forEach { wallet -> launch { manager.refresh(wallet.id) } } }
        }
    }

    /** See [MultisigSpendWork.send]. */
    suspend fun send(spend: MultisigSpend): String = work.send(spend)

    /** See [MultisigSpendWork.addSignatures]. */
    suspend fun addSignatures(spendId: String, read: (MultisigTransaction) -> MultisigTransaction) = work.addSignatures(spendId, read)
}

/** Work on a waiting spend that has to be one at a time, whichever screen asks. */
@Singleton
class MultisigSpendWork @Inject constructor(private val manager: MultisigManager) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + StartupSafety.logOnlyHandler("MultisigSpendWork"))
    private val sends = HashMap<String, Deferred<String>>()
    private val merging = Mutex()

    private val _sending = MutableStateFlow<Set<String>>(emptySet())
    val sending: StateFlow<Set<String>> = _sending.asStateFlow()

    /** Runs to its end whatever happens to the screen that asked; a failure is only logged. */
    fun inBackground(block: suspend () -> Unit) {
        scope.launch { block() }
    }

    /** Sends a spend once: a second ask while it's going out waits for the same answer. It runs to its end
     *  whatever happens to the screen that asked. Throws what [MultisigManager.send] threw. */
    suspend fun send(spend: MultisigSpend): String {
        val task = synchronized(sends) {
            sends[spend.id] ?: scope.async(start = CoroutineStart.LAZY) { manager.send(spend) }.also { made ->
                sends[spend.id] = made
                _sending.value = _sending.value + spend.id
                made.invokeOnCompletion {
                    synchronized(sends) {
                        if (sends[spend.id] === made) sends.remove(spend.id)
                        _sending.value = _sending.value - spend.id
                    }
                }
            }
        }
        task.start()
        return task.await()
    }

    /**
     * Adds a reply's signatures to a waiting spend as it is now, so two that come in at the same moment both
     * stay. [read] gets the spend's transaction and gives back the reply, or throws. Throws [MultisigTransactionException] when the reply isn't one for it or has nothing new.
     */
    suspend fun addSignatures(spendId: String, read: (MultisigTransaction) -> MultisigTransaction) = withContext(Dispatchers.Default) {
        merging.withLock {
            val spend = manager.spends.value.firstOrNull { it.id == spendId } ?: return@withLock
            val held = manager.transaction(spend) ?: throw MultisigTransactionException(MultisigTransaction.Failure.NOT_A_REQUEST)
            manager.replace(spend, held.adding(read(held)))
        }
    }
}
