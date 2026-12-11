package com.kachat.app.services

import android.content.Context
import android.util.Log
import com.kachat.app.services.database.KaChatDatabase
import com.kachat.app.util.KaspaSignatureVerifier
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Show now, check later (iOS 1c54aa68 `UnverifiedSenders`, audits 2026-12-10-6 S1 and 2026-12-10-7).
 *
 * Incoming 1:1 rows from the last day whose sender only the message indexer (or, for a payment
 * the REST answer couldn't settle, the indexer's sender) named. 1:1 messages carry no sender
 * signature, so only the transaction's own inputs prove who sent one. Such a row is filed and
 * shown at once, like any other, and checked here afterwards against the REST API. The check only
 * ever tags the bubble: it never removes, hides, holds or rewrites a row, and it never says someone
 * else sent it - a REST server could fake that, so there is no "forged" verdict and no red or
 * delete path.
 * - proven (the contact signed an input): the tag goes, and the txId is remembered this run;
 * - not proven: "Sender not verified", only once settled: a definite answer naming only others'
 *   inputs, a transaction too big to check, or [MAX_UNKNOWN] unknown answers;
 * - until then: "Checking sender…", tried again on a backoff.
 */
object UnverifiedSenders {
    enum class RowState { OPEN, SETTLED }

    /** What a 1:1 bubble shows under itself. Ordered: [NOT_VERIFIED] is the worse of the two. */
    enum class Tag { CHECKING, NOT_VERIFIED }

    /** What the background check says (never "someone else sent it"). */
    enum class Verdict { PROVEN, NOT_PROVEN, UNKNOWN }

    data class Entry(
        val txId: String,
        val contact: String,
        val filedAtMs: Long,
        /** The message's own time (ms), 0 when unknown. */
        val blockTimeMs: Long,
        val attempts: Int = 0,
        val nextTryAtMs: Long = filedAtMs,
        val state: RowState = RowState.OPEN,
    ) {
        /** The message's time, never later than when it was filed, so a future-dated row still
         *  expires a day after filing. */
        val timeMs: Long get() = if (blockTimeMs > 0) minOf(blockTimeMs, filedAtMs) else filedAtMs
    }

    /** What the open chat's bubbles need about one row. */
    data class Info(val contact: String, val timeMs: Long, val state: RowState)

    /** At most this many rows saved per account. */
    const val CAP = 500
    const val PROVEN_CAP = 5_000
    /** At most this many transactions read per pass, this many at a time. */
    const val PER_PASS = 10
    const val CONCURRENCY = 3
    /** A transaction with more inputs than this isn't verified: settled as not proven. */
    const val MAX_INPUTS = 40
    /** Unknown answers before a row is settled as "Sender not verified". */
    const val MAX_UNKNOWN = 6
    /** Waits before a row is checked again after an unknown answer; the last repeats. */
    val BACKOFF_MS = longArrayOf(30_000, 60_000, 120_000, 300_000, 600_000)
    /** Only messages this recent are noted, tagged and checked. */
    const val RECENT_WINDOW_MS = 24L * 60 * 60 * 1000
    /** Coming back to K checks again at once only rows this young. */
    const val FRESH_WINDOW_MS = 10L * 60 * 1000

    /** Whether a message of [timeMs] is younger than [window] (a time ahead of the clock counts as young). */
    fun isWithin(timeMs: Long, window: Long, nowMs: Long): Boolean = nowMs <= timeMs || nowMs - timeMs < window

    /**
     * The txId (lowercased) -> row of the signed-in account, for the chat screen. A bubble shows a
     * tag only for its own chat's rows ([tag]).
     */
    private val _info = MutableStateFlow<Map<String, Info>>(emptyMap())
    val info: StateFlow<Map<String, Info>> = _info.asStateFlow()

    internal fun publish(map: Map<String, Info>) {
        if (_info.value != map) _info.value = map
    }

    /** The bubble's tag for an incoming message of [contact]'s chat, for a day: "Checking sender…"
     *  until it's settled, "Sender not verified" once settled as not proven, nothing once proven.
     *  Never from time passing alone. */
    fun tag(info: Map<String, Info>, txId: String, contact: String, nowMs: Long = System.currentTimeMillis()): Tag? {
        if (info.isEmpty()) return null
        val row = info[txId.lowercase()] ?: return null
        if (!row.contact.equals(contact, ignoreCase = true)) return null
        if (!isWithin(row.timeMs, RECENT_WINDOW_MS, nowMs)) return null
        return if (row.state == RowState.SETTLED) Tag.NOT_VERIFIED else Tag.CHECKING
    }

    /** A multi-part voice note or photo shows the worst of its parts' tags. */
    fun worst(tags: List<Tag?>): Tag? = tags.filterNotNull().maxByOrNull { it.ordinal }

    /**
     * The verdict of one REST read (no previous transactions looked up): the answer's id is the one
     * asked for, every input carries a signature script, every signature checked verified, and one
     * verified input is the contact's (proven); the same with verified inputs only of others, or
     * more than [MAX_INPUTS] inputs (not proven); anything else unknown. [check] is only computed
     * when the shape allows it.
     */
    suspend fun verdict(
        askedTxId: String,
        answeredTxId: String,
        signatureScripts: List<String?>,
        contact: String,
        check: suspend () -> KaspaSignatureVerifier.ReceivedCheck,
    ): Verdict {
        if (!answeredTxId.equals(askedTxId, ignoreCase = true)) return Verdict.UNKNOWN
        if (signatureScripts.isEmpty() || signatureScripts.any { it.isNullOrEmpty() }) return Verdict.UNKNOWN
        // too many to verify on a phone: settled as not proven, nothing verified
        if (signatureScripts.size > MAX_INPUTS) return Verdict.NOT_PROVEN
        val details = check()
        // Invalid (a failed or malformed signature) proves nobody: unknown here
        if (details.check != KaspaSignatureVerifier.SignatureCheck.Valid || details.verifiedOthers.isEmpty()) return Verdict.UNKNOWN
        return if (contact.lowercase() in details.verifiedOthers) Verdict.PROVEN else Verdict.NOT_PROVEN
    }

    /** One account's rows; pure (the caller supplies the clock and holds the lock). */
    class Book {
        val entries = HashMap<String, Entry>()
        private val provenKeys = HashSet<String>()

        /** Notes [txId] as shown but not yet checked. False when it's already noted, proven this
         *  run, or over a day old. */
        fun note(txId: String, contact: String, blockTimeMs: Long, nowMs: Long): Boolean {
            val key = txId.lowercase()
            if (entries.containsKey(key) || key in provenKeys) return false
            val entry = Entry(txId, contact, filedAtMs = nowMs, blockTimeMs = blockTimeMs)
            if (!isWithin(entry.timeMs, RECENT_WINDOW_MS, nowMs)) return false
            entries[key] = entry
            if (entries.size > CAP + 50) trimToCap()
            return true
        }

        /** The oldest messages go first. */
        fun trimToCap() {
            if (entries.size <= CAP) return
            entries.entries.sortedBy { it.value.timeMs }.take(entries.size - CAP).map { it.key }.forEach { entries.remove(it) }
        }

        /** Drops rows over a day old, then trims to [CAP]. */
        fun prune(nowMs: Long) {
            entries.entries.removeAll { !isWithin(it.value.timeMs, RECENT_WINDOW_MS, nowMs) }
            trimToCap()
        }

        fun remove(txId: String): Boolean = entries.remove(txId.lowercase()) != null

        /** The contact signed it: the tag goes, and it's never noted again this run. */
        fun markProven(txId: String) {
            val key = txId.lowercase()
            if (provenKeys.size >= PROVEN_CAP) provenKeys.clear()
            provenKeys += key
            entries.remove(key)
        }

        /** A definite answer that doesn't prove the contact: "Sender not verified", no more checks. */
        fun settleNotProven(txId: String) {
            val key = txId.lowercase()
            val entry = entries[key]?.takeIf { it.state == RowState.OPEN } ?: return
            entries[key] = entry.copy(state = RowState.SETTLED)
        }

        /** One more unknown answer: later on the backoff, or settled after [MAX_UNKNOWN]. */
        fun recordUnknown(txId: String, nowMs: Long) {
            val key = txId.lowercase()
            val entry = entries[key]?.takeIf { it.state == RowState.OPEN } ?: return
            val attempts = entry.attempts + 1
            entries[key] = if (attempts >= MAX_UNKNOWN) {
                entry.copy(attempts = attempts, state = RowState.SETTLED)
            } else {
                entry.copy(attempts = attempts, nextTryAtMs = nowMs + BACKOFF_MS[minOf(attempts - 1, BACKOFF_MS.size - 1)])
            }
        }

        /** K came back: rows under ten minutes old may be checked again on the next pass; older ones
         *  keep their backoff. */
        fun retryFreshRowsSoon(nowMs: Long) {
            for ((key, entry) in entries.toList()) {
                if (entry.state == RowState.OPEN && isWithin(entry.timeMs, FRESH_WINDOW_MS, nowMs)) {
                    entries[key] = entry.copy(nextTryAtMs = nowMs)
                }
            }
        }

        private fun isCheckable(entry: Entry, nowMs: Long) =
            entry.state == RowState.OPEN && isWithin(entry.timeMs, RECENT_WINDOW_MS, nowMs)

        fun hasRowsToCheck(nowMs: Long): Boolean = entries.values.any { isCheckable(it, nowMs) }

        fun hasDueRows(nowMs: Long): Boolean = entries.values.any { isCheckable(it, nowMs) && it.nextTryAtMs <= nowMs }

        /** The next rows to check now: the open chat's, newest first, then the rest, newest first. */
        fun dueBatch(activeContact: String?, limit: Int, nowMs: Long): List<Entry> {
            val open = activeContact?.lowercase()
            return entries.values.filter { isCheckable(it, nowMs) && it.nextTryAtMs <= nowMs }
                .sortedWith(
                    compareByDescending<Entry> { open != null && it.contact.lowercase() == open }
                        .thenByDescending { it.timeMs }
                )
                .take(limit)
        }

        fun infoMap(): Map<String, Info> = entries.mapValues { Info(it.value.contact, it.value.timeMs, it.value.state) }

        fun toJson(): String = Gson().toJson(
            entries.mapValues { (_, e) -> Saved(e.contact, e.filedAtMs, e.blockTimeMs, e.attempts, e.state.ordinal) }
        )

        /** One saved row: contact, when filed, the message's time, unknown answers, state. */
        internal data class Saved(val contact: String, val filedAt: Long, val blockTime: Long, val attempts: Int, val state: Int)

        companion object {
            /** Reads saved rows, keeping only those under a day old; an unreadable entry is skipped. */
            fun fromJson(json: String?, nowMs: Long): Book {
                val book = Book()
                if (json.isNullOrEmpty()) return book
                val root: Map<String, Saved?> = runCatching {
                    Gson().fromJson<Map<String, Saved?>>(json, object : TypeToken<Map<String, Saved?>>() {}.type)
                }.getOrNull() ?: return book
                for ((key, saved) in root) {
                    // Gson leaves a missing field null whatever its Kotlin type
                    val contact = (saved?.contact as String?)?.takeIf { it.isNotEmpty() } ?: continue
                    val filed = saved.filedAt.takeIf { it >= 0 } ?: continue
                    // an unknown state isn't a state: checked again from the start
                    val state = RowState.values().getOrNull(saved.state)
                    val entry = Entry(
                        txId = key, contact = contact, filedAtMs = filed, blockTimeMs = saved.blockTime,
                        attempts = if (state == null) 0 else saved.attempts.coerceAtLeast(0),
                        nextTryAtMs = nowMs, state = state ?: RowState.OPEN,
                    )
                    if (isWithin(entry.timeMs, RECENT_WINDOW_MS, nowMs)) book.entries[key.lowercase()] = entry
                }
                book.trimToCap()
                return book
            }
        }
    }
}

/**
 * The paced background check (iOS 1c54aa68 `scheduleSenderVerification` / `senderVerificationLoop`):
 * one pass per [ForegroundBeat] while K is in front and a row is due, at most
 * [UnverifiedSenders.PER_PASS] transactions read from the REST API, [UnverifiedSenders.CONCURRENCY]
 * at a time, the signatures checked off the main thread. A new row gets an early pass 3 s later
 * when no pass ran within the last beat. Rows are saved per account
 * (`kachat_unverified_senders_<account>`).
 */
@Singleton
class UnverifiedSenderChecker @Inject constructor(
    @ApplicationContext context: Context,
    private val networkService: NetworkService,
    private val walletManager: WalletManager,
    private val notificationHelper: NotificationHelper,
    private val database: KaChatDatabase,
) {
    private val prefs = context.getSharedPreferences("kachat_unverified_senders", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private var owner: String? = null
    private var book = UnverifiedSenders.Book()
    private var runJob: Job? = null
    private var saveJob: Job? = null
    @Volatile private var inPass = false
    @Volatile private var lastPassAtMs = 0L
    @Volatile private var earlyPending = false

    init {
        // Coming back checks the youngest rows again on the next pass; older ones keep their
        // backoff. Nothing runs in the background.
        scope.launch {
            notificationHelper.appForegroundFlow.collect { inFront ->
                if (!inFront) return@collect
                val account = currentAccount() ?: return@collect
                synchronized(lock) {
                    ensureLoaded(account)
                    book.retryFreshRowsSoon(System.currentTimeMillis())
                }
                schedule(early = false)
            }
        }
    }

    private fun currentAccount(): String? =
        if (walletManager.isLoggedOut) null
        else runCatching { walletManager.getAddress() }.getOrNull()?.takeIf { it.isNotBlank() }?.lowercase()

    private fun key(account: String) = "kachat_unverified_senders_${account.lowercase()}"

    /** Loads [account]'s saved rows when another account's (or none) are in memory. Under [lock]. */
    private fun ensureLoaded(account: String) {
        val lowered = account.lowercase()
        if (owner == lowered) return
        flushSaveLocked()
        owner = lowered
        book = UnverifiedSenders.Book.fromJson(prefs.getString(key(lowered), null), System.currentTimeMillis())
        UnverifiedSenders.publish(book.infoMap())
    }

    private fun changedLocked() {
        UnverifiedSenders.publish(book.infoMap())
        val account = owner ?: return
        if (saveJob?.isActive == true) return
        // at most one write every 5 s
        saveJob = scope.launch {
            delay(5_000)
            synchronized(lock) { if (owner == account) writeLocked(account) }
        }
    }

    private fun flushSaveLocked() {
        val pending = saveJob ?: return
        saveJob = null
        pending.cancel()
        owner?.let { writeLocked(it) }
    }

    private fun writeLocked(account: String) {
        book.prune(System.currentTimeMillis())
        if (book.entries.isEmpty()) prefs.edit().remove(key(account)).apply()
        else prefs.edit().putString(key(account), book.toJson()).apply()
    }

    /** An incoming 1:1 row from the last day just filed on someone else's word: its sender is
     *  checked afterwards. Your own notes and sends aren't. */
    fun note(txId: String, contact: String, blockTimeMs: Long, myAddress: String) {
        if (txId.isBlank() || txId.startsWith("pending_") || contact.equals(myAddress, ignoreCase = true)) return
        if (currentAccount() != myAddress.lowercase()) return
        val added = synchronized(lock) {
            ensureLoaded(myAddress)
            book.note(txId, contact, blockTimeMs, System.currentTimeMillis()).also { if (it) changedLocked() }
        }
        if (added) schedule(early = true)
    }

    /** Delete Account: the account's rows. */
    fun removeAll(account: String) {
        synchronized(lock) {
            if (owner == account.lowercase()) {
                saveJob?.cancel()
                saveJob = null
                owner = null
                book = UnverifiedSenders.Book()
                UnverifiedSenders.publish(emptyMap())
            }
        }
        prefs.edit().remove(key(account)).apply()
    }

    /** Makes sure the checking loop runs while K is in front. [early]: a new row, checked 3 s from
     *  now when no pass ran within the last beat (one such pass per beat); else on the next beat. */
    fun schedule(early: Boolean) {
        if (!notificationHelper.isAppInForeground || currentAccount() == null) return
        synchronized(lock) {
            // a pass reading now: the running loop takes the new rows on its next beat
            if (inPass) return
            val now = System.currentTimeMillis()
            if (early && !earlyPending && (lastPassAtMs == 0L || now - lastPassAtMs >= ForegroundBeat.intervalMs)) {
                earlyPending = true
                // the loop is only ever sleeping here (a pass sets inPass before any suspension)
                runJob?.cancel()
                runJob = scope.launch { loop(firstWaitMs = 3_000) }
                return
            }
            if (runJob?.isActive == true) return
            runJob = scope.launch { loop(firstWaitMs = null) }
        }
    }

    /** One pass per beat while K is in front and a row is due, never two back to back (at least
     *  half a beat apart). Ends when K isn't in front or no row is left to check. */
    private suspend fun loop(firstWaitMs: Long?) {
        var wait = firstWaitMs
        while (true) {
            if (wait != null) delay(wait) else ForegroundBeat.sleepUntilNextBeat(offsetMs = 2_500)
            wait = null
            earlyPending = false
            if (!notificationHelper.isAppInForeground) return
            val wallet = currentAccount() ?: return
            val now = System.currentTimeMillis()
            synchronized(lock) {
                ensureLoaded(wallet)
                if (!book.hasRowsToCheck(now)) return
            }
            if (lastPassAtMs != 0L && now - lastPassAtMs < ForegroundBeat.intervalMs / 2) continue
            if (!synchronized(lock) { book.hasDueRows(now) }) continue
            inPass = true
            try {
                pass(wallet)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Sender check pass failed: ${e.javaClass.simpleName}")
            } finally {
                inPass = false
                lastPassAtMs = System.currentTimeMillis()
            }
        }
    }

    private suspend fun pass(wallet: String) {
        val batch = synchronized(lock) {
            book.dueBatch(notificationHelper.currentContactId, UnverifiedSenders.PER_PASS, System.currentTimeMillis())
        }
        if (batch.isEmpty()) return
        // A row no longer in its chat (deleted, moved, its chat gone) isn't read for; its tag is forgotten.
        val toCheck = batch.filter { entry ->
            val row = database.messageDao().getById(entry.txId, wallet)
            val here = row != null && row.contactId.equals(entry.contact, ignoreCase = true) && row.direction == "received"
            if (!here) synchronized(lock) { if (owner == wallet && book.remove(entry.txId)) changedLocked() }
            here
        }
        if (toCheck.isEmpty() || currentAccount() != wallet) return
        val api = networkService.kaspaRestApi.value
        val permits = Semaphore(UnverifiedSenders.CONCURRENCY)
        val verdicts = kotlinx.coroutines.coroutineScope {
            toCheck.map { entry ->
                async { permits.withPermit { entry.txId to verdictFor(api, entry.txId, entry.contact, wallet) } }
            }.awaitAll()
        }
        if (currentAccount() != wallet) return
        val now = System.currentTimeMillis()
        synchronized(lock) {
            if (owner != wallet) return
            for ((txId, verdict) in verdicts) {
                when (verdict) {
                    UnverifiedSenders.Verdict.UNKNOWN -> book.recordUnknown(txId, now)
                    UnverifiedSenders.Verdict.PROVEN -> book.markProven(txId)
                    UnverifiedSenders.Verdict.NOT_PROVEN -> book.settleNotProven(txId)
                }
            }
            changedLocked()
        }
    }

    private suspend fun verdictFor(api: KaspaRestApi?, txId: String, contact: String, wallet: String): UnverifiedSenders.Verdict {
        api ?: return UnverifiedSenders.Verdict.UNKNOWN
        val tx = try {
            api.getTransactionWithInputAddresses(txId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return UnverifiedSenders.Verdict.UNKNOWN
        return UnverifiedSenders.verdict(
            askedTxId = txId,
            answeredTxId = tx.transactionId,
            signatureScripts = tx.inputs.map { it.signatureScript as String? },
            contact = contact,
        ) {
            withContext(Dispatchers.Default) {
                KaspaSignatureVerifier.checkReceivedTransaction(tx, wallet) { _, _ -> null }
            }
        }
    }

    private companion object {
        const val TAG = "UnverifiedSenders"
    }
}
