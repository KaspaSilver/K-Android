package com.kachat.app.services

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.google.gson.Gson
import com.kachat.app.models.PortfolioEntity
import com.kachat.app.models.PortfolioFeeRecord
import com.kachat.app.models.PortfolioTransactionEntity
import com.kachat.app.services.database.KaChatDatabase
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where a wallet's portfolios are saved (iOS `PortfolioLedgerStore`). Every portfolio and
 * ledger-row write goes through here: a portfolio or row that is new, or changed in anything but
 * its stamp, is stamped `updatedAtMillis` now - centrally, at save, as iOS's
 * `PortfolioLedgerStore.stamped`. The seed "Portfolio 1" is written unstamped ([insertSeed]).
 *
 * Portfolios stay on the phone: KaChat's Nextcloud backs up contacts only (iOS 148a5331), so
 * nothing here marks a backup or records deletions for one, as KaPay's copy did.
 *
 * Also holds the per-wallet fee list (network fees an imported address paid, iOS 61eff0f): one
 * JSON list per wallet in SharedPreferences, the keys unchanged from KaPay's.
 */
@Singleton
class PortfolioLedgerStore @Inject constructor(
    @ApplicationContext context: Context,
    private val database: KaChatDatabase,
) {
    private val gson = Gson()

    /** Every portfolio and row write, one at a time, so two saves never interleave. */
    private val writeMutex = Mutex()

    // -------------------------------------------------------------------------
    // Portfolios
    // -------------------------------------------------------------------------

    /** Saves [rows]: each one new or changed (anything but its stamp) is stamped now. */
    suspend fun savePortfolios(rows: List<PortfolioEntity>) = writeMutex.withLock {
        if (rows.isEmpty()) return@withLock
        val dao = database.portfolioDefinitionDao()
        val now = System.currentTimeMillis()
        val changed = rows.mapNotNull { row ->
            val stored = dao.getById(row.id)
            if (stored != null && stored.copy(updatedAtMillis = null) == row.copy(updatedAtMillis = null)) null
            else row.copy(updatedAtMillis = now)
        }
        if (changed.isEmpty()) return@withLock
        dao.insertAll(changed)
        changed.map { it.walletAddress }.distinct().forEach(::markPortfolioListSaved)
        noteChanged()
    }

    /** A wallet's first "Portfolio 1": never stamped, so it stays a seed until it is touched. */
    suspend fun insertSeed(seed: PortfolioEntity) = writeMutex.withLock {
        database.portfolioDefinitionDao().insert(seed.copy(updatedAtMillis = null))
        markPortfolioListSaved(seed.walletAddress)
    }

    // -------------------------------------------------------------------------
    // Whether a wallet ever had a portfolio list (iOS 5213b7a2 `hasSavedPortfolioList`)
    // -------------------------------------------------------------------------
    //
    // iOS tells "no list saved" from "an empty list saved" by its UserDefaults key. Room has no
    // such difference - an empty table is the same either way - so a flag per wallet records that
    // a list was saved. An empty list with the flag means the person deleted every portfolio
    // (owner, 2026-12-01): nothing is seeded again. No flag is a wallet that never had one.

    private val listPrefs = context.getSharedPreferences("kachat_portfolio_lists", Context.MODE_PRIVATE)

    private fun savedListKey(walletAddress: String) = "saved_" + walletAddress.replace(":", "_")

    fun hasSavedPortfolioList(walletAddress: String?): Boolean {
        if (walletAddress.isNullOrEmpty()) return false
        return runCatching { listPrefs.getBoolean(savedListKey(walletAddress), false) }.getOrDefault(false)
    }

    fun markPortfolioListSaved(walletAddress: String?) {
        if (walletAddress.isNullOrEmpty() || hasSavedPortfolioList(walletAddress)) return
        runCatching { listPrefs.edit().putBoolean(savedListKey(walletAddress), true).apply() }
            .onFailure { Log.w(TAG, "Portfolio list mark not saved", it) }
    }

    /**
     * Deletes portfolio [id] of [walletAddress] with its rows and fees (iOS deletePortfolio +
     * forgetPortfolio).
     */
    suspend fun deletePortfolio(walletAddress: String, id: String) = writeMutex.withLock {
        database.portfolioDefinitionDao().delete(id)
        database.portfolioDao().deleteAllForPortfolio(id)
        synchronized(feeLock) {
            val fees = loadFees(walletAddress)
            val kept = fees.filter { it.portfolioId != id }
            if (kept.size != fees.size) saveFeesRaw(walletAddress, kept)
        }
        noteChanged()
    }

    // -------------------------------------------------------------------------
    // Ledger rows
    // -------------------------------------------------------------------------

    suspend fun saveTransaction(row: PortfolioTransactionEntity): Boolean = saveTransactions(listOf(row))

    /**
     * Saves [rows]: each one new or changed (anything but its stamp) is stamped now. False when the
     * database refused the read or the write (nothing saved), and [writeFailures] says so: a change
     * is never shown as kept when it isn't (iOS 1c54aa68 `persist() -> Bool`, audit 2026-12-10-6 R2, -7).
     */
    suspend fun saveTransactions(rows: List<PortfolioTransactionEntity>): Boolean = writeMutex.withLock {
        if (rows.isEmpty()) return@withLock true
        try {
            val dao = database.portfolioDao()
            val now = System.currentTimeMillis()
            val changed = rows.mapNotNull { row ->
                val stored = dao.getById(row.id)
                if (stored != null && stored.copy(updatedAtMillis = null) == row.copy(updatedAtMillis = null)) null
                else row.copy(updatedAtMillis = now)
            }
            if (changed.isEmpty()) return@withLock true
            dao.insertAll(changed)
            noteChanged()
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Portfolio rows not saved", e)
            _writeFailures.tryEmit(Unit)
            false
        }
    }

    private val _writeFailures = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** A ledger save the database refused, for Portfolio to say the change isn't saved. */
    val writeFailures: kotlinx.coroutines.flow.SharedFlow<Unit> = _writeFailures

    private fun txIdNotesKey(walletAddress: String) = "txid_notes_" + walletAddress.replace(":", "_")

    /**
     * [walletAddress]'s rows imported from an address before their note held the transaction ID get
     * it, once (iOS bbb15042 `fillTransactionIdNotesOnce`, owner 2026-12-04): a note deleted after
     * that stays deleted.
     */
    suspend fun fillTransactionIdNotesOnce(walletAddress: String) = writeMutex.withLock {
        if (walletAddress.isEmpty() || runCatching { listPrefs.getBoolean(txIdNotesKey(walletAddress), false) }.getOrDefault(false)) return@withLock
        val dao = database.portfolioDao()
        val now = System.currentTimeMillis()
        val filled = dao.getAllTransactionsForWalletOnce(walletAddress)
            .mapNotNull { com.kachat.app.repository.withTransactionIdNote(it)?.copy(updatedAtMillis = now) }
        if (filled.isNotEmpty()) {
            dao.insertAll(filled)
            noteChanged()
        }
        runCatching { listPrefs.edit().putBoolean(txIdNotesKey(walletAddress), true).apply() }
            .onFailure { Log.w(TAG, "Transaction ID notes mark not saved", it) }
        Unit
    }

    /** Deletes [ids] of [walletAddress]'s ledger. */
    suspend fun deleteTransactions(walletAddress: String, ids: Collection<String>) = writeMutex.withLock {
        if (ids.isEmpty()) return@withLock
        val dao = database.portfolioDao()
        ids.toList().chunked(DELETE_CHUNK).forEach { dao.deleteByIds(it) }
        noteChanged()
    }

    // -------------------------------------------------------------------------
    // Fees
    // -------------------------------------------------------------------------

    private val feePrefs = context.getSharedPreferences("kachat_portfolio_fees", Context.MODE_PRIVATE)
    private val feeLock = Any()
    private val _feeVersion = MutableStateFlow(0)
    /** Bumped on every fee save, so a reader of [loadFees] re-reads. */
    val feeVersion: StateFlow<Int> = _feeVersion.asStateFlow()

    private fun feesKey(walletAddress: String) = "fees_" + walletAddress.replace(":", "_")

    fun loadFees(walletAddress: String): List<PortfolioFeeRecord> = readFees(walletAddress).items

    /** [walletAddress]'s fees entry by entry (iOS 1c54aa68 `SavedList`, audit 2026-12-10-3 M1): one this build can't
     *  read is kept as it was, and a saved text that isn't a list is copied aside, so no save writes over either. */
    private fun readFees(walletAddress: String): com.kachat.app.util.SavedJsonList.Read<PortfolioFeeRecord> {
        if (walletAddress.isEmpty()) return com.kachat.app.util.SavedJsonList.read(null) { null }
        val json = runCatching { feePrefs.getString(feesKey(walletAddress), null) }.getOrNull()
        val read = com.kachat.app.util.SavedJsonList.read(json) { gson.fromJson(it, PortfolioFeeRecord::class.java) }
        if (read.notAList && json != null) {
            val aside = com.kachat.app.util.SavedJsonList.asideKey(feesKey(walletAddress))
            runCatching { if (!feePrefs.contains(aside)) feePrefs.edit().putString(aside, json).apply() }
            Log.w(TAG, "Saved Portfolio fees unreadable: kept aside")
        }
        return read
    }

    private fun saveFeesRaw(walletAddress: String, fees: List<PortfolioFeeRecord>) {
        if (walletAddress.isEmpty()) return
        val kept = com.kachat.app.util.SavedJsonList.keeping(gson.toJson(fees), readFees(walletAddress).unreadable)
        feePrefs.edit().putString(feesKey(walletAddress), kept).apply()
        _feeVersion.value = _feeVersion.value + 1
    }

    /** Rewrites [walletAddress]'s fees (iOS persistFees). */
    fun updateFees(walletAddress: String, transform: (List<PortfolioFeeRecord>) -> List<PortfolioFeeRecord>) {
        val changed = synchronized(feeLock) {
            val before = loadFees(walletAddress)
            val after = transform(before)
            if (after == before) false else { saveFeesRaw(walletAddress, after); true }
        }
        if (changed) noteChanged()
    }

    /**
     * Rows and fees of [walletAddress] saved before they carried their currency get one, once:
     * [currencyCode], the app's currency now - the best guess there is for what they were entered
     * in (every amount was always taken in the app currency). From then on a currency switch
     * can't quietly add one currency to another (iOS e0ecf6ec `stampLegacyCurrencies`, audit
     * 2026-11-29). A no-op once everything is stamped.
     */
    suspend fun stampLegacyCurrencies(walletAddress: String, currencyCode: String) {
        if (walletAddress.isEmpty() || currencyCode.isEmpty()) return
        writeMutex.withLock { database.portfolioDao().stampLegacyCurrency(walletAddress, currencyCode) }
        updateFees(walletAddress) { PortfolioCurrencies.stampLegacyFees(it, currencyCode) }
    }

    /**
     * Delete Account: [walletAddress]'s portfolios, rows and fees, from this device
     * (iOS `clearAllLocalData`).
     */
    suspend fun removeAllData(walletAddress: String) = writeMutex.withLock {
        database.withTransaction {
            database.portfolioDao().deleteAllForWallet(walletAddress)
            database.portfolioDefinitionDao().deleteAllForWallet(walletAddress)
        }
        synchronized(feeLock) { feePrefs.edit().remove(feesKey(walletAddress)).remove(com.kachat.app.util.SavedJsonList.asideKey(feesKey(walletAddress))).apply() }
        // iOS removes the list's key: the same seed imported again gets its "Portfolio 1" (5213b7a2)
        runCatching { listPrefs.edit().remove(savedListKey(walletAddress)).remove(txIdNotesKey(walletAddress)).apply() }
        _feeVersion.value = _feeVersion.value + 1
    }

    /** A portfolio edit. KaPay marked its Nextcloud backup to upload here; KaChat's Nextcloud
     *  backs up contacts only, so portfolios stay on the phone (iOS 148a5331). */
    private fun noteChanged() = Unit

    companion object {
        private const val TAG = "PortfolioLedgerStore"
        /** Ids per DELETE ... IN (...): well under SQLite's bound-variable limit. */
        private const val DELETE_CHUNK = 500
    }
}
