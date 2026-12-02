package com.kachat.app.services

import android.content.Context
import com.kachat.app.models.PortfolioEntity
import com.kachat.app.services.database.KaChatDatabase
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages the current wallet's list of up to 5 named [PortfolioEntity] ledgers and which one is
 * active. A portfolio is purely a bookkeeping split of the manually-entered buy/sell ledger — it
 * never changes the wallet's real address, keys, or on-chain balance. Backed by Room
 * ([com.kachat.app.services.database.PortfolioDefinitionDao]) rather than
 * EncryptedSharedPreferences for the list itself — portfolio names need no encryption and Room
 * gives free reactive Flows matching the rest of Portfolio — but the small "which portfolio is
 * currently selected" value is kept in EncryptedSharedPreferences, one key per wallet, mirroring
 * ColdStorageManager's own key-per-wallet pattern.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class PortfolioManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: KaChatDatabase,
    private val walletManager: WalletManager,
    // Every portfolio write goes through it, stamped (iOS PortfolioManager.persist). KaChat's
    // Nextcloud backs up contacts only (NEXTCLOUD_SYNC.md): portfolios stay on the phone.
    private val ledgerStore: PortfolioLedgerStore,
) {
    /** Serializes the seed-if-empty check with its insert - see [ensureDefaultPortfolio]. */
    private val defaultSeedMutex = Mutex()

    companion object {
        const val MAX_PORTFOLIOS = 5
        /** The seed's name as saved before it was translated; still a seed name ([isSeedName]). */
        private const val ENGLISH_SEED_NAME = "Portfolio 1"
        private const val SECURE_PREFS_NAME = "portfolio_manager_secure_prefs"
        private const val ACTIVE_PORTFOLIO_KEY_PREFIX = "active_portfolio_"

        /** The languages K ships (its `values-*` folders), for [isSeedName]. */
        private val APP_LANGUAGE_TAGS = listOf(
            "en", "ar", "ar-EG", "bn", "de", "es", "fa", "fr", "he", "hi", "in", "it", "ja", "ko",
            "pt", "ru", "tr", "vi", "zh-Hans",
        )

        /** [format] ("Portfolio %1$d") filled with [number] in Western digits, as iOS's
         *  `String(format:)` without a locale. */
        fun formatDefaultName(format: String, number: Int): String =
            runCatching { String.format(java.util.Locale.ROOT, format, number) }.getOrElse { "Portfolio $number" }

        /** A portfolio's default name ("Portfolio 2"), in the in-app language (iOS 46bde0ad
         *  `defaultName`, audit 2026-12-01-2 M9). */
        fun defaultName(number: Int): String {
            val format = runCatching { com.kachat.app.util.tr(com.kachat.app.R.string.portfolio46_portfolio_number) }
                .getOrDefault("Portfolio %1\$d")
            return formatDefaultName(format, number)
        }

        /** Whether a wallet with [existingCount] portfolios gets a "Portfolio 1": only one that
         *  never saved a list (iOS 5213b7a2, owner 2026-12-01: one whose portfolios were all
         *  deleted stays empty until the person makes one). */
        fun shouldSeed(existingCount: Int, hasSavedList: Boolean): Boolean = existingCount == 0 && !hasSavedList
    }

    /** "Portfolio 1" in each of K's languages (it's saved in the language K spoke when it was
     *  made) and as saved before it was translated (iOS 46bde0ad `seedNames`). */
    private val seedNames: Set<String> by lazy {
        val names = mutableSetOf(ENGLISH_SEED_NAME)
        for (tag in APP_LANGUAGE_TAGS) {
            runCatching {
                val config = android.content.res.Configuration(context.resources.configuration)
                config.setLocale(java.util.Locale.forLanguageTag(tag))
                val format = context.createConfigurationContext(config).getString(com.kachat.app.R.string.portfolio46_portfolio_number)
                names.add(formatDefaultName(format, 1))
            }
        }
        names
    }

    /** Whether [name] is the seed's name, "Portfolio 1", in any of K's languages (iOS 46bde0ad
     *  `isSeedName`, audit 2026-12-01-2 M9). */
    fun isSeedName(name: String): Boolean = name in seedNames

    // The same encrypted file as always. Where the Keystore refuses to open it (seen on hardened
    // ROMs), the selection lives in memory for this session and the file is left alone - built at
    // startup through PortfolioRepository, this store must never be what stops the app opening.
    private val sharedPrefs = com.kachat.app.util.StartupSafety.encryptedPrefsOrInMemory(
        context,
        SECURE_PREFS_NAME,
        "PortfolioManager"
    )

    /** Set immediately by [setActivePortfolio] so the switch is reflected instantly, without waiting on a disk round-trip through [activePortfolioIdFlow]'s recomputation. */
    // (wallet address, portfolio id): kept with its wallet, so after a switch away and back the
    // other wallet's pick doesn't hide this one's stored choice.
    private val activePortfolioIdOverride = MutableStateFlow<Pair<String, String>?>(null)

    private fun activePortfolioKey(walletAddress: String) =
        ACTIVE_PORTFOLIO_KEY_PREFIX + walletAddress.replace(":", "_")

    // A value that cannot be decrypted is "no stored selection" (the first portfolio), not a crash.
    private fun loadStoredActiveId(walletAddress: String): String? =
        runCatching { sharedPrefs.getString(activePortfolioKey(walletAddress), null) }
            .onFailure { android.util.Log.w("PortfolioManager", "Stored portfolio selection unreadable", it) }
            .getOrNull()

    /** Every portfolio for the currently active wallet — seeds a default "Portfolio 1" inline on first read for a wallet that never had a list (not one whose portfolios were all deleted, iOS 5213b7a2), same "claim/seed before read" shape as [com.kachat.app.services.database.PortfolioDao.claimUnscopedTransactions]. */
    fun getPortfolios(): Flow<List<PortfolioEntity>> =
        walletManager.activeAddressFlow.flatMapLatest { address ->
            if (address == null) {
                flowOf(emptyList())
            } else {
                flow {
                    ensureDefaultPortfolio(address)
                    emitAll(database.portfolioDefinitionDao().getPortfolios(address))
                }
            }
        }

    /**
     * The active portfolio id for the current wallet: the persisted last-selected id if it still
     * exists among the wallet's current portfolios, else the first portfolio. A mismatched or
     * stale override (e.g. left over from a wallet switch) self-heals here rather than needing
     * explicit resetting, since it's checked against the freshly-scoped portfolio list on every
     * emission. Null only while the wallet has no portfolios yet (momentary, before
     * [ensureDefaultPortfolio] seeds one).
     */
    val activePortfolioIdFlow: Flow<String?> =
        combine(walletManager.activeAddressFlow, getPortfolios(), activePortfolioIdOverride) { address, portfolios, override ->
            if (address == null || portfolios.isEmpty()) {
                null
            } else {
                val stored = override?.takeIf { it.first == address }?.second ?: loadStoredActiveId(address)
                portfolios.firstOrNull { it.id == stored }?.id ?: portfolios.first().id
            }
        }.distinctUntilChanged()

    /**
     * Seeds "Portfolio 1" for [walletAddress] if it has no portfolios yet, and cleans up the
     * duplicates an earlier build could leave behind.
     *
     * Called inline from [getPortfolios] on every subscription, so callers cannot forget it - but
     * that means it runs once per collector, and count-then-insert is check-then-act. The
     * portfolio screen, its picker header and the view model all subscribe at once on a fresh
     * account, all three saw a count of zero before any insert landed, and a new account opened
     * with three identical "Portfolio 1" cards. The mutex makes the check and the insert one
     * step, so only the first caller through creates anything.
     *
     * The cleanup is deliberately narrow: it only removes extra portfolios that are still
     * untouched seeds - the seeded name, never stamped, no transactions, no fees - keeping the
     * earliest. A portfolio someone renamed, moved or put a single row or fee into is theirs,
     * whatever created it, and may have synced to other devices. An untouched seed never syncs
     * (NEXTCLOUD_SYNC.md section 5), so removing one needs no tombstone.
     *
     * The seed itself is written unstamped ([PortfolioLedgerStore.insertSeed]), as iOS seeds it.
     */
    private suspend fun ensureDefaultPortfolio(walletAddress: String) = defaultSeedMutex.withLock {
        val dao = database.portfolioDefinitionDao()
        val existing = dao.getPortfoliosOnce(walletAddress)
        if (existing.isEmpty()) {
            // Never after the person deleted every portfolio (iOS 5213b7a2, owner 2026-12-01):
            // the list then stays empty until they create one.
            if (!shouldSeed(0, ledgerStore.hasSavedPortfolioList(walletAddress))) return@withLock
            insertSeedLocked(walletAddress)
            return@withLock
        }
        // A list saved before the mark existed: it has one now, so deleting them all sticks.
        ledgerStore.markPortfolioListSaved(walletAddress)
        val seeded = existing.filter { isSeedName(it.name) }
        if (seeded.size < 2) return@withLock
        val keep = seeded.minByOrNull { it.createdAtMillis } ?: return@withLock
        val fees = ledgerStore.loadFees(walletAddress)
        for (duplicate in seeded) {
            if (duplicate.id == keep.id || duplicate.updatedAtMillis != null) continue
            if (fees.any { it.portfolioId == duplicate.id }) continue
            if (database.portfolioDao().countForPortfolio(duplicate.id) == 0) {
                dao.delete(duplicate.id)
            }
        }
        normalizeSortOrder(walletAddress)
    }

    /** Writes [walletAddress]'s unstamped "Portfolio 1". Call holding [defaultSeedMutex]. */
    private suspend fun insertSeedLocked(walletAddress: String): PortfolioEntity {
        val seed = PortfolioEntity(
            id = UUID.randomUUID().toString(),
            walletAddress = walletAddress,
            name = defaultName(1),
            sortOrder = 0,
            createdAtMillis = System.currentTimeMillis()
        )
        ledgerStore.insertSeed(seed)
        return seed
    }

    /**
     * Seeds an untouched "Portfolio 1" when the active wallet has none, even one whose portfolios
     * were all deleted: a CSV import still makes one (iOS 5213b7a2 `ensureActivePortfolio`, its
     * `seedDefaultPortfolioIfEmpty`). A CSV naming its portfolio then renames it. Returns the
     * wallet's active portfolio id, null with no wallet.
     */
    suspend fun seedDefaultPortfolioIfEmpty(): String? {
        val address = walletManager.activeAddressFlow.value?.takeIf { it.isNotBlank() } ?: return null
        val seeded = defaultSeedMutex.withLock {
            if (database.portfolioDefinitionDao().count(address) > 0) null else insertSeedLocked(address)
        }
        if (seeded != null) {
            setActivePortfolio(seeded.id)
            return seeded.id
        }
        return activePortfolioIdFlow.first()
    }

    /** [makeActive] false adds it without switching to it (a CSV import naming a new portfolio,
     *  iOS wallet 59593af). */
    suspend fun addPortfolio(name: String, makeActive: Boolean = true): PortfolioEntity? {
        val address = walletManager.getAddress()
        // count-then-insert as one step: two quick Adds at four portfolios made six
        val entity = defaultSeedMutex.withLock {
            val count = database.portfolioDefinitionDao().count(address)
            if (count >= MAX_PORTFOLIOS) return null
            val trimmed = name.trim()
            val created = PortfolioEntity(
                id = UUID.randomUUID().toString(),
                walletAddress = address,
                name = trimmed.ifBlank { defaultName(count + 1) },
                sortOrder = count,
                createdAtMillis = System.currentTimeMillis()
            )
            ledgerStore.savePortfolios(listOf(created))
            normalizeSortOrder(address)
            created
        }
        if (makeActive) setActivePortfolio(entity.id)
        return entity
    }

    /**
     * Rewrites sortOrder to match position, so the stored order is always 0 until count with no
     * gaps and no duplicates. Run after every add, delete and reorder - it never was, so deleting
     * from the middle and adding another handed the new portfolio a sortOrder the survivor already
     * had. A portfolio that moves is stamped, as on iOS.
     */
    private suspend fun normalizeSortOrder(walletAddress: String) {
        val dao = database.portfolioDefinitionDao()
        val ordered = dao.getPortfoliosOnce(walletAddress)
        val moved = ordered.mapIndexedNotNull { index, portfolio ->
            if (portfolio.sortOrder == index) null else portfolio.copy(sortOrder = index)
        }
        if (moved.isNotEmpty()) ledgerStore.savePortfolios(moved)
    }

    /**
     * Applies a reorder. [orderedIds] must be a permutation of this wallet's portfolios; anything
     * else is ignored rather than partially applied.
     */
    suspend fun reorderPortfolios(orderedIds: List<String>) {
        val address = walletManager.getAddress()
        val dao = database.portfolioDefinitionDao()
        val current = dao.getPortfoliosOnce(address)
        if (orderedIds.size != current.size || orderedIds.toSet() != current.map { it.id }.toSet()) return
        val byId = current.associateBy { it.id }
        ledgerStore.savePortfolios(orderedIds.mapIndexedNotNull { index, id -> byId[id]?.copy(sortOrder = index) })
    }

    suspend fun renamePortfolio(id: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        val existing = database.portfolioDefinitionDao().getById(id) ?: return
        ledgerStore.savePortfolios(listOf(existing.copy(name = trimmed)))
    }

    /** Deletes a portfolio and its own ledger rows and fees. The last one can go too (iOS
     *  5213b7a2, owner 2026-12-01): the list is then empty, and Portfolio's + asks for a new one
     *  first. */
    suspend fun deletePortfolio(id: String): Boolean {
        val address = walletManager.getAddress()
        if (database.portfolioDefinitionDao().getById(id) == null) return false
        // the empty list that's left is one the person chose: never seeded again
        ledgerStore.markPortfolioListSaved(address)
        ledgerStore.deletePortfolio(address, id)
        normalizeSortOrder(address)
        return true
    }

    fun setActivePortfolio(id: String) {
        val address = walletManager.getAddress()
        runCatching { sharedPrefs.edit().putString(activePortfolioKey(address), id).apply() }
            .onFailure { android.util.Log.w("PortfolioManager", "Portfolio selection not saved", it) }
        activePortfolioIdOverride.value = address to id
    }
}
