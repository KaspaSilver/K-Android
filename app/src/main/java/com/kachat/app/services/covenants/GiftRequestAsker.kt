package com.kachat.app.services.covenants

import android.content.Context
import android.util.Log
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.kachat.app.R
import com.kachat.app.services.NotificationHelper
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.WalletManager
import com.kachat.app.util.AccountKey
import com.kachat.app.util.KaspaTransactionId
import com.kachat.app.util.StartupSafety
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Someone new asking (iOS b4ca4a7b `GiftRequestAsker`): what the link's pot can do, and the request itself. A pot takes one
 * request every ten minutes from each coin, so a request may wait its turn: the screen counts it down, and one K couldn't
 * finish (K closed) goes out the next time K is open ([resumePending]).
 */
@Singleton
class GiftRequestAsker @Inject constructor(
    @ApplicationContext private val context: Context,
    private val walletManager: WalletManager,
    private val network: CovenantNetwork,
    private val notificationHelper: dagger.Lazy<NotificationHelper>,
) {
    enum class Status { CHECKING, OPEN, CLOSED, UNKNOWN }

    enum class Failure { CLOSED, BUSY, SIGNED_OUT, OWN_LINK, ALREADY_ASKED, PHONE_RECORDS }

    /** [status]'s answer: whether the pot can pay for a request, and when its next turn is (epoch ms) if not now. */
    data class StatusAnswer(val status: Status, val readyAt: Long?)

    /** A request waiting for its turn, kept so it goes out even if K closes: per account, one at a time. */
    data class Pending(val account: String, val owner: String, val message: String, val since: Long)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + StartupSafety.logOnlyHandler(TAG))
    private val running = AtomicBoolean(false)
    private val prefs by lazy { CovenantStore.prefs(context) }

    /** Saved across launches; null when there's none. */
    var pending: Pending?
        get() = decodePending(prefs.getString(PENDING_KEY, null))
        set(value) {
            val editor = prefs.edit()
            if (value == null) editor.remove(PENDING_KEY) else editor.putString(PENDING_KEY, encodePending(value))
            editor.commit()
        }

    private fun signedIn(): String? = if (walletManager.loggedOutFlow.value) null else walletManager.activeAddressFlow.value?.lowercase()

    /** Whether the pot behind a link can pay for a request, and when its next turn is if not now. */
    suspend fun status(link: GiftAskLink): StatusAnswer = withContext(Dispatchers.Default) {
        val pot = GiftRequestPot.fromOwnerAddress(link.address) ?: return@withContext StatusAnswer(Status.UNKNOWN, null)
        val coins = try {
            network.coins(listOf(pot.address))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withContext StatusAnswer(Status.UNKNOWN, null)
        }
        val usable = coins.filter { GiftRequestPot.takesRequests(it) }
        if (usable.isEmpty()) return@withContext StatusAnswer(Status.CLOSED, null)
        val daa = network.virtualDaaScore() ?: return@withContext StatusAnswer(Status.OPEN, null)
        StatusAnswer(Status.OPEN, readyAt(usable, daa))
    }

    /**
     * Whether an address has never received or sent anything: only those can ask (null: couldn't tell). Its history from the
     * Kaspa REST API; when that can't be read (a slow or blocked connection), the node: an address holding nothing counts as
     * new, as the owner's K still tags it by its history (iOS b5b43d9f).
     */
    suspend fun isUnused(address: String): Boolean? {
        network.history(address, 5)?.let { return it.isEmpty() }
        val coins = try {
            network.coins(listOf(address), allowRestFallback = false)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        return coins.isEmpty()
    }

    /**
     * The request, from this account's Chatting Address, waiting for the pot's turn ([onWait] hears when it's expected, as
     * epoch ms, null for now; from any thread) for up to about twelve minutes; past that it stays [pending]. The
     * transaction id once sent. Throws [GiftRequestException], [GiftRequestNoteException] or what the network said.
     */
    suspend fun ask(link: GiftAskLink, message: String, onWait: (Long?) -> Unit = {}): String = withContext(Dispatchers.Default) {
        val pot = GiftRequestPot.fromOwnerAddress(link.address) ?: throw GiftRequestException(Failure.CLOSED)
        val potAddress = pot.address
        val me = signedIn() ?: throw GiftRequestException(Failure.SIGNED_OUT)
        val key = runCatching { walletManager.getPrivateKeyBytes() }.getOrNull()?.takeIf { AccountKey.belongsTo(it, me) }
            ?: throw GiftRequestException(Failure.SIGNED_OUT)
        if (me == pot.ownerAddress.lowercase()) throw GiftRequestException(Failure.OWN_LINK)
        if (GiftRequestPhone.hasAsked(context, potAddress)) throw GiftRequestException(Failure.ALREADY_ASKED)
        val mark = GiftRequestPhone.mark(context, potAddress) ?: throw GiftRequestException(Failure.PHONE_RECORDS)
        val note = GiftRequestNote.make(pot = potAddress, address = me, message = message, mark = mark, key = key)
        val payload = note.sealed(to = pot.owner, senderKey = key)
        if (!running.compareAndSet(false, true)) throw GiftRequestException(Failure.BUSY)
        try {
            pending = Pending(account = me, owner = link.address, message = message, since = System.currentTimeMillis())
            val lost = HashSet<String>()
            val deadline = System.currentTimeMillis() + 12 * 60_000L
            while (System.currentTimeMillis() < deadline) {
                val coins = network.coins(listOf(potAddress)).filter { GiftRequestPot.takesRequests(it) }
                if (coins.isEmpty()) {
                    pending = null
                    throw GiftRequestException(Failure.CLOSED)
                }
                if (signedIn() != me) throw GiftRequestException(Failure.SIGNED_OUT)
                val daa = network.virtualDaaScore() ?: 0L
                val fresh = coins.filter { coinName(it) !in lost }
                // the largest coin old enough for the network: the contract asks GAP, the sequence lock the same; no
                // later, so a bot asking at exactly GAP doesn't always get there first (audit 2026-12-05-2 M7)
                val coin = fresh.filter { isReady(it, daa) }.maxByOrNull { it.utxoEntry.amount }
                if (coin == null) {
                    val next = readyAt(fresh.ifEmpty { coins }, daa)
                    onWait(next)
                    delay(waitMs(next, System.currentTimeMillis()))
                    continue
                }
                onWait(null)
                val transaction = pot.ask(coin, payload)
                val id = KaspaTransactionId.compute(transaction)
                try {
                    // an answer the network already has counts as sent (iOS `acceptedTransactionId(from:)`, in CovenantNetwork.submit)
                    network.submit(transaction, escalateOrphan = false)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // A lost answer isn't a lost race (audit 2026-12-05-2 M5): the pot says whether ours went in.
                    delay(2_000L)
                    val after = try {
                        network.coins(listOf(potAddress))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        emptyList()
                    }
                    if (after.none { it.outpoint.transactionId.equals(id, ignoreCase = true) }) {
                        // the coin is still there: try it again; gone to someone else: the next one
                        if (after.none { coinName(it) == coinName(coin) }) lost += coinName(coin)
                        Log.w(TAG, "A request didn't go: ${e.message}")
                        delay(3_000L)
                        continue
                    }
                }
                GiftRequestPhone.noteAsked(context, potAddress)
                pending = null
                return@withContext id
            }
            throw GiftRequestException(Failure.BUSY)
        } finally {
            running.set(false)
        }
    }

    /** A request that was waiting its turn when K closed: on with it now (on every activation, iOS
     *  ChatService+Conversations). */
    fun resumePending() {
        val saved = pending ?: return
        if (running.get()) return
        val age = System.currentTimeMillis() - saved.since
        if (saved.account != signedIn() || age >= DAY_MS) {
            if (age >= DAY_MS) pending = null
            return
        }
        scope.launch {
            try {
                val id = ask(GiftAskLink(saved.owner), saved.message)
                val title = covenantText(R.string.grcoreb4_request_sent, "Gift Request Sent")
                val body = covenantText(
                    R.string.grcoreb4_request_went_out, "Your gift request went out. If they send you Kaspa, you'll get a notification.",
                )
                // iOS posts it on the thread `GiftRequestManager.threadId`; one per transaction
                if (notificationHelper.get().isAppInForeground) notificationHelper.get().showGiftRequest(title, body, id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: GiftRequestException) {
                if (e.failure == Failure.CLOSED || e.failure == Failure.ALREADY_ASKED) pending = null
            } catch (e: Exception) {
                Log.w(TAG, "A waiting request didn't go: ${e.message}")
            }
        }
    }

    /** Delete Account: a request of [wallet]'s still waiting its turn goes with it (iOS b4ca4a7b WalletManager). */
    fun removeAllData(wallet: String) {
        if (pending?.account.equals(wallet, ignoreCase = true)) pending = null
    }

    companion object {
        private const val TAG = "GiftRequestAsker"
        const val PENDING_KEY = "kachat_gift_request_pending_v1"
        private const val DAY_MS = 86_400_000L

        /** Old enough for the contract's GAP and the sequence lock. */
        internal fun isReady(coin: UtxoEntry, daa: Long): Boolean = daa >= coin.utxoEntry.blockDaaScore + GiftRequestPot.GAP + 1

        /** When the first of these coins can be asked with (epoch ms; ten DAA a second): null for now. */
        internal fun readyAt(coins: List<UtxoEntry>, daa: Long, now: Long = System.currentTimeMillis()): Long? {
            val wait = coins.minOfOrNull { coin ->
                val ready = coin.utxoEntry.blockDaaScore + GiftRequestPot.GAP + 1
                if (ready > daa) ready - daa else 0L
            } ?: 0L
            return if (wait == 0L) null else now + wait * 100L
        }

        /** How long to wait before looking again: until the next turn, between 2 and 20 seconds (3 when unknown). */
        internal fun waitMs(next: Long?, now: Long): Long = (next?.let { it - now } ?: 3_000L).coerceIn(2_000L, 20_000L)

        internal fun encodePending(pending: Pending): String = JsonObject().apply {
            addProperty("account", pending.account)
            addProperty("owner", pending.owner)
            addProperty("message", pending.message)
            addProperty("since", pending.since)
        }.toString()

        internal fun decodePending(text: String?): Pending? {
            if (text.isNullOrEmpty()) return null
            return runCatching {
                val o = JsonParser.parseString(text).asJsonObject
                Pending(o.get("account").asString, o.get("owner").asString, o.get("message").asString, o.get("since").asLong)
            }.getOrNull()
        }
    }
}

/** What stopped a gift request; [message] is the localized reason (iOS `GiftRequestAsker.Failure.errorDescription`). */
class GiftRequestException(val failure: GiftRequestAsker.Failure) : IllegalStateException() {
    override val message: String
        get() = when (failure) {
            GiftRequestAsker.Failure.CLOSED -> covenantText(R.string.grui_b4_not_accepting, "This link isn't accepting requests right now.")
            GiftRequestAsker.Failure.BUSY -> covenantText(R.string.grcoreb4_busy, "Lots of people are asking right now. Try again in a minute.")
            GiftRequestAsker.Failure.SIGNED_OUT -> covenantText(R.string.covcorebb_sign_in_again, "Sign in again to do this.")
            GiftRequestAsker.Failure.OWN_LINK -> covenantText(R.string.grcoreb4_own_link, "This is your own gift request link.")
            GiftRequestAsker.Failure.ALREADY_ASKED ->
                covenantText(R.string.grcoreb4_already_asked, "You've already asked for a gift with this link.")
            GiftRequestAsker.Failure.PHONE_RECORDS ->
                covenantText(R.string.grcoreb4_phone_records, "K couldn't read this phone's records. Unlock your phone and try again.")
        }
}
