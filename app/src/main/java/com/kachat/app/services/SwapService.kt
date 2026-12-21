package com.kachat.app.services

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.gson.JsonObject
import com.kachat.app.R
import com.kachat.app.models.SwapCoin
import com.kachat.app.models.SwapTransaction
import com.kachat.app.services.tokens.TokenAmount
import com.kachat.app.services.tokens.TrestlyApproval
import com.kachat.app.services.tokens.TrestlyProvider
import com.kachat.app.services.tokens.TrestlyTarget
import com.kachat.app.services.tokens.TrestlyTrade
import com.kachat.app.services.tokens.WalletToken
import com.kachat.app.services.tokens.trestlyTargetIsThisAccount
import com.kachat.app.util.KaspaUnit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Swap (iOS 518fdc8c `SwapService`, the Wallet tab's Swap button): KAS for kUSDT natively through
 * Trestly's pool on Kaspa ([TrestlyTrade], when kUSDT is the other coin), and KAS for coins on other
 * networks through ChangeNOW. Both open only after their third-party agreements ("Before You Swap").
 *
 * One app-wide service, as iOS's `SwapService.shared`: its choices survive closing Swap, and reset
 * on an account switch (iOS audit 2026-11-24 #5). Neither side of a ChangeNOW swap is sent
 * automatically: the person pays into ChangeNOW's deposit address themselves (shown as a QR code).
 *
 * Its state is Compose snapshot state, read by the Swap screen and changed only on the main thread.
 */
@Singleton
class SwapService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val walletManager: WalletManager,
    private val walletService: WalletService,
    private val trestlyTrade: TrestlyTrade,
    private val tokenWallet: com.kachat.app.services.tokens.TokenWallet,
    private val nodePoolManager: NodePoolManager,
    /** Refresh Status on a kUSDT swap asks the network whether its transaction was accepted
     *  (iOS `KachatNamesRegistry.isAccepted`). Lazy: only a Refresh reads it. */
    private val namesRegistry: dagger.Lazy<com.kachat.app.services.kachatnames.KachatNamesRegistry>,
    /** The saved Portfolio ledger, read for [swapKeysInPortfolios] (iOS 5d9bb760). Lazy: only a
     *  swap's details read it. */
    private val database: dagger.Lazy<com.kachat.app.services.database.KaChatDatabase>,
    /** The REST API Settings names, for what the network says of a deposit or trade with no answer (iOS 1c54aa68
     *  `transactionOutcome`). Lazy: only those checks read it. */
    private val settingsRepository: dagger.Lazy<com.kachat.app.repository.AppSettingsRepository>,
    private val okHttpClient: dagger.Lazy<okhttp3.OkHttpClient>,
    /** The REST API, for Available when no node answers (iOS `getUtxosByAddressesSourced`'s fallback). Lazy. */
    private val networkService: dagger.Lazy<NetworkService>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    enum class AmountSide { SEND, GET }
    enum class EstimateStatus { IDLE, LOADING, SUCCESS, FAILED }

    data class EstimateUiState(
        val status: EstimateStatus = EstimateStatus.IDLE,
        /** Both sides of the quote once it succeeds: the typed one echoed back, the other the answer. */
        val fromAmount: Double? = null,
        val toAmount: Double? = null,
        val errorMessage: String? = null,
    )

    enum class CreateSwapStatus { IDLE, CREATING, SUCCESS, FAILED }

    /** The exchange ChangeNOW created, with the coins and amount it was made for: the deposit card
     *  is drawn from this, never from the coins picked now (iOS audit 2026-11-24 #2). */
    data class CreatedSwap(val transaction: SwapTransaction, val fromCoin: SwapCoin, val toCoin: SwapCoin)

    data class CreateSwapUiState(
        val status: CreateSwapStatus = CreateSwapStatus.IDLE,
        val result: CreatedSwap? = null,
        val errorMessage: String? = null,
    )

    /** The account (lowercased chatting address) whose history and agreements are loaded. */
    private var account: String? = null

    var history by mutableStateOf<List<SwapTransaction>>(emptyList())
        private set
    /** The swap ids last saved: the Wallet card is told only when they change (a swap added or
     *  deleted), never on a status refresh (iOS 46bde0ad `savedIds`, audit 2026-12-01-2 L36). */
    private var savedIds: List<String> = emptyList()

    /** True: KAS is what you send. KAS is always one side; only which side flips. Starts false:
     *  most people opening Swap want KAS. */
    var kasIsSendSide by mutableStateOf(false)
        private set
    var otherCoin by mutableStateOf(SwapCoin.USDC_POLYGON)
        private set
    /** "You Send": typed when [editedSide] is SEND, else the reverse quote's answer. */
    var amountText by mutableStateOf("")
        private set
    /** "You Get": typed when [editedSide] is GET, else the direct quote's answer. */
    var receiveAmountText by mutableStateOf("")
        private set
    var editedSide by mutableStateOf(AmountSide.SEND)
        private set
    /** Where ChangeNOW delivers the "to" coin, when that coin isn't KAS. */
    var payoutAddressText by mutableStateOf("")
    /** The payout's tag (XRP's destination tag), sent as ChangeNOW's `extraId` (iOS audit #1). */
    var payoutExtraIdText by mutableStateOf("")

    /** Where swap-received KAS lands: null previews the next never-used spending address (reserved
     *  only when the swap is made); an index reuses that address. */
    var toAddressOverrideIndex by mutableStateOf<Int?>(null)
        private set
    /** Bought Kaspa lands on the Chatting Address (picked on Buy's "where" step, iOS 824a30bb
     *  `toChatting`). */
    var toChatting by mutableStateOf(false)
        private set
    var toAddress by mutableStateOf("")
        private set
    /** The fresh slot [toAddress] previews, held ([WalletManager.holdFreshRegularIndex]) so no
     *  other screen gives it out, and exactly the one the payout uses (iOS e0ecf6ec, audit
     *  2026-11-29: the payout was worked out again at send time, so it could differ from what was
     *  shown). */
    private var freshPayoutIndex: Int? = null

    /** Fresh payout slots the chain says were used (another device, a restore whose Discover hadn't reached them):
     *  passed over (iOS 7d3fc478 `payoutSlotsUsed`, audit 2026-12-07-3 L16). */
    private val payoutSlotsUsed = mutableSetOf<Int>()

    /** A sale's address, picked on the order's From row, by ChangeNOW exchange id: its deposit
     *  screen sends from it (iOS bbb15042 `sellSourceBySwapId`, owner 2026-12-04). A sale paid from
     *  another wallet has none, and K offers no send for it. Saved per account, so a deposit can
     *  still be paid from K after its screen was left, from the swap's details (iOS 1c54aa68, audit
     *  2026-12-10-4 L5); the next account's in its place on a switch (audit 2026-11-28 L7). */
    private val saleSources = androidx.compose.runtime.mutableStateMapOf<String, TrestlyTarget>()
    val sellSourceBySwapId: Map<String, TrestlyTarget> get() = saleSources

    /** A deposit K sent that got no answer, by swap id: recorded as sent (so it's never paid twice at a tap), but
     *  shown "Not confirmed" until the network or ChangeNOW says it arrived (iOS 1c54aa68 `unconfirmedDeposits`,
     *  audit 2026-12-10-5 L6, 2026-12-10-6 MO1). Saved per account. */
    var unconfirmedDeposits by mutableStateOf<Map<String, UnconfirmedDeposit>>(emptyMap())
        private set

    var estimateState by mutableStateOf(EstimateUiState())
        private set
    var createSwapState by mutableStateOf(CreateSwapUiState())
        private set

    private var estimateJob: Job? = null

    // kUSDT (Trestly)

    /** The address a kUSDT swap trades from: KAS leaves it and kUSDT lands on it (or the other way
     *  round). Null is the Chatting Address. Only plain (Schnorr) addresses. */
    var kusdtFrom by mutableStateOf<TrestlyTarget?>(null)
        private set
    /** [kusdtFrom] was tapped by the person (iOS efebfbf2 + 09c9e601 `pickedByPerson`), not set
     *  by an address step's default pick: only a tap keeps Buy kUSDT's pick when a funded address
     *  comes in with the live list (release audit 2026-11-29 N1). Kept here, not in the step, so
     *  it lasts through the step going and coming back, as iOS's NavigationStack keeps it. */
    var kusdtFromPickedByPerson by mutableStateOf(false)
        private set
    /** Selling Kaspa for another network's coin: it comes from a wallet outside K (From > Another
     *  Wallet, iOS bbb15042 `saleFromAnotherWallet`). Otherwise From is [kusdtFrom], and nothing is
     *  picked while both are unset. */
    var saleFromAnotherWallet by mutableStateOf(false)
        private set
    /** The most the From address can send in one transaction after the network fee: Max (iOS
     *  bbb15042 `saleMaxSompi`). Null while it isn't known. */
    var saleMaxSompi by mutableStateOf<Long?>(null)
        private set
    /** The pool's quote for what was typed, in the received side's base units. */
    var kusdtQuote by mutableStateOf<Long?>(null)
        private set
    /** The trade waiting for Approve or Decline, shown as the approval sheet. */
    var kusdtApproval by mutableStateOf<TrestlyApproval?>(null)
    /** A kUSDT trade approved and on its way to Trestly's pool: Swap covers the order with a
     *  "Sending…" screen until it answers (iOS 9e6d97bf, owner 2026-11-30: a few seconds of
     *  nothing read as a tap that did nothing). Off again for a requote's second approval. */
    var kusdtExecuting: Boolean
        get() = kusdtExecutingState
        private set(value) {
            if (value == kusdtExecutingState) return
            kusdtExecutingState = value
            // the screen stays on, app-wide, while the trade runs: a lock can end it as "maybe sent" (iOS 1c54aa68
            // `holdScreenAwake`, audit 2026-12-10-5 M7)
            com.kachat.app.services.tokens.TradeScreenAwake.hold(value)
        }
    private var kusdtExecutingState by mutableStateOf(false)
    /** What that screen says is being traded ("10 kUSDT → 52.3 KAS"), taken at the approval. */
    var kusdtExecutingSummary = ""
        private set
    /** The Swap screen's kUSDT trade now under way: its [TrestlyTrade.run] stops (declines) once
     *  this no longer matches, because Swap closed, the account changed or a newer trade started
     *  (iOS 5d9bb760, audit 2026-12-01 M4). Main thread only. */
    private var kusdtSession: String? = null
    /** The Swap screen's ChangeNOW exchange now being created, as [kusdtSession] is for kUSDT (iOS
     *  46bde0ad `changeNowSession`, audit 2026-12-01-3 W1): a create still in flight when Swap
     *  closes, the account changes or a newer swap starts only files its exchange into the history.
     *  It never touches the next swap's state, amounts or payout address. Main thread only. */
    private var changeNowSession: String? = null
    /** "Swapped 10 KAS for 0.26 kUSDT", for the screen's toast; cleared once shown. */
    var notice by mutableStateOf<String?>(null)

    /** Bumped when the agreements are accepted or the account changes ([agreementAccepted]). */
    private var agreementsRevision by mutableIntStateOf(0)

    val isKusdt: Boolean get() = otherCoin.isTrestly
    val fromCoin: SwapCoin get() = if (kasIsSendSide) SwapCoin.KAS else otherCoin
    val toCoin: SwapCoin get() = if (kasIsSendSide) otherCoin else SwapCoin.KAS

    /** The kUSDT swap's address, the Chatting Address unless another was picked. */
    val kusdtTarget: TrestlyTarget?
        get() {
            kusdtFrom?.let { return it }
            val chatting = walletManager.activeAddressFlow.value ?: return null
            return TrestlyTarget(context.getString(com.kachat.app.services.WalletOnly.word(R.string.chatting_address)), chatting, null)
        }

    /** The typed "You Send" in base units: sompi for a buy, kUSDT units for a sell. */
    private val kusdtAmountIn: Long?
        get() {
            val units = if (kasIsSendSide) KaspaUnit.sompiFromUserText(amountText)
            else TokenAmount.unitsFromTyped(KaspaUnit.sanitizeAmountInput(amountText), WalletToken.KUSDT)
            return units?.takeIf { it > 0 }
        }

    init {
        account = currentAccount()
        history = loadHistory(account)
        savedIds = history.map { it.id }
        restoreSaleSources()
        unconfirmedDeposits = loadUnconfirmedDeposits(account)
        refreshToAddress()
        scope.launch {
            walletManager.activeAddressFlow
                .map { it?.lowercase() }
                .distinctUntilChanged()
                .drop(1)
                .collect { accountChanged() }
        }
    }

    private fun currentAccount(): String? = walletManager.activeAddressFlow.value?.lowercase()

    /** Another account (or none): nothing of the last one's swap stays on screen or goes into the
     *  next one's requests (iOS audit 2026-11-24 #5). */
    private fun accountChanged() {
        val now = currentAccount()
        if (now == account) return
        account = now
        history = loadHistory(now)
        savedIds = history.map { it.id }
        // the new account's saved sale sources and unanswered deposits (iOS 1c54aa68)
        restoreSaleSources()
        unconfirmedDeposits = loadUnconfirmedDeposits(now)
        estimateJob?.cancel()
        kusdtFrom = null
        kusdtFromPickedByPerson = false
        saleFromAnotherWallet = false
        saleMaxSompi = null
        kusdtQuote = null
        toAddressOverrideIndex = null
        toChatting = false
        // the last account's passed-over slots say nothing about this one's (iOS 7d3fc478, audit 2026-12-07-4 L15)
        synchronized(payoutSlotsUsed) { payoutSlotsUsed.clear() }
        payoutAddressText = ""
        payoutExtraIdText = ""
        amountText = ""
        receiveAmountText = ""
        editedSide = AmountSide.SEND
        estimateState = EstimateUiState()
        // a kUSDT approval of the last account's is declined, never shown to this one (M4)
        endKusdtSession()
        changeNowSession = null
        createSwapState = CreateSwapUiState()
        refreshToAddress()
        agreementsRevision += 1
    }

    /**
     * Swap went away (the screen left composition): a kUSDT trade waiting for its approval, or still
     * being prepared, is declined, and a "creating" state goes back to idle, so the next open starts
     * clean (iOS 5d9bb760 `swapScreenClosed`, audit 2026-12-01 M4). A trade already approved and
     * sent to the pool runs on: its outcome still lands in the history and the bell.
     */
    fun swapScreenClosed() {
        endKusdtSession()
        // a ChangeNOW create still in flight only files its exchange (iOS 46bde0ad, audit
        // 2026-12-01-3 W1)
        changeNowSession = null
        if (createSwapState.status == CreateSwapStatus.CREATING) createSwapState = CreateSwapUiState()
    }

    /** Declines whatever kUSDT approval is up and stops the trade waiting on it. */
    private fun endKusdtSession() {
        kusdtSession = null
        val pending = kusdtApproval
        kusdtApproval = null
        pending?.respond(false)
    }

    // Available and Max (kUSDT swaps, iOS 6b99c6dd)

    /** The Swap From address's spendable KAS, for "Available" and Max on a kUSDT swap. Null until
     *  read ([refreshKusdtBalances]). */
    var kusdtFromKasSompi by mutableStateOf<Long?>(null)
        private set
    private var balanceJob: Job? = null

    /** Every address's kUSDT, for [kusdtFromUnits]; the screen collects it so a change redraws. */
    val tokenHoldings get() = tokenWallet.holdingsFlow

    /** The kUSDT balances are known for the signed-in account ([TokenWallet.holdingsKnown]). */
    val kusdtHoldingsKnown: Boolean get() = tokenWallet.holdingsKnown
    /** Bumped as each kUSDT lookup answers; the order collects it so [kusdtHoldingsKnown] redraws. */
    val kusdtLookupRevision get() = tokenWallet.lookupRevision
    /** Why the last kUSDT lookup failed; null after one that worked. */
    val kusdtLastError get() = tokenWallet.lastError

    /** The Swap From address's kUSDT, in units. */
    val kusdtFromUnits: Long
        get() {
            val address = kusdtTarget?.address?.lowercase() ?: return 0
            // never wrapping on a server's amounts (iOS 1c54aa68, audit 2026-12-10 L7)
            return tokenWallet.holdings(WalletToken.KUSDT).filter { it.address.lowercase() == address }
                .fold(0L) { total, holding -> com.kachat.app.util.UtxoMath.addingSaturated(total, holding.units) }
        }

    /** The most "You Send" can be on a kUSDT swap: the address's kUSDT on a sell, its KAS less what
     *  a buy keeps back ([kasKeptForBuy]). Null when it isn't known (or this isn't a kUSDT swap). */
    val kusdtMaxSend: Long?
        get() {
            if (!isKusdt) return null
            if (kasIsSendSide) {
                val kas = kusdtFromKasSompi ?: return null
                return if (kas > kasKeptForBuy) kas - kasKeptForBuy else 0
            }
            // unknown holdings are no Max at all, never 0 (iOS 1c54aa68, audit 2026-12-10-5 L6)
            if (!tokenWallet.holdingsKnown) return null
            return kusdtFromUnits
        }

    /** Raised as each read of it ends, the same number or not: a sale's Max is worked out again after every
     *  one (iOS bbb15042 `refreshKusdtBalances`). */
    var kusdtBalanceReads by mutableStateOf(0)
        private set

    /** The address [kusdtFromKasSompi] was read for. */
    private var kusdtFromKasAddress: String? = null

    /** A new swap screen (iOS 09c9e601 `resetPickedAddress`, audit 2026-11-28 M5): no address
     *  picked for an earlier swap carries in. */
    fun resetPickedAddress() {
        kusdtFrom = null
        kusdtFromPickedByPerson = false
        saleFromAnotherWallet = false
        saleMaxSompi = null
        refreshKusdtBalances()
        rescheduleEstimate()
    }

    /** Kaspa sold through ChangeNOW (Swap > Other Cryptos), the one order with a From row (iOS
     *  bbb15042 `isCoinSale`). */
    val isCoinSale: Boolean get() = kasIsSendSide && !isKusdt

    /** From is settled: an address of K's, or another wallet. */
    val hasSaleSource: Boolean get() = saleFromAnotherWallet || kusdtFrom != null

    /** From: one of K's addresses, or another wallet (null) (iOS bbb15042 `setSaleSource`). The
     *  quote is the same from anywhere, so it stays. */
    fun setSaleSource(target: TrestlyTarget?) {
        clearSwapFailure()
        saleFromAnotherWallet = target == null
        if (target?.address != kusdtFrom?.address) saleMaxSompi = null
        kusdtFrom = target
        kusdtFromPickedByPerson = target != null
        refreshKusdtBalances()
    }

    /** The From address can't send what's typed ([saleExceeds], iOS bbb15042 `saleIsShort`). */
    val saleIsShort: Boolean
        get() = isCoinSale && !saleFromAnotherWallet && kusdtFrom != null &&
            saleExceeds(KaspaUnit.sompiFromUserText(amountText), saleMaxSompi, kusdtFromKasSompi)

    /**
     * Max for a sale: what one transaction can send from the address after its fee (iOS bbb15042
     * `readSaleMax`), once its balance is known. [read] is the wallet's own Max, with the sale's
     * own address standing in for ChangeNOW's deposit address, which isn't known until the exchange
     * is made. The order calls it as From or its balance changes; an answer for an address no
     * longer picked is dropped.
     */
    suspend fun readSaleMax(read: suspend (TrestlyTarget) -> Long) {
        if (!isCoinSale) return
        val target = kusdtFrom ?: return
        val held = kusdtFromKasSompi ?: return
        val most: Long? = if (held == 0L) 0L else try {
            read(target)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (isCoinSale && kusdtFrom?.address == target.address) saleMaxSompi = most
    }

    /** Reads the Swap From address's KAS (its plain coins; kUSDT coins live at the token's own
     *  script address, so they aren't counted). A Kaspa sale too (iOS 09c9e601, audit 2026-11-28
     *  L5): what the picked address holds is checked on the form. */
    fun refreshKusdtBalances() {
        balanceJob?.cancel()
        if (isCoinSale && kusdtFrom == null) {
            // From another wallet, or nothing picked yet: no balance of K's stands for it (iOS
            // bbb15042)
            kusdtFromKasSompi = null
            kusdtFromKasAddress = null
            saleMaxSompi = null
            return
        }
        val address = kusdtTarget?.address
        if (!(isKusdt || kasIsSendSide) || address == null) {
            kusdtFromKasSompi = null
            kusdtFromKasAddress = null
            return
        }
        // another address: the last one's balance never stands in for it (audit 2026-11-28 L2)
        if (kusdtFromKasAddress != address) kusdtFromKasSompi = null
        kusdtFromKasAddress = address
        if (address.equals(walletManager.activeAddressFlow.value, ignoreCase = true)) {
            if (walletService.balanceKnown.value) kusdtFromKasSompi = walletService.balance.value
        }
        balanceJob = scope.launch {
            // up to three nodes, then the REST API, whose empty answer isn't 0 (iOS `getUtxosByAddressesSourced`, audit
            // 2026-12-08-5 L28)
            val utxos = withContext(Dispatchers.IO) {
                nodePoolManager.getUtxosByAddressesFromNodes(listOf(address)) ?: try {
                    networkService.get().kaspaRestApi.value?.coldUtxosOfAddress(address)?.takeIf { it.isNotEmpty() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
            } ?: return@launch
            if (kusdtTarget?.address != address) return@launch
            kusdtFromKasSompi = com.kachat.app.util.UtxoMath.saturatedTotal(utxos.map { it.utxoEntry.amount })
            kusdtBalanceReads++
        }
    }

    /** Max: "You Send" becomes all that can go. */
    fun setMaxAmount() {
        val max = (if (isCoinSale) saleMaxSompi else kusdtMaxSend)?.takeIf { it > 0 } ?: return
        if (kasIsSendSide) {
            val whole = max / 100_000_000L
            val frac = String.format(Locale.US, "%08d", max % 100_000_000L).trimEnd('0')
            typeAmount(if (frac.isEmpty()) "$whole" else "$whole.$frac")
        } else {
            typeAmount(TokenAmount.typed(max, WalletToken.KUSDT))
        }
    }

    // Coin selection / direction

    fun flipDirection() {
        kasIsSendSide = !kasIsSendSide
        clearCreatedSwap()
        clearQuotedAmount()
        rescheduleEstimate()
    }

    fun chooseOtherCoin(coin: SwapCoin) {
        if (coin != otherCoin) {
            clearCreatedSwap()
            payoutExtraIdText = ""
            // an address typed for another network isn't one for this coin (iOS 46bde0ad, audit
            // 2026-12-01-2 L5: an Ethereum address stayed for USDT on BNB Smart Chain)
            if (coin.network != otherCoin.network) payoutAddressText = ""
        }
        otherCoin = coin
        // Trestly's pool quotes from what you send, so a typed "You Get" moves to "You Send"
        if (coin.isTrestly && editedSide == AmountSide.GET) {
            amountText = ""
            editedSide = AmountSide.SEND
        }
        clearQuotedAmount()
        rescheduleEstimate()
    }

    /** Swap from another address (kUSDT): the quote is that address's to make again (iOS
     *  `setKusdtFrom`). [byPerson]: a tap on a row; false for an address step's default pick
     *  ([kusdtFromPickedByPerson]). */
    fun chooseKusdtFrom(target: TrestlyTarget?, byPerson: Boolean = true) {
        // the last attempt's failure was about the address it was made from (iOS 46bde0ad M1)
        if (target?.address != kusdtFrom?.address) clearSwapFailure()
        kusdtFrom = target
        kusdtFromPickedByPerson = byPerson
        rescheduleEstimate()
    }

    /**
     * Buy Kaspa with Debit Card's last step (iOS bc0e6ba9 `prepareKusdtSell(from:units:)`): kUSDT
     * for KAS, from the address the card's kUSDT landed on, "You Pay" filled with what landed. Open
     * Swap at [com.kachat.app.ui.screens.tokens.SwapStart.FORM] after it.
     */
    fun prepareKusdtSell(from: TrestlyTarget, units: Long) {
        clearCreatedSwap()
        kasIsSendSide = false
        chooseOtherCoin(SwapCoin.KUSDT)
        kusdtFrom = from
        kusdtFromPickedByPerson = true
        typeAmount(TokenAmount.typed(units, WalletToken.KUSDT))
        refreshKusdtBalances()
    }

    private fun clearQuotedAmount() {
        when (editedSide) {
            AmountSide.SEND -> receiveAmountText = ""
            AmountSide.GET -> amountText = ""
        }
    }

    /** "You Send" typed. Cleaned as every amount field is: "1,5" is 1.5, never 15 (iOS audit #3). */
    fun typeAmount(text: String) {
        clearSwapFailure()
        amountText = capped(KaspaUnit.sanitizeAmountInput(text), sendSide = true)
        editedSide = AmountSide.SEND
        receiveAmountText = ""
        rescheduleEstimate()
    }

    /** "You Get" typed: the reverse quote will fill "You Send" with what that costs. */
    fun typeReceiveAmount(text: String) {
        clearSwapFailure()
        receiveAmountText = capped(KaspaUnit.sanitizeAmountInput(text), sendSide = false)
        editedSide = AmountSide.GET
        amountText = ""
        rescheduleEstimate()
    }

    /** The decimals a side's coin takes: kUSDT's 6 when that side is kUSDT, else null (KAS's 8,
     *  which the cleaner already keeps to). */
    private fun decimalPlaces(sendSide: Boolean): Int? {
        if (!isKusdt) return null
        // "You Send" is kUSDT on a sell (KAS is the receive side), "You Get" on a buy
        val kusdtSide = if (sendSide) !kasIsSendSide else kasIsSendSide
        return if (kusdtSide) WalletToken.KUSDT.decimals else null
    }

    /** A kUSDT amount keeps at most kUSDT's 6 decimals, typed or pasted: a 7th or 8th made the
     *  amount unreadable and the quote silently never came (iOS 5d9bb760, audit 2026-12-01 L8). */
    private fun capped(text: String, sendSide: Boolean): String {
        val places = decimalPlaces(sendSide) ?: return text
        return capDecimals(text, places)
    }

    private val editedAmountText: String get() = if (editedSide == AmountSide.SEND) amountText else receiveAmountText

    // To spending address

    fun selectToSpendingAddress(index: Int) {
        toAddressOverrideIndex = index
        toChatting = false
        refreshToAddress()
    }

    /** Bought Kaspa lands on a fresh address (the default, iOS 824a30bb `useFreshToAddress`). */
    fun useFreshToAddress() {
        toAddressOverrideIndex = null
        toChatting = false
        refreshToAddress()
    }

    /** Bought Kaspa lands on the Chatting Address (iOS 824a30bb `useChattingToAddress`). */
    fun useChattingToAddress() {
        toAddressOverrideIndex = null
        toChatting = true
        refreshToAddress()
    }

    /** The legacy slot the payout will take: past the legacy chain and past every slot handed
     *  out elsewhere (the Receive QR's, a card buy's, waiting receive addresses), held for the
     *  swap so none of them gives it out meanwhile (iOS e0ecf6ec `heldFreshPayoutIndex`). The same
     *  slot while it's still unrevealed. A quantum primary's index never enters legacy arithmetic. */
    private fun heldFreshPayoutIndex(): Int? =
        walletManager.holdFreshRegularIndex(
            WalletManager.FreshSlotPurpose.SWAP_PAYOUT,
            excluding = synchronized(payoutSlotsUsed) { payoutSlotsUsed.toSet() },
        )

    /** A fresh payout slot the chain says was used: never offered again, and covered by the chain (hidden as waiting),
     *  so Generate and the next hold don't hand it out either (iOS 7d3fc478 `passOverUsedPayout`, audit 2026-12-07-4
     *  L15). Only for [owner], the account the slot is from (audit 2026-12-08-3 L11). */
    private fun passOverUsedPayout(index: Int, owner: String?) {
        synchronized(payoutSlotsUsed) { payoutSlotsUsed += index }
        walletManager.passOverUsedFreshSlot(index, owner)
    }

    fun refreshToAddress() {
        if (toChatting) {
            freshPayoutIndex = null
            toAddress = walletManager.activeAddressFlow.value ?: ""
            return
        }
        val override = toAddressOverrideIndex
        val fresh = if (override == null) heldFreshPayoutIndex() else null
        freshPayoutIndex = fresh
        // the account the slot is from, taken before the read (iOS 7d3fc478, audit 2026-12-08-3 L11)
        val owner = walletManager.activeAddressFlow.value
        scope.launch {
            val address = withContext(Dispatchers.Default) {
                val index = override ?: fresh ?: return@withContext ""
                try { walletManager.deriveSpendingAddress(index) } catch (e: Exception) { "" }
            }
            // still the choice it was worked out for (not the Chatting Address meanwhile)
            if (!toChatting && override == toAddressOverrideIndex && fresh == freshPayoutIndex) toAddress = address
            // The fresh payout checked on chain, as every fresh hand-out is: one with history is passed over (iOS
            // 7d3fc478 `checkFreshPayout`, audit 2026-12-07-3 L16), up to 20.
            if (fresh == null || address.isEmpty()) return@launch
            if (walletService.spendingAddressUsedState(address) != true) return@launch
            if (walletManager.activeAddressFlow.value != owner || freshPayoutIndex != fresh ||
                synchronized(payoutSlotsUsed) { payoutSlotsUsed.size } >= 20
            ) return@launch
            passOverUsedPayout(fresh, owner)
            refreshToAddress()
        }
    }

    // Live quote

    /** Debounced live quote: re-fires on every relevant change rather than a "Get Rate" tap. */
    private fun rescheduleEstimate() {
        estimateJob?.cancel()
        kusdtQuote = null
        if (isKusdt) {
            rescheduleKusdtEstimate()
            return
        }
        val amount = decimalValue(editedAmountText)
        if (amount == null || amount <= 0) {
            estimateState = EstimateUiState()
            return
        }
        val from = fromCoin
        val to = toCoin
        val side = editedSide
        val amountStr = KaspaUnit.sanitizeAmountInput(editedAmountText)
        // The last quote was for another amount or pair: it stops counting now, not once the
        // debounce ends. Left "success" for the debounce, Swap could ask ChangeNOW for an amount
        // never quoted (iOS f5def5c8, audit 2026-12-05, from K Desktop's port).
        estimateState = EstimateUiState(status = EstimateStatus.LOADING)
        estimateJob = scope.launch {
            delay(ESTIMATE_DEBOUNCE_MS)
            estimateState = EstimateUiState(status = EstimateStatus.LOADING)
            try {
                // Direct quote answers "You Get" for a typed "You Send"; the reverse quote answers
                // "You Send" for a typed "You Get". Both figures are ChangeNOW's.
                val response = when (side) {
                    AmountSide.SEND -> ChangeNowApiClient.getEstimatedAmount(from.ticker, from.network, to.ticker, to.network, amountStr)
                    AmountSide.GET -> reverseQuote(from, to, amount)
                }
                when (side) {
                    AmountSide.SEND -> receiveAmountText = formatQuotedAmount(response.toAmount)
                    AmountSide.GET -> amountText = formatQuotedAmount(response.fromAmount)
                }
                estimateState = EstimateUiState(EstimateStatus.SUCCESS, response.fromAmount, response.toAmount)
                estimateAtMs = System.currentTimeMillis()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                estimateState = EstimateUiState(status = EstimateStatus.FAILED, errorMessage = changeNowMessage(e, from))
                // asked again by itself only for a passing failure, less often each time (iOS 1c54aa68, audit
                // 2026-12-10-6 R7)
                val key = "${from.ticker}|${from.network}|${to.ticker}|${to.network}|$side|$amountStr"
                failedQuoteAttempts = if (failedQuoteKey == key) failedQuoteAttempts + 1 else 1
                failedQuoteKey = key
                failedQuoteAtMs = System.currentTimeMillis()
                failedQuoteRetries = SwapOutcomes.isPassingQuoteError(e)
            }
        }
    }

    /** When the shown ChangeNOW quote was answered (iOS 1c54aa68 `estimateAt`, audit 2026-12-10-5 M11). */
    private var estimateAtMs: Long? = null
    /** The last failed ChangeNOW quote: whether it may be asked again by itself, when, and how many times in a row
     *  for the same request (iOS 1c54aa68, audit 2026-12-10-6 R7). */
    private var failedQuoteRetries = false
    private var failedQuoteAtMs: Long? = null
    private var failedQuoteAttempts = 0
    private var failedQuoteKey: String? = null

    /** Retry on a failed quote: asks again for what's typed (iOS 1c54aa68 `retryQuote`, audit 2026-12-10-5 M11). */
    fun retryQuote() {
        if (createSwapState.status == CreateSwapStatus.CREATING || kusdtExecuting || kusdtApproval != null) return
        rescheduleEstimate()
    }

    /**
     * A ChangeNOW quote older than a minute (or one that failed) is asked again while the order shows: on coming
     * back to K and about every minute, so a rate never sits there old (iOS 1c54aa68 `refreshQuoteIfStale`, audit
     * 2026-12-10-5 M11). Not while an exchange is being made or once one was made, never while K isn't active
     * ([appActive]), and a failed one only when it may pass, backing off (audit 2026-12-10-6 R7).
     */
    fun refreshQuoteIfStale(appActive: Boolean = true) {
        val status = when (estimateState.status) {
            EstimateStatus.IDLE -> SwapOutcomes.QuoteStatus.IDLE
            EstimateStatus.LOADING -> SwapOutcomes.QuoteStatus.LOADING
            EstimateStatus.SUCCESS -> SwapOutcomes.QuoteStatus.SUCCESS
            EstimateStatus.FAILED -> SwapOutcomes.QuoteStatus.FAILED
        }
        if (!SwapOutcomes.quoteNeedsRefresh(
                isKusdt = isKusdt,
                creating = createSwapState.status == CreateSwapStatus.CREATING,
                created = createSwapState.status == CreateSwapStatus.SUCCESS,
                appActive = appActive,
                status = status,
                answeredAtMs = estimateAtMs,
                failedRetries = failedQuoteRetries,
                failedAtMs = failedQuoteAtMs,
                failedAttempts = failedQuoteAttempts,
                nowMs = System.currentTimeMillis(),
            )
        ) return
        rescheduleEstimate()
    }

    /** ChangeNOW's refusal of too small an amount as a sentence with its minimum ("Send at least
     *  8.59 KAS."), not its raw answer; anything else as it is (iOS bbb15042 `changeNowMessage`). */
    private fun changeNowMessage(error: Exception, from: SwapCoin): String? {
        // anything else in the app's own words (iOS `UserFacingError.message`): ChangeNOW's errors are translated
        // sentences (iOS 1c54aa68, audit 2026-12-10-5 M11), a network failure never its raw text
        val least = (error as? ChangeNowError.Http)?.let { depositMinimum(it.body) }
            ?: return if (error is java.io.IOException || error is com.google.gson.JsonParseException || error is IllegalStateException) {
                com.kachat.app.util.UserFacingError.message(error, context.getString(R.string.a1c54b_swap_cn_generic))
            } else {
                error.message
            }
        val amount = com.kachat.app.ui.screens.KaspaAmountGrouping.grouped(formatQuotedAmount(least))
        return context.getString(R.string.swapbb_send_at_least, "$amount ${if (from == SwapCoin.KAS) "KAS" else from.displayName}")
    }

    /** kUSDT: Trestly's `prepare` for what was typed (nothing signed), with no minimum, so the pool's
     *  own quote lands in "You Get". A paused pool or its circuit breaker says so instead. */
    private fun rescheduleKusdtEstimate() {
        // an amount typed for KAS (8 decimals) that is now kUSDT, after a flip or a coin change, is
        // cut to kUSDT's 6 rather than left with no quote (L8)
        val cut = capped(amountText, sendSide = true)
        if (cut != amountText) amountText = cut
        val amountIn = kusdtAmountIn
        val target = kusdtTarget
        if (amountIn == null || target == null) {
            receiveAmountText = ""
            estimateState = EstimateUiState()
            return
        }
        val buying = kasIsSendSide
        // the last quote no longer counts (as above, iOS f5def5c8)
        estimateState = EstimateUiState(status = EstimateStatus.LOADING)
        estimateJob = scope.launch {
            delay(ESTIMATE_DEBOUNCE_MS)
            estimateState = EstimateUiState(status = EstimateStatus.LOADING)
            try {
                // One quote in Trestly's page at a time: a call for an older amount (which the page can't stop) is
                // waited out and its answer dropped, never stacked up under typing (iOS 1c54aa68 `takeKusdtQuoteSlot`,
                // audit 2026-12-10-5 L6). An older quote that timed out at 20 s may still run in the page:
                // [com.kachat.app.services.tokens.KusdtCore.quote] waits it out inside the new quote's own 20 s.
                val prepared = kusdtQuoteSlot.withLock {
                    withContext(kotlinx.coroutines.NonCancellable) {
                        runCatching { trestlyTrade.prepare("kusdt_swap", swapParams(buying, amountIn, 0L), target, quote = true) }
                    }
                }.getOrThrow()
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val quote = TrestlyApproval.number(prepared.get("quote"))
                if (quote == null || quote <= 0) {
                    throw TrestlyProvider.ProviderError(TrestlyProvider.Code.FAILED, context.getString(R.string.swap_pool_gives_nothing))
                }
                val paused = prepared.get("paused")
                if (paused != null && paused.isJsonPrimitive && paused.asJsonPrimitive.isBoolean && paused.asBoolean) {
                    throw TrestlyProvider.ProviderError(TrestlyProvider.Code.FAILED, context.getString(R.string.swap_pool_paused))
                }
                val breaker = prepared.get("breaker")
                if (breaker != null && breaker.isJsonPrimitive && breaker.asJsonPrimitive.isString) {
                    throw TrestlyProvider.ProviderError(TrestlyProvider.Code.FAILED, context.getString(R.string.swap_pool_breaker))
                }
                kusdtQuote = quote
                receiveAmountText = if (buying) TokenAmount.typed(quote, WalletToken.KUSDT) else KaspaUnit.plain(quote)
                // the rate line works on whole coins
                val sentWhole = if (buying) amountIn / 100_000_000.0 else amountIn / 1_000_000.0
                val gotWhole = if (buying) quote / 1_000_000.0 else quote / 100_000_000.0
                estimateState = EstimateUiState(EstimateStatus.SUCCESS, sentWhole, gotWhole)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                receiveAmountText = ""
                estimateState = EstimateUiState(status = EstimateStatus.FAILED, errorMessage = e.message)
            }
        }
    }

    /** The kUSDT quote running in Trestly's page; the next waits for it (iOS 1c54aa68 `kusdtQuoteRunning`). */
    private val kusdtQuoteSlot = kotlinx.coroutines.sync.Mutex()

    private fun swapParams(buying: Boolean, amountIn: Long, minOut: Long) = JsonObject().apply {
        addProperty("side", if (buying) "buy" else "sell")
        addProperty("amountIn", amountIn.toString())
        addProperty("minOut", minOut.toString())
    }

    // Reverse quote on the standard flow

    /** A standard-flow quote is a straight line in the send amount (`to = slope × from +
     *  intercept`); two direct quotes pin it for a pair, cached for a minute. */
    private data class LinearQuote(val slope: Double, val intercept: Double, val minFrom: Double, val fetchedAt: Long) {
        fun from(target: Double): Double = (target - intercept) / slope
        fun to(from: Double): Double = slope * from + intercept
    }

    private val linearQuoteCache = HashMap<String, LinearQuote>()

    private suspend fun linearQuote(from: SwapCoin, to: SwapCoin): LinearQuote {
        val key = "${from.ticker}/${from.network}>${to.ticker}/${to.network}"
        linearQuoteCache[key]?.let { if (System.currentTimeMillis() - it.fetchedAt < LINEAR_QUOTE_TTL_MS) return it }
        val minFrom = ChangeNowApiClient.getMinAmount(from.ticker, from.network, to.ticker, to.network)
        // Two probes well inside the accepted range, a decade apart so fee rounding can't tilt it.
        val (low, high) = coroutineScope {
            val low = async { ChangeNowApiClient.getEstimatedAmount(from.ticker, from.network, to.ticker, to.network, formatQuotedAmount(minFrom * 2)) }
            val high = async { ChangeNowApiClient.getEstimatedAmount(from.ticker, from.network, to.ticker, to.network, formatQuotedAmount(minFrom * 20)) }
            low.await() to high.await()
        }
        val slope = (high.toAmount - low.toAmount) / (high.fromAmount - low.fromAmount)
        if (!(slope > 0) || !slope.isFinite()) throw Exception(context.getString(R.string.swap_unusable_rate))
        val model = LinearQuote(slope, low.toAmount - slope * low.fromAmount, minFrom, System.currentTimeMillis())
        linearQuoteCache[key] = model
        return model
    }

    /** What to send to receive [target]: solve the pair's line, then confirm with a real direct
     *  quote; one refinement if it is off by more than 0.2%. Rounded up at the eighth place. */
    private suspend fun reverseQuote(from: SwapCoin, to: SwapCoin, target: Double): ChangeNowEstimate {
        val model = linearQuote(from, to)
        var sendAmount = roundUp8(model.from(target))
        if (sendAmount < model.minFrom) {
            val minTo = model.to(model.minFrom)
            throw Exception(context.getString(R.string.swap_least_you_can_get, formatQuotedAmount(minTo), to.displayName))
        }
        var confirmed = ChangeNowApiClient.getEstimatedAmount(from.ticker, from.network, to.ticker, to.network, formatQuotedAmount(sendAmount))
        if (abs(confirmed.toAmount - target) / target > 0.002) {
            sendAmount += (target - confirmed.toAmount) / model.slope
            sendAmount = maxOf(model.minFrom, roundUp8(sendAmount))
            confirmed = ChangeNowApiClient.getEstimatedAmount(from.ticker, from.network, to.ticker, to.network, formatQuotedAmount(sendAmount))
        }
        return confirmed
    }

    // Execute swap

    fun executeSwap() {
        if (isKusdt) {
            executeKusdtSwap()
            return
        }
        // ChangeNOW only on mainnet (iOS 1c54aa68, audit 2026-12-10-5 M2): on testnet its payout or refund would be a
        // kaspatest: address, and real coins could be paid in. No exchange is made.
        if (com.kachat.app.util.KaspaNetwork.isTestnet) {
            createSwapState = CreateSwapUiState(CreateSwapStatus.FAILED, errorMessage = context.getString(R.string.a1c54_wallet_swap_mainnet_only))
            return
        }
        // The exchange is always made from the send amount: typed, or the reverse quote's answer.
        val amountStr = KaspaUnit.sanitizeAmountInput(amountText)
        val amount = decimalValue(amountStr)?.takeIf { it > 0 } ?: return
        // Only an amount ChangeNOW has just quoted (iOS f5def5c8, audit 2026-12-05, from K
        // Desktop's port): the exchange is checked against this quote's rate. A quote still coming
        // leaves the tap unanswered for the moment; a failed one says why on this step.
        when (estimateState.status) {
            EstimateStatus.SUCCESS -> Unit
            EstimateStatus.FAILED -> {
                createSwapState = CreateSwapUiState(
                    CreateSwapStatus.FAILED,
                    errorMessage = estimateState.errorMessage ?: context.getString(R.string.swap_unavailable),
                )
                return
            }
            EstimateStatus.IDLE, EstimateStatus.LOADING -> return
        }
        val quotedRate = quotedRateFor(estimateState.fromAmount, estimateState.toAmount, amount)
        if (quotedRate == null) {
            // not this amount's quote after all: a new one is asked for, and Swap waits for it
            rescheduleEstimate()
            return
        }
        val from = fromCoin
        val to = toCoin
        val startedOn = account
        // A sale's address as it is now, when the exchange is asked for: its refund address and the
        // address its deposit screen sends from, whatever is picked while ChangeNOW answers (iOS
        // 46bde0ad, audit 2026-12-01-2 L8). None when the Kaspa comes from another wallet (iOS
        // bbb15042, owner 2026-12-04).
        val saleSource: TrestlyTarget? = if (from == SwapCoin.KAS && !saleFromAnotherWallet) kusdtFrom else null
        // nothing picked under From: no exchange (the order's Swap is off too)
        if (from == SwapCoin.KAS && !saleFromAnotherWallet && saleSource == null) return
        // The most that address can send in one transaction (its Max), when known: the deposit
        // ChangeNOW asks for must fit it, or Send KAS from K would refuse (iOS f5def5c8, audit 2026-12-05)
        val saleMost: Long? = if (saleSource == null) null else (saleMaxSompi ?: kusdtFromKasSompi)
        // the payout's tag, for a coin that may need one (iOS audit 2026-11-24 #1)
        val extraId = if (to.needsMemo) payoutExtraIdText.trim().takeIf { it.isNotEmpty() } else null
        if (extraId != null && !to.isValidMemo(extraId)) {
            createSwapState = CreateSwapUiState(CreateSwapStatus.FAILED, errorMessage = context.getString(R.string.swap_invalid_destination_tag))
            return
        }
        createSwapState = CreateSwapUiState(CreateSwapStatus.CREATING)
        val overrideIndex = toAddressOverrideIndex
        val landOnChatting = toChatting
        // exactly the address previewed (iOS e0ecf6ec): its held slot, never one worked out again
        val previewedIndex = freshPayoutIndex
        val previewedAddress = toAddress
        val chattingAddress = walletManager.activeAddressFlow.value
        val typedPayout = payoutAddressText.trim()
        // a Kaspa sale is sent from, and refunded to, the picked address: only one of this
        // account's (an account switched under a listed pick, release audit 2026-11-29 S1), as
        // Send's sendSourceMatchesAccount
        if (saleSource != null && !trestlyTargetIsThisAccount(walletManager, saleSource)) {
            createSwapState = CreateSwapUiState(CreateSwapStatus.FAILED, errorMessage = context.getString(R.string.swap09c_not_this_account))
            return
        }
        // only an address of the signed-in account is a refund address (iOS e0ecf6ec)
        val soldFromIsOwn = saleSource?.let { t -> t.spendingIndex?.let { walletManager.isOwnRegularAddress(t.address, it) } } ?: false
        val refund = saleRefundAddress(from, saleSource, chattingAddress, soldFromIsOwn)
        // this create's session: Swap closing, an account switch or a newer swap ends it (W1)
        val session = java.util.UUID.randomUUID().toString()
        changeNowSession = session

        scope.launch {
            // Into KAS: a fresh, never-used spending address by default (so exchange-received coins
            // can't be chain-linked to everyday spending), unless one was picked. Out of KAS: the
            // address typed for the other coin.
            val payoutAddress = if (to.ticker == "kas" && landOnChatting) {
                // picked on Buy's "where" step (iOS 824a30bb)
                chattingAddress ?: ""
            } else if (to.ticker == "kas" && overrideIndex != null) {
                withContext(Dispatchers.Default) {
                    try { walletManager.deriveSpendingAddress(overrideIndex) } catch (e: Exception) { "" }
                }
            } else if (to.ticker == "kas") {
                // exactly the address previewed (iOS e0ecf6ec, audit 2026-11-29): its held slot,
                // revealed now so it's watched; refused when they differ
                // Checked on chain before it's used, never beside the swap: one tapped within seconds went out
                // unchecked (iOS 7d3fc478, audit 2026-12-07-4 L15); a used one is passed over and the step asks again.
                var passedUsed = false
                val payoutOwner = walletManager.activeAddressFlow.value
                if (previewedIndex != null && previewedAddress.isNotEmpty() &&
                    walletService.spendingAddressUsedState(previewedAddress) == true
                ) {
                    passOverUsedPayout(previewedIndex, payoutOwner)
                    passedUsed = true
                }
                // Swap closed meanwhile: nothing on screen touched
                if (changeNowSession != session) return@launch
                val derived = if (passedUsed) null else withContext(Dispatchers.Default) {
                    val index = previewedIndex ?: return@withContext null
                    val address = runCatching { walletManager.deriveSpendingAddress(index) }.getOrNull() ?: return@withContext null
                    address.takeIf { payoutMatchesPreview(it, previewedAddress) && walletManager.isOwnRegularAddress(it, index) }
                }
                if (derived == null || previewedIndex == null || startedOn != account) {
                    // Swap closed meanwhile: the screen now open (or none) keeps its own state (W1)
                    if (changeNowSession != session) return@launch
                    changeNowSession = null
                    createSwapState = if (startedOn != account) CreateSwapUiState()
                    else CreateSwapUiState(CreateSwapStatus.FAILED, errorMessage = context.getString(R.string.e0e_swap_payout_not_set_up))
                    refreshToAddress()
                    return@launch
                }
                // revealed as every fresh receive address is (Receive, kUSDT Receive, a card buy):
                // watched, hidden while it waits for the Kaspa, and recorded as handed out, so
                // Receive never gives it to someone else (iOS 5d9bb760, audit 2026-12-01 L4)
                try {
                    withContext(Dispatchers.Default) { tokenWallet.revealFreshReceiveAddress(previewedIndex) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    withContext(Dispatchers.Default) { walletManager.extendRegularChain(previewedIndex) }
                }
                derived
            } else {
                typedPayout
            }

            // the account changed while the address was found: it may be the other account's
            if (startedOn != account) {
                if (changeNowSession == session) {
                    changeNowSession = null
                    createSwapState = CreateSwapUiState()
                }
                return@launch
            }
            // Swap closed while the address was revealed: ChangeNOW isn't asked, and the state now
            // on screen belongs to whatever swap is open (iOS 46bde0ad, audit 2026-12-01-3 W1)
            if (changeNowSession != session) return@launch
            if (payoutAddress.isEmpty()) {
                changeNowSession = null
                createSwapState = CreateSwapUiState(CreateSwapStatus.FAILED, errorMessage = context.getString(R.string.swap_enter_payout_address, to.displayName))
                return@launch
            }

            // Every Kaspa address ChangeNOW gets is a mainnet kaspa: one (iOS 1c54aa68, audit 2026-12-10-5 M2): a
            // kaspatest: payout or refund is refused, and no exchange is made.
            if (!changeNowKaspaAddressesAllowed(payoutAddress, payoutIsKaspa = to == SwapCoin.KAS, refund = refund)) {
                if (changeNowSession == session) {
                    changeNowSession = null
                    createSwapState = CreateSwapUiState(CreateSwapStatus.FAILED, errorMessage = context.getString(R.string.a1c54_wallet_swap_mainnet_only))
                }
                return@launch
            }

            try {
                val response = ChangeNowApiClient.createTransaction(
                    from.ticker, from.network, to.ticker, to.network, amountStr, payoutAddress, extraId,
                    refundAddress = refund,
                )
                val payinAddress = response.payinAddress?.trim().orEmpty()
                if (payinAddress.isEmpty()) {
                    // a closed session's failure is said on no screen: no exchange to pay (W1)
                    if (changeNowSession != session) return@launch
                    changeNowSession = null
                    createSwapState = CreateSwapUiState(CreateSwapStatus.FAILED, errorMessage = context.getString(R.string.swap_no_deposit_address))
                    return@launch
                }
                // ChangeNOW's answer must be the exchange asked for (iOS audit 2026-11-24 #6)
                if (!answerMatches(response, from, to, amount, payoutAddress, extraId, refundAddress = refund)) {
                    if (changeNowSession != session) return@launch
                    changeNowSession = null
                    createSwapState = CreateSwapUiState(CreateSwapStatus.FAILED, errorMessage = context.getString(R.string.swap_answer_mismatch))
                    return@launch
                }
                // What the exchange says you get, against the quote shown (iOS f5def5c8, audit
                // 2026-12-05): the deposit's Review opens by itself, so ChangeNOW's own "You Get"
                // is never read before paying. More than 2% under the quote's rate is refused, and
                // a new quote is asked for, so Swap again goes at today's rate, shown.
                if (!rateHolds(response, amount, quotedRate)) {
                    if (changeNowSession != session) return@launch
                    changeNowSession = null
                    createSwapState = CreateSwapUiState(CreateSwapStatus.FAILED, errorMessage = context.getString(R.string.swap_answer_mismatch))
                    if (startedOn == account) rescheduleEstimate()
                    return@launch
                }
                val payinExtraId = response.payinExtraId?.trim()?.takeIf { it.isNotEmpty() }
                // What ChangeNOW expects as the deposit (iOS e0ecf6ec, audit 2026-11-29): its own
                // `fromAmount`, which [answerMatches] allows within 1% of the one typed. The card,
                // Copy Amount and Send KAS from K all use this, never the typed figure.
                val depositAmount = depositAmountText(response.fromAmount, amountStr, amount, from)
                // Sold from one of K's addresses: the deposit ChangeNOW asks for (up to 1% over
                // what was typed, rounded up to the sompi) must fit that address's Max, else Send
                // KAS from K refuses it after the exchange is made (iOS f5def5c8, audit 2026-12-05).
                val depositSompi = KaspaUnit.sompiFromUserText(depositAmount)
                if (saleMost != null && depositSompi != null && depositSompi > saleMost) {
                    if (changeNowSession != session) return@launch
                    changeNowSession = null
                    val label = saleSource?.label ?: context.getString(com.kachat.app.services.WalletOnly.word(R.string.chatting_address))
                    createSwapState = CreateSwapUiState(
                        CreateSwapStatus.FAILED,
                        errorMessage = context.getString(R.string.swapbb_most_can_send, label, "${KaspaUnit.plain(saleMost)} ${KaspaUnit.symbol}"),
                    )
                    return@launch
                }
                val transaction = SwapTransaction(
                    id = response.id,
                    fromTicker = from.ticker,
                    fromNetwork = from.network,
                    toTicker = to.ticker,
                    toNetwork = to.network,
                    fromAmount = depositAmount,
                    toAmount = response.toAmount?.let { formatQuotedAmount(it) } ?: "",
                    payinAddress = payinAddress,
                    payoutAddress = payoutAddress,
                    status = response.status ?: "new",
                    createdAtMillis = System.currentTimeMillis(),
                    payinExtraId = payinExtraId,
                    payoutExtraId = extraId,
                )
                // filed under the account it was made on, even if that changed meanwhile
                if (startedOn != account) {
                    appendToStoredHistory(transaction, startedOn)
                    if (changeNowSession == session) {
                        changeNowSession = null
                        createSwapState = CreateSwapUiState()
                    }
                    return@launch
                }
                history = listOf(transaction) + history
                saveHistory()
                // a sale: its Kaspa goes from the address it was asked from (iOS 46bde0ad, audit
                // 2026-12-01-2 L8)
                if (saleSource != null) noteSaleSource(transaction.id, saleSource)
                // Swap closed (or a newer swap started) while ChangeNOW answered: the exchange is in
                // Buy/Sell History, where its deposit can still be paid, and the screen now open
                // keeps its own amounts, picked address and state (iOS 46bde0ad, audit 2026-12-01-3 W1)
                if (changeNowSession != session) return@launch
                changeNowSession = null
                createSwapState = CreateSwapUiState(CreateSwapStatus.SUCCESS, CreatedSwap(transaction, from, to))
                amountText = ""
                receiveAmountText = ""
                editedSide = AmountSide.SEND
                estimateState = EstimateUiState()
                toAddressOverrideIndex = null
                toChatting = false
                refreshToAddress()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (changeNowSession != session) return@launch
                changeNowSession = null
                createSwapState = if (startedOn != account) CreateSwapUiState()
                else CreateSwapUiState(CreateSwapStatus.FAILED, errorMessage = changeNowMessage(e, from))
            }
        }
    }

    /** The last attempt's failure, said on the step that made it (`SwapFailureNote`), goes once
     *  something is changed or the step shows again: it was about that attempt (iOS 46bde0ad
     *  `clearSwapFailure`, audit 2026-12-01-2 M1). */
    fun clearSwapFailure() {
        if (createSwapState.status != CreateSwapStatus.FAILED) return
        createSwapState = CreateSwapUiState()
    }

    /** The deposit card goes once the coin, direction or account changes (iOS audit #2). */
    private fun clearCreatedSwap() {
        if (createSwapState.status == CreateSwapStatus.CREATING) return
        createSwapState = CreateSwapUiState()
    }

    /** kUSDT: Trestly's code prepares the swap with a minimum 1% under the quote, K shows it in the
     *  approval sheet, and only on Approve signs with the address's key and sends. */
    private fun executeKusdtSwap() {
        val amountIn = kusdtAmountIn ?: return
        val quote = kusdtQuote ?: return
        val target = kusdtTarget ?: return
        val buying = kasIsSendSide
        createSwapState = CreateSwapUiState(CreateSwapStatus.CREATING)
        val paying = "$amountText ${if (buying) "KAS" else "kUSDT"}"
        kusdtExecutingSummary = if (receiveAmountText.isEmpty()) paying
        else "$paying → $receiveAmountText ${if (buying) "kUSDT" else "KAS"}"
        val summary = kusdtExecutingSummary
        // what the notice of its background time says
        com.kachat.app.services.tokens.TradeBackgroundTime.summary = summary
        val startedOn = account
        // this trade's session: Swap closing, an account switch or a newer trade ends it (M4)
        val session = java.util.UUID.randomUUID().toString()
        kusdtSession = session
        scope.launch {
            try {
                val done = trestlyTrade.run(
                    method = "kusdt_swap",
                    params = swapParams(buying, amountIn, minimumOut(quote)),
                    target = target,
                    native = true,
                    ask = { request ->
                        kusdtExecuting = false
                        val approved = askKusdt(request, session)
                        kusdtExecuting = approved && kusdtSession == session
                        approved
                    },
                    isClosed = { kusdtSession != session },
                )
                val text = trestlyTrade.recordSwap(done, target) ?: context.getString(R.string.swap_sent)
                // Swap closed or another trade started meanwhile: the trade is filed (history,
                // bell), and this screen's state is left to whoever owns it now
                if (kusdtSession != session) return@launch
                kusdtSession = null
                notice = text
                createSwapState = CreateSwapUiState()
                amountText = ""
                receiveAmountText = ""
                kusdtQuote = null
                estimateState = EstimateUiState()
            } catch (e: CancellationException) {
                throw e
            } catch (e: TrestlyProvider.ProviderError) {
                // A trade that may have gone out goes in the bell too, whether or not Swap is still
                // open (iOS 46bde0ad, audit 2026-12-01-2 M3: closed during "Sending…", nothing said
                // so), and in the bell of the account it started on, even after a switch (W4)
                if (e.maybeSent) trestlyTrade.recordMaybeSent(e, summary, startedOn)
                if (kusdtSession != session) return@launch
                kusdtSession = null
                createSwapState = if (e.code == TrestlyProvider.Code.REJECTED) CreateSwapUiState()
                else CreateSwapUiState(CreateSwapStatus.FAILED, errorMessage = e.message)
            } catch (e: Exception) {
                if (kusdtSession != session) return@launch
                kusdtSession = null
                createSwapState = CreateSwapUiState(CreateSwapStatus.FAILED, errorMessage = e.message)
            } finally {
                // a newer trade's "Sending…" cover is that trade's to lift
                if (kusdtSession == null || kusdtSession == session) kusdtExecuting = false
            }
        }
    }

    /** Shows the approval and waits for Approve or Decline (closing the sheet declines). A trade
     *  whose Swap has closed (or that a newer one replaced) is declined at once, never shown (iOS
     *  5d9bb760, audit 2026-12-01 M4). */
    private suspend fun askKusdt(request: TrestlyApproval, session: String): Boolean {
        if (kusdtSession != session) return false
        // an older approval still up is answered first, so its wait never hangs
        val older = kusdtApproval
        kusdtApproval = request
        if (older != null && older !== request) older.respond(false)
        try {
            return request.await()
        } finally {
            if (kusdtApproval === request) kusdtApproval = null
        }
    }

    /**
     * A kUSDT swap through Trestly's pool, into Buy/Sell History (iOS b49a021d `recordKusdtSwap`,
     * owner 2026-11-27). Amounts as people type them ("10", "0.26"); "finished" once the network
     * accepted it, "sending" while it may still land (Refresh Status checks the network, not
     * ChangeNOW).
     */
    fun recordKusdtSwap(
        txid: String, bought: Boolean, amountIn: Long, amountOut: Long, address: String, confirmed: Boolean,
        /** The account signed in when the trade started ([TrestlyTrade.Done.account]). */
        forAccount: String? = null,
        /** The coins it spent ("txid:index"), so a trade still "Sending" is only marked failed once a node lists
         *  them all unspent (iOS 1c54aa68, audit 2026-12-10-6 MO1). */
        spent: List<String> = emptyList(),
    ) {
        val owner = (forAccount ?: account)?.lowercase() ?: return
        val swap = kusdtSwapTransaction(txid, bought, amountIn, amountOut, address, confirmed, System.currentTimeMillis())
        // Accounts switched while the trade ran: it goes into the history of the account that made
        // it, never the one now signed in (iOS d88891ea, audit 2026-11-27 L3).
        if (owner != account) {
            val stored = loadHistory(owner)
            if (stored.any { it.id == txid }) return
            appendToStoredHistory(swap, owner)
            // its coins, so "failed" is only ever proven (iOS 1c54aa68, audit 2026-12-10-6 MO1)
            if (!confirmed) noteTrestlyInputs(spent, txid, owner, listOf(swap) + stored)
            return
        }
        if (history.any { it.id == txid }) return
        history = listOf(swap) + history
        saveHistory()
        if (!confirmed) noteTrestlyInputs(spent, txid, owner, history)
    }

    /** A deposit's fee was raised ([SlowSends], iOS 47463893 `sendReplaced`): the swap names the try that counts. */
    fun sendReplaced(old: String, new: String) {
        if (history.none { it.kasSendTxId.equals(old, ignoreCase = true) }) return
        history = history.map { if (it.kasSendTxId.equals(old, ignoreCase = true)) it.copy(kasSendTxId = new.lowercase()) else it }
        saveHistory()
    }

    /** K sent the deposit for this swap ("Send KAS from K"): kept on the swap, so the deposit
     *  screen stops offering a second payment (iOS d88891ea `recordDepositSent`, audit 2026-11-27
     *  M1). An empty [txId] (a send cancelled mid-submit, which may still land) counts too. */
    fun recordDepositSent(swapId: String, txId: String) {
        if (history.none { it.id == swapId }) return
        history = history.map { if (it.id == swapId) it.copy(kasSendTxId = txId) else it }
        saveHistory()
        if (unconfirmedDeposits.containsKey(swapId)) {
            unconfirmedDeposits = unconfirmedDeposits - swapId
            saveUnconfirmedDeposits()
        }
    }

    // Deposits whose outcome is unknown (iOS 1c54aa68, audit 2026-12-10-5 L6, 2026-12-10-6 MO1)

    /** A deposit K sent that got no answer. [spent]: the coins it spent ("txid:index"), read from a node's mempool
     *  copy of it, and [address] the address they're on. Null (a copy never seen): the send is never offered again
     *  by itself. */
    data class UnconfirmedDeposit(
        val txId: String,
        val sentAtMs: Long,
        val spent: List<String>? = null,
        val address: String? = null,
    )

    /** A deposit's send that got no answer (iOS 1c54aa68 `recordDepositOutcomeUnknown`): recorded as sent, so it's
     *  never paid twice at a tap, and shown "Not confirmed" until the network or ChangeNOW says it arrived. */
    fun recordDepositOutcomeUnknown(swapId: String, txId: String) {
        if (history.none { it.id == swapId }) return
        history = history.map { if (it.id == swapId) it.copy(kasSendTxId = txId) else it }
        saveHistory()
        unconfirmedDeposits = unconfirmedDeposits + (swapId to UnconfirmedDeposit(txId, System.currentTimeMillis(), address = saleSources[swapId]?.address))
        saveUnconfirmedDeposits()
        // its inputs, while a node still holds it (audit 2026-12-10-6 MO1)
        scope.launch { captureDepositInputs(swapId) }
    }

    /** Reads the deposit's inputs from a node's mempool copy, once, while one still holds it. */
    private suspend fun captureDepositInputs(swapId: String) {
        val entry = unconfirmedDeposits[swapId]?.takeIf { it.spent == null } ?: return
        val startedOn = account ?: return
        val inputs = try {
            withContext(Dispatchers.IO) { nodePoolManager.mempoolEntryInputs(entry.txId) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (inputs.isNullOrEmpty()) return
        val current = unconfirmedDeposits[swapId]
        if (account != startedOn || current == null || current.txId != entry.txId || current.spent != null) return
        unconfirmedDeposits = unconfirmedDeposits + (swapId to current.copy(spent = inputs))
        saveUnconfirmedDeposits()
    }

    /**
     * Checks a "Not confirmed" deposit, from the deposit screen's status loop (iOS 1c54aa68
     * `checkUnconfirmedDeposit`): accepted (or seen by ChangeNOW) clears the mark; known not accepted after the
     * grace period, with every coin it spent still unspent on a node, offers the send again. Anything unknown
     * changes nothing.
     */
    suspend fun checkUnconfirmedDeposit(swapId: String) {
        val first = unconfirmedDeposits[swapId] ?: return
        val startedOn = account ?: return
        val swap = history.firstOrNull { it.id == swapId }
        if (swap != null && !SwapOutcomes.waitsForDeposit(swap.status)) {
            clearUnconfirmedDeposit(swapId, first.txId, startedOn)
            return
        }
        if (first.spent == null) captureDepositInputs(swapId)
        val entry = unconfirmedDeposits[swapId]
        if (account != startedOn || entry == null || entry.txId != first.txId) return
        val outcome = provenOutcome(entry.txId, entry.spent, entry.address)
        if (account != startedOn || unconfirmedDeposits[swapId] != entry) return
        when (SwapOutcomes.depositAction(outcome, entry.sentAtMs, System.currentTimeMillis())) {
            SwapOutcomes.DepositAction.CLEAR -> clearUnconfirmedDeposit(swapId, entry.txId, startedOn)
            SwapOutcomes.DepositAction.OFFER_AGAIN -> {
                // known not to have landed (its coins are all still there): the send is offered again
                val before = history.firstOrNull { it.id == swapId }
                if (before != null) {
                    val after = SwapOutcomes.depositOfferedAgain(before, entry.txId)
                    if (after != before) {
                        history = history.map { if (it.id == swapId) after else it }
                        saveHistory()
                    }
                }
                unconfirmedDeposits = unconfirmedDeposits - swapId
                saveUnconfirmedDeposits()
            }
            SwapOutcomes.DepositAction.WAIT -> Unit
        }
    }

    private fun clearUnconfirmedDeposit(swapId: String, txId: String, startedOn: String) {
        if (account != startedOn || unconfirmedDeposits[swapId]?.txId != txId) return
        unconfirmedDeposits = unconfirmedDeposits - swapId
        saveUnconfirmedDeposits()
    }

    /** What the network says of [txId] (iOS 1c54aa68 `transactionOutcome`): the REST API Settings names, then a
     *  node's mempool. */
    private suspend fun transactionOutcome(txId: String): SwapOutcomes.TransactionOutcome {
        var status: Int? = null
        var readable = false
        var accepted = false
        try {
            val base = settingsRepository.get().kaspaRestUrl.first().trim().removeSuffix("/")
            val url = "$base/transactions/$txId?inputs=false&outputs=false&resolve_previous_outpoints=no"
            withContext(Dispatchers.IO) {
                okHttpClient.get().newCall(okhttp3.Request.Builder().url(url).build()).execute().use { response ->
                    status = response.code
                    if (response.code == 200) {
                        val body = response.body?.let { b -> if (b.contentLength() > 1_000_000L) null else b.string() }
                        val json = body?.let { runCatching { com.google.gson.JsonParser.parseString(it) }.getOrNull() }
                        if (json != null && json.isJsonObject) {
                            readable = true
                            val flag = json.asJsonObject.get("is_accepted")
                            accepted = flag != null && flag.isJsonPrimitive && flag.asJsonPrimitive.isBoolean && flag.asBoolean
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return SwapOutcomes.TransactionOutcome.UNKNOWN
        }
        return SwapOutcomes.transactionOutcome(status, readable, accepted) {
            try {
                withContext(Dispatchers.IO) { nodePoolManager.isInMempool(txId) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }

    /** [transactionOutcome], where "not accepted" also needs a node to list every coin it spent as still unspent
     *  (iOS 1c54aa68 `provenOutcome`, audit 2026-12-10-6 MO1). */
    private suspend fun provenOutcome(txId: String, spent: List<String>?, address: String?): SwapOutcomes.TransactionOutcome =
        SwapOutcomes.proven(transactionOutcome(txId), spent, address) { outpoints, at ->
            // a node's list only, up to three nodes asked, never REST (iOS `nodeListsUnspent` on `getUtxosByAddressesSourced`)
            val listed = try {
                withContext(Dispatchers.IO) { nodePoolManager.getUtxosByAddressesFromNodes(listOf(at)) }
                    ?.mapTo(HashSet()) { "${it.outpoint.transactionId.lowercase()}:${it.outpoint.index.toUInt()}" }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            SwapOutcomes.listsEvery(outpoints, listed)
        }

    // kUSDT trades still "Sending" (iOS 1c54aa68, audit 2026-12-10-6 MO1)

    /** Notes a "Sending" trade's inputs for [owner], keeping only trades still "Sending" there. */
    private fun noteTrestlyInputs(spent: List<String>, txid: String, owner: String, history: List<SwapTransaction>) {
        storeTrestlyInputs(SwapOutcomes.trestlyInputsKept(loadTrestlyInputs(owner), history, txid, spent), owner)
    }

    /**
     * A kUSDT trade's outcome, "not accepted" only when proven by its coins. Its inputs include the pool's and the
     * token's covenant coins, which are never at the trading address, so "every coin listed there" was never true and a
     * failed trade stayed "Sending" forever (iOS 47463893, audit 2026-12-17-2). Only the address's own coins can be
     * checked: a trade that landed spent every input, so one of them a node (never the REST API alone) still lists
     * unspent at the address proves it didn't, on two looks ten minutes apart (one still waiting in a mempool looks the
     * same). Nothing listed, or no node answer, stays unknown.
     */
    private suspend fun trestlyOutcome(swap: SwapTransaction): SwapOutcomes.TransactionOutcome {
        val owner = account ?: return SwapOutcomes.TransactionOutcome.UNKNOWN
        val outcome = transactionOutcome(swap.id)
        if (outcome != SwapOutcomes.TransactionOutcome.NOT_ACCEPTED) return outcome
        val spent = loadTrestlyInputs(owner)[swap.id]
        val address = swap.payinAddress
        if (spent.isNullOrEmpty() || address.isNullOrEmpty()) return SwapOutcomes.TransactionOutcome.UNKNOWN
        val listed = try {
            withContext(Dispatchers.IO) { nodePoolManager.getUtxosByAddressesFromNodes(listOf(address)) }
                ?.mapTo(HashSet()) { "${it.outpoint.transactionId.lowercase()}:${it.outpoint.index.toUInt()}" }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return SwapOutcomes.TransactionOutcome.UNKNOWN
        val (verdict, since) = SwapOutcomes.trestlyUnspentLook(
            anyListed = SwapOutcomes.listsAny(spent, listed),
            firstSeenMs = trestlyUnspentSince[swap.id],
            nowMs = System.currentTimeMillis(),
        )
        if (since == null) trestlyUnspentSince.remove(swap.id) else trestlyUnspentSince[swap.id] = since
        return verdict
    }

    /** When each "Sending" kUSDT trade's inputs were first seen still unspent at its address (in memory, as iOS). */
    private val trestlyUnspentSince = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * A kUSDT swap still "Sending" an hour on whose transaction the network doesn't have: marked failed, never
     * "Sending" forever (iOS 1c54aa68 `checkStuckTrestlySwaps`, audit 2026-12-10-5 L6), but only once a node still
     * lists every coin it spent; a trade with no coins noted stays "Sending" (audit 2026-12-10-6 MO1). Run when
     * Buy/Sell History shows.
     */
    suspend fun checkStuckTrestlySwaps() {
        val startedOn = account ?: return
        val now = System.currentTimeMillis()
        val stuck = history.filter { SwapOutcomes.isStuckTrestly(it, now) }.take(SwapOutcomes.STUCK_CHECK_LIMIT)
        for (swap in stuck) {
            val outcome = trestlyOutcome(swap)
            if (account != startedOn) return
            val current = history.firstOrNull { it.id == swap.id } ?: continue
            if (current.status.lowercase() != "sending") continue
            val status = SwapOutcomes.stuckStatus(outcome) ?: continue
            history = history.map { if (it.id == swap.id) it.copy(status = status) else it }
            saveHistory()
        }
    }

    /** For the detail page's Refresh: the fresh status on success (history updated either way).
     *  A kUSDT swap asks the network whether its transaction was accepted. */
    suspend fun refreshSwapStatusNow(id: String): String? {
        history.firstOrNull { it.id == id }?.takeIf { it.isTrestly }?.let { swap ->
            if (!namesRegistry.get().isAccepted(id)) {
                // an hour on and the network doesn't have it, its coins all still there: not sent (iOS 1c54aa68,
                // audit 2026-12-10-5 L6, 2026-12-10-6 MO1)
                if (SwapOutcomes.isStuckTrestly(swap, System.currentTimeMillis()) &&
                    trestlyOutcome(swap) == SwapOutcomes.TransactionOutcome.NOT_ACCEPTED &&
                    history.firstOrNull { it.id == id }?.status?.lowercase() == "sending"
                ) {
                    history = history.map { if (it.id == id) it.copy(status = "failed") else it }
                    saveHistory()
                    return "failed"
                }
                return history.firstOrNull { it.id == id }?.status ?: swap.status
            }
            if (history.any { it.id == id }) {
                history = history.map { if (it.id == id) it.copy(status = "finished") else it }
                saveHistory()
            }
            return "finished"
        }
        val response = try {
            ChangeNowApiClient.getTransactionStatus(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return null
        val status = response.status ?: return null
        // only a change is written: each write re-saved the whole history, every 10 s on the
        // deposit screen (iOS d88891ea, audit 2026-11-27 L18)
        val current = history.firstOrNull { it.id == id }
        if (current != null) {
            // a finished swap keeps what really moved, not the quote (iOS 46bde0ad, audit
            // 2026-12-01-3 W5)
            val updated = withChangeNowStatus(current, status, response.amountFrom, response.amountTo)
            if (updated != current) {
                history = history.map { if (it.id == id) updated else it }
                saveHistory()
            }
        }
        return status
    }

    fun deleteSwap(id: String) {
        history = history.filterNot { it.id == id }
        saveHistory()
    }

    // Add to Portfolio

    /** The swaps some portfolio of this account holds right now, as [swapSourceTxId] keys, read
     *  from the saved ledger. Buy/Sell History's Add to Portfolio turns back on once its entry is
     *  deleted (iOS 5d9bb760 `swapKeysInPortfolios`, owner 2026-12-01). */
    suspend fun swapKeysInPortfolios(): Set<String> {
        val wallet = walletManager.activeAddressFlow.value?.takeIf { it.isNotBlank() } ?: return emptySet()
        return try {
            withContext(Dispatchers.IO) {
                database.get().portfolioDao().getAllTransactionsForWalletOnce(wallet).mapNotNull { it.sourceTxId }.toSet()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptySet()
        }
    }

    /** Moves on every Add to Portfolio of a swap: the screens showing "Added to Portfolio" read the
     *  ledger again (iOS 46bde0ad `portfolioRevision`, audit 2026-12-01-2 M11). */
    var portfolioRevision by mutableIntStateOf(0)
        private set

    /** Whether a portfolio of this account holds [swap] now, under its swap key or one of its Kaspa
     *  transactions ([isInPortfolio], iOS 46bde0ad M11), from the saved ledger. */
    suspend fun swapIsInPortfolio(swap: SwapTransaction): Boolean = isInPortfolio(swap, swapKeysInPortfolios())

    fun markAddedToPortfolio(swapId: String) {
        portfolioRevision += 1
        if (history.none { it.id == swapId }) return
        history = history.map { if (it.id == swapId) it.copy(addedToPortfolio = true) else it }
        saveHistory()
    }

    // Agreements

    /**
     * Each provider's agreement on its own (iOS 5d764661, owner 2026-12-15): only the ones offered in this country are
     * asked for ([ExchangeAvailability]). The key from before ([agreementsStorageKey]) means both were accepted.
     */
    enum class AgreementProvider(val raw: String) { CHANGE_NOW("changenow"), TRESTLY("trestly") }

    fun agreementAccepted(provider: AgreementProvider): Boolean {
        @Suppress("UNUSED_VARIABLE") val revision = agreementsRevision
        val account = currentAccount() ?: return false
        return prefs.getBoolean(agreementsStorageKey(AGREEMENTS_VERSION, account), false) ||
            prefs.getBoolean(agreementKey(provider, AGREEMENTS_VERSION, account), false)
    }

    fun acceptAgreements(providers: List<AgreementProvider>) {
        val account = currentAccount() ?: return
        val editor = prefs.edit()
        for (provider in providers) editor.putBoolean(agreementKey(provider, AGREEMENTS_VERSION, account), true)
        editor.apply()
        agreementsRevision += 1
    }

    // History persistence

    private fun loadHistory(account: String?): List<SwapTransaction> {
        account ?: return emptyList()
        return SwapTransaction.listFromJson(prefs.getString(historyKey(account), null))
    }

    private fun saveHistory() {
        history = history.sortedByDescending { it.createdAtMillis }
        val account = account ?: return
        storeHistory(prefs, history, account)
        val ids = history.map { it.id }
        if (ids == savedIds) return
        savedIds = ids
        noteHistoryChanged()
    }

    // Sale sources, deposits with no answer and "Sending" trades' coins, saved per account (iOS 1c54aa68)

    /** A sale's From address for [swapId], saved under the open account (iOS `sellSourceBySwapId.didSet`). */
    private fun noteSaleSource(swapId: String, target: TrestlyTarget) {
        saleSources[swapId] = target
        val owner = account ?: return
        val ids = history.mapTo(HashSet()) { it.id }
        val text = encodeSaleSources(saleSources.filterKeys { it in ids })
        if (text == null) prefs.edit().remove(saleSourcesKey(owner)).apply() else prefs.edit().putString(saleSourcesKey(owner), text).apply()
    }

    /** The open account's saved sale sources, only for swaps still in its history (iOS `restoreSaleSources`). */
    private fun restoreSaleSources() {
        saleSources.clear()
        val owner = account ?: return
        val ids = history.mapTo(HashSet()) { it.id }
        decodeSaleSources(runCatching { prefs.getString(saleSourcesKey(owner), null) }.getOrNull())
            .filterKeys { it in ids }
            .forEach { (id, target) -> saleSources[id] = target }
    }

    private fun loadUnconfirmedDeposits(account: String?): Map<String, UnconfirmedDeposit> {
        account ?: return emptyMap()
        return decodeUnconfirmedDeposits(runCatching { prefs.getString(unconfirmedDepositsKey(account), null) }.getOrNull())
    }

    /** Saved under the open account, only for swaps in its history (iOS `saveUnconfirmedDeposits`). */
    private fun saveUnconfirmedDeposits() {
        val owner = account ?: return
        val ids = history.mapTo(HashSet()) { it.id }
        val kept = unconfirmedDeposits.filterKeys { it in ids }
        val text = encodeUnconfirmedDeposits(kept)
        if (text == null) prefs.edit().remove(unconfirmedDepositsKey(owner)).apply()
        else prefs.edit().putString(unconfirmedDepositsKey(owner), text).apply()
    }

    private fun loadTrestlyInputs(account: String): Map<String, List<String>> =
        decodeTrestlyInputs(runCatching { prefs.getString(trestlyInputsKey(account), null) }.getOrNull())

    private fun storeTrestlyInputs(inputs: Map<String, List<String>>, account: String) {
        val text = encodeTrestlyInputs(inputs)
        if (text == null) prefs.edit().remove(trestlyInputsKey(account)).apply()
        else prefs.edit().putString(trestlyInputsKey(account), text).apply()
    }

    /** An exchange made for an account that is no longer the open one: into its stored list. */
    private fun appendToStoredHistory(transaction: SwapTransaction, account: String?) {
        account ?: return
        val list = (listOf(transaction) + loadHistory(account)).sortedByDescending { it.createdAtMillis }
        storeHistory(prefs, list, account)
        noteHistoryChanged()
    }

    data class PortfolioPrefill(
        /** "buy" | "sell", PortfolioTransactionEntity's types. */
        val type: String,
        val amountKas: Double,
        val fiatValue: Double,
        /** The currency [fiatValue] is in (lowercase ISO code): "usd" for a dollar stablecoin,
         *  null when the other coin isn't money (BTC, ETH...): the entry is then added unpriced and
         *  priced by date (iOS e0ecf6ec, audit 2026-11-29). */
        val currency: String?,
        val timestampMillis: Long,
        val notes: String,
    )

    companion object {
        /** What a KAS-for-kUSDT buy keeps back, exactly as Trestly's pool works out its own max
         *  (`maxKasIn` in kusdt-wallet.js): the KAS locked in the new kUSDT coin (1.5 KAS) and
         *  `FEE_KEEP` (0.3 KAS) for the network fee. Less, and the pool refuses a Max buy. */
        const val FEE_KEPT_FOR_BUY = 30_000_000L
        val kasKeptForBuy: Long get() = WalletToken.KUSDT.kasPerCoinSompi + FEE_KEPT_FOR_BUY

        private const val PREFS = "kachat_swap"
        private const val ESTIMATE_DEBOUNCE_MS = 500L
        private const val LINEAR_QUOTE_TTL_MS = 60_000L

        /** Bump when the agreements' text changes: everyone is asked again. */
        const val AGREEMENTS_VERSION = 1

        /** Where ChangeNOW refunds a Kaspa sale (iOS 09c9e601 `saleRefundAddress`, audit
         *  2026-11-28 L6): the address sold from when it's a regular one, else the Chatting
         *  Address. None for other coins (paid from elsewhere). Only an address of the signed-in
         *  account ([soldFromIsOwn], iOS e0ecf6ec): a pick carried over from another account is
         *  never a refund address; the Chatting Address stands in for it. */
        fun saleRefundAddress(from: SwapCoin, soldFrom: TrestlyTarget?, chattingAddress: String?, soldFromIsOwn: Boolean = true): String? {
            if (from != SwapCoin.KAS) return null
            val index = soldFrom?.spendingIndex
            if (soldFrom != null && index != null && !WalletManager.isQuantumIndex(index) && soldFromIsOwn) return soldFrom.address
            return chattingAddress
        }

        /** Whether the payout address worked out at send time is the one previewed (letter case
         *  aside; iOS e0ecf6ec). An empty preview is never a match. */
        fun payoutMatchesPreview(derived: String, previewed: String): Boolean =
            previewed.isNotEmpty() && derived.equals(previewed, ignoreCase = true)

        /** The deposit amount to store and show (iOS e0ecf6ec `depositAmountText`): ChangeNOW's
         *  answer when it gave one that differs from what was typed (at KAS's 8 places, more for
         *  other coins), else the typed text as typed. KAS is rounded UP to the sompi, so a deposit
         *  is never a sompi short of what ChangeNOW expects. */
        fun depositAmountText(answered: Double?, typed: String, typedValue: Double, coin: SwapCoin): String {
            if (answered == null || !answered.isFinite() || answered <= 0) return typed
            if (answered == typedValue) return typed
            if (coin.ticker == "kas") {
                val sompi = ceil(answered * 100_000_000)
                if (!sompi.isFinite() || sompi <= 0 || sompi >= 1e18) return typed
                var text = String.format(Locale.US, "%.8f", sompi / 100_000_000)
                text = text.trimEnd('0').trimEnd('.')
                return text
            }
            var text = String.format(Locale.US, "%.12f", answered)
            text = text.trimEnd('0').trimEnd('.')
            return text
        }

        /** Tickers whose amount is a US dollar figure (iOS e0ecf6ec `isDollarTicker`): kUSDT and
         *  ChangeNOW's USDT / USDC on any network, and DAI. */
        fun isDollarTicker(ticker: String): Boolean {
            val t = ticker.lowercase()
            return t == "kusdt" || t == "dai" || t.startsWith("usdt") || t.startsWith("usdc")
        }

        fun historyKey(account: String): String = "kachat_swap_history_$account"
        fun agreementsStorageKey(version: Int, account: String): String = "kachat_swap_agreements_v${version}_$account"

        /** One provider's agreement (iOS 5d764661 `agreementKey`). */
        fun agreementKey(provider: AgreementProvider, version: Int, account: String): String =
            "kachat_swap_agreements_v${version}_${provider.raw}_$account"

        /** 1% under the quote: the least the swap goes ahead for, if the pool moves before it lands. */
        fun minimumOut(quote: Long): Long = quote - quote / 100

        /** A typed amount as a number, read the way the field cleans it ("1,5" is 1.5). */
        fun decimalValue(text: String): Double? = KaspaUnit.sanitizeAmountInput(text).toDoubleOrNull()

        /** Plain decimal text for a quoted amount: up to 8 places, trailing zeros trimmed, never
         *  scientific notation (it goes back to ChangeNOW as a `fromAmount`). */
        fun formatQuotedAmount(value: Double): String {
            var text = String.format(Locale.US, "%.8f", value)
            if (text.contains('.')) text = text.trimEnd('0').trimEnd('.')
            return text
        }

        /** Rounded up at the eighth decimal place. */
        fun roundUp8(value: Double): Double = ceil(value * 100_000_000) / 100_000_000

        /**
         * Whether ChangeNOW made the exchange K asked for (iOS audit 2026-11-24 #6): the same payout
         * address (letter case aside), the same coins and networks where it names them, a send amount
         * within 1% of the one asked, and the payout tag if it echoes one. The payout address must be
         * in the answer. A refund address it echoes must be the one K sent (iOS f5def5c8, audit
         * 2026-12-05): a refund elsewhere is Kaspa lost.
         */
        fun answerMatches(
            response: ChangeNowTransaction, from: SwapCoin, to: SwapCoin,
            amount: Double, payoutAddress: String, extraId: String?,
            refundAddress: String? = null,
        ): Boolean {
            fun same(answered: String?, asked: String): Boolean {
                val a = answered?.trim()?.takeIf { it.isNotEmpty() } ?: return true
                return a.equals(asked, ignoreCase = true)
            }
            val payout = response.payoutAddress?.trim() ?: return false
            if (!payout.equals(payoutAddress, ignoreCase = true)) return false
            if (!same(response.fromCurrency, from.ticker) || !same(response.toCurrency, to.ticker) ||
                !same(response.fromNetwork, from.network) || !same(response.toNetwork, to.network)
            ) return false
            response.fromAmount?.let { sent -> if (!(abs(sent - amount) <= amount * 0.01)) return false }
            if (extraId != null) {
                val echoed = response.payoutExtraId
                if (!echoed.isNullOrEmpty() && echoed != extraId) return false
            }
            if (refundAddress != null) {
                val echoed = response.refundAddress?.trim()
                if (!echoed.isNullOrEmpty() && !echoed.equals(refundAddress, ignoreCase = true)) return false
            }
            return true
        }

        /** The created exchange gives at least 98% of the quote's rate for what it takes, when it
         *  names what you get (iOS f5def5c8 `rateHolds`, audit 2026-12-05). Rates, not amounts:
         *  ChangeNOW's send amount may differ from the one typed by up to 1%. */
        fun rateHolds(response: ChangeNowTransaction, amount: Double, quotedRate: Double): Boolean {
            // no figure (or a zero, which no real exchange gives) names nothing to check
            val got = response.toAmount?.takeIf { it > 0 } ?: return true
            val sent = response.fromAmount ?: amount
            if (!got.isFinite() || !sent.isFinite() || sent <= 0 || !quotedRate.isFinite() || quotedRate <= 0) return false
            return got / sent >= quotedRate * 0.98
        }

        /** The rate of a quote for exactly [amount] (within 0.1%): null when the last quote isn't a
         *  usable one for it (iOS f5def5c8 `executeSwap`'s guard). */
        fun quotedRateFor(quotedFrom: Double?, quotedTo: Double?, amount: Double): Double? {
            val f = quotedFrom ?: return null
            val t = quotedTo ?: return null
            if (!(f > 0) || !(t > 0) || !f.isFinite() || !t.isFinite()) return null
            if (!(abs(f - amount) <= amount * 0.001)) return null
            return t / f
        }

        /** What a finished swap adds to Portfolio (iOS `portfolioPrefill`): a buy when KAS came in,
         *  a sell when it went out; null when the amounts don't read as numbers. */
        fun portfolioPrefill(swap: SwapTransaction): PortfolioPrefill? {
            val isKasReceived = swap.toTicker == "kas"
            val amountKas = (if (isKasReceived) swap.toAmount else swap.fromAmount).toDoubleOrNull() ?: return null
            val otherAmount = (if (isKasReceived) swap.fromAmount else swap.toAmount).toDoubleOrNull() ?: return null
            // a dollar stablecoin's amount is US dollars; any other coin's is no price at all: the
            // entry is added unpriced and Portfolio's backfill prices it by date (iOS e0ecf6ec)
            val isDollar = isDollarTicker(if (isKasReceived) swap.fromTicker else swap.toTicker)
            return PortfolioPrefill(
                type = if (isKasReceived) "buy" else "sell",
                amountKas = amountKas,
                fiatValue = if (isDollar) otherAmount else 0.0,
                currency = if (isDollar) "usd" else null,
                timestampMillis = swap.createdAtMillis,
                notes = if (swap.isTrestly) "kUSDT swap (Trestly) ${swap.id}" else "ChangeNOW swap ${swap.id}",
            )
        }

        /** The swap as Add to Portfolio's two steps take it (iOS 5d9bb760 `portfolioCandidate`,
         *  owner 2026-12-01): which portfolio, then the details to check over, as a transaction
         *  from an address's history. Null when its amounts don't read, or no Kaspa moved. */
        fun portfolioCandidate(swap: SwapTransaction): com.kachat.app.ui.screens.portfolio.PortfolioCandidateTransaction? {
            val prefill = portfolioPrefill(swap)?.takeIf { it.amountKas > 0 } ?: return null
            val isKasReceived = swap.toTicker == "kas"
            // Your own address on the Kaspa side: where bought Kaspa landed, or (Trestly) the
            // address that traded. A ChangeNOW sale's pay-in address is ChangeNOW's, so none.
            val address = if (isKasReceived) swap.payoutAddress else if (swap.isTrestly) swap.payinAddress else ""
            return com.kachat.app.ui.screens.portfolio.PortfolioCandidateTransaction.swap(
                swapId = swap.id,
                shownId = swap.id,
                address = address,
                amountKas = prefill.amountKas,
                type = prefill.type,
                timestampMillis = prefill.timestampMillis,
                pricePerKas = if (prefill.currency == null) null else prefill.fiatValue / prefill.amountKas,
                priceCurrency = prefill.currency,
                notes = prefill.notes,
                // its Kaspa transactions, checked for duplicates too (iOS 46bde0ad, audit
                // 2026-12-01-2 M11)
                otherKeys = kaspaTxIds(swap),
            )
        }

        /** What [recordKusdtSwap] files: a [SwapTransaction] from Trestly ([SwapTransaction.TRESTLY]),
         *  its Kaspa txid as the id, both addresses the one it traded from. */
        fun kusdtSwapTransaction(
            txid: String, bought: Boolean, amountIn: Long, amountOut: Long,
            address: String, confirmed: Boolean, createdAtMillis: Long,
        ): SwapTransaction {
            val kas = KaspaUnit.plain(if (bought) amountIn else amountOut)
            val kusdt = TokenAmount.typed(if (bought) amountOut else amountIn, WalletToken.KUSDT)
            return SwapTransaction(
                id = txid,
                fromTicker = if (bought) "kas" else "kusdt", fromNetwork = "kaspa",
                toTicker = if (bought) "kusdt" else "kas", toNetwork = "kaspa",
                fromAmount = if (bought) kas else kusdt, toAmount = if (bought) kusdt else kas,
                payinAddress = address, payoutAddress = address,
                status = if (confirmed) "finished" else "sending",
                createdAtMillis = createdAtMillis,
                kasSendTxId = txid,
                provider = SwapTransaction.TRESTLY,
            )
        }

        /** A ChangeNOW status after which nothing more happens (iOS d88891ea `isEndStatus`). */
        fun isEndStatus(status: String): Boolean = status.lowercase() in END_STATUSES

        /** ChangeNOW is mainnet only (iOS 1c54aa68 `changeNowKaspaAddressesAllowed`, audit 2026-12-10-5 M2): a Kaspa payout
         *  and any refund must be a valid mainnet `kaspa:` address, on a mainnet app. */
        fun changeNowKaspaAddressesAllowed(
            payout: String,
            payoutIsKaspa: Boolean,
            refund: String?,
            isTestnet: Boolean = com.kachat.app.util.KaspaNetwork.isTestnet,
        ): Boolean {
            if (isTestnet) return false
            fun isMainnetKaspa(address: String): Boolean {
                val trimmed = address.trim().lowercase()
                return trimmed.startsWith("kaspa:") && com.kachat.app.util.KaspaAddress.isValid(trimmed)
            }
            if (payoutIsKaspa && !isMainnetKaspa(payout)) return false
            if (refund != null && !isMainnetKaspa(refund)) return false
            return true
        }

        private val END_STATUSES = setOf("finished", "failed", "refunded", "expired")

        /** What's typed ([typedSompi]) is more than the From address can send: more than its Max,
         *  or than it holds while Max isn't known; unknown is never short (iOS bbb15042
         *  `saleIsShort`). Pure, for tests. */
        fun saleExceeds(typedSompi: Long?, maxSompi: Long?, heldSompi: Long?): Boolean {
            val typed = typedSompi ?: return false
            val most = maxSompi ?: heldSompi ?: return false
            return typed > most
        }

        /** The least ChangeNOW takes, from its "deposit_too_small" refusal's body; null for any
         *  other answer (iOS bbb15042 `changeNowMessage`). */
        fun depositMinimum(body: String): Double? = try {
            val answer = com.google.gson.JsonParser.parseString(body).takeIf { it.isJsonObject }?.asJsonObject
            fun JsonObject.child(key: String): JsonObject? = get(key)?.takeIf { it.isJsonObject }?.asJsonObject
            val error = answer?.get("error")?.takeIf { it.isJsonPrimitive }?.asString
            if (error != "deposit_too_small") null
            else answer?.child("payload")?.child("range")?.get("minAmount")
                ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                ?.asDouble?.takeIf { it.isFinite() && it > 0 }
        } catch (e: Exception) {
            null
        }

        /** "Send KAS from K" shows only while ChangeNOW still waits for the deposit and K hasn't
         *  sent it: a second tap paid it twice (iOS d88891ea, audit 2026-11-27 M1). */
        fun offersDepositSend(status: String, kasSendTxId: String?): Boolean =
            kasSendTxId == null && status.lowercase() in setOf("new", "waiting")

        /** The Kaspa K itself can send for [swap]: sold from one of K's addresses ([soldFrom]) and
         *  not paid yet, and its amount reads; null otherwise, as when it's paid from another wallet
         *  (iOS bbb15042 `canSendFromK`). Pure, for tests. */
        fun depositSendSompi(
            swap: SwapTransaction,
            soldFrom: TrestlyTarget?,
            /** No ChangeNOW where K offers none: an old unpaid sale isn't payable from K (iOS 75f61141, audit 2026-12-20 M3). */
            isOffered: Boolean = ExchangeAvailability.allows(ExchangeAvailability.Feature.CHANGE_NOW),
        ): Long? {
            if (!isOffered || swap.fromTicker != "kas" || soldFrom == null || !offersDepositSend(swap.status, swap.kasSendTxId)) return null
            return KaspaUnit.sompiFromUserText(swap.fromAmount)?.takeIf { it > 0 }
        }

        /** The key a ChangeNOW swap is recorded under in Portfolio (iOS `swapSourceTxId`). */
        fun swapSourceTxId(swapId: String): String = "changenow:$swapId"

        /** A kUSDT amount cut to [places] decimals (iOS 5d9bb760 `capDecimals`, audit 2026-12-01
         *  L8): "1.1234567" at 6 is "1.123456"; text with no point, or few enough places, as it is. */
        fun capDecimals(text: String, places: Int): String {
            val dot = text.indexOf('.')
            if (dot < 0) return text
            val fraction = text.substring(dot + 1)
            if (fraction.length <= places) return text
            return text.substring(0, dot + 1) + fraction.take(places)
        }

        private val _historyRevision = kotlinx.coroutines.flow.MutableStateFlow(0)
        /** Bumped whenever Buy/Sell History is saved (a swap added, updated or deleted), for the
         *  Wallet card's count (iOS 5d9bb760 `historyDidChange`). */
        val historyRevision: kotlinx.coroutines.flow.StateFlow<Int> = _historyRevision

        private fun noteHistoryChanged() {
            _historyRevision.value += 1
        }

        /** How many swaps [walletAddress]'s Buy/Sell History holds, read from what's saved, so the
         *  Wallet card can show it without starting the service, whose start holds a fresh payout
         *  address (iOS 5d9bb760 `savedHistoryCount`). Collect [historyRevision] to read it again. */
        fun savedHistoryCount(context: Context, walletAddress: String?): Int {
            val account = walletAddress?.lowercase()?.takeIf { it.isNotEmpty() } ?: return 0
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            // the count saved beside the list, so the card reads a number, not the whole list
            // (iOS 46bde0ad, audit 2026-12-01-2 L36); the list decoded once if there's none yet
            if (prefs.contains(historyCountKey(account))) return prefs.getInt(historyCountKey(account), 0)
            val json = prefs.getString(historyKey(account), null)
            val count = SwapTransaction.listFromJson(json).size
            if (json != null) prefs.edit().putInt(historyCountKey(account), count).apply()
            return count
        }

        /** How many swaps an account's saved list holds, kept beside it (iOS 46bde0ad
         *  `historyCountKey`, audit 2026-12-01-2 L36). */
        fun historyCountKey(account: String): String = "kachat_swap_history_count_$account"

        /** An account's list saved, with its count (iOS 46bde0ad `storeHistory`). */
        private fun storeHistory(prefs: android.content.SharedPreferences, list: List<SwapTransaction>, account: String) {
            // never over what this build couldn't read (iOS 1c54aa68 `SavedList`, audit 2026-12-10-3 M1): unreadable
            // swaps are written back as they were, and a saved text that isn't a list is copied aside first
            val stored = runCatching { prefs.getString(historyKey(account), null) }.getOrNull()
            val read = SwapTransaction.readList(stored)
            if (read.notAList && stored != null) {
                val aside = com.kachat.app.util.SavedJsonList.asideKey(historyKey(account))
                if (!prefs.contains(aside)) prefs.edit().putString(aside, stored).apply()
            }
            prefs.edit()
                .putString(historyKey(account), com.kachat.app.util.SavedJsonList.keeping(SwapTransaction.listToJson(list), read.unreadable))
                .putInt(historyCountKey(account), list.size)
                .apply()
        }

        /** [swap] with ChangeNOW's [status], and once finished its actual amounts in place of the
         *  quote's (iOS 46bde0ad, audit 2026-12-01-3 W5), so Add to Portfolio records what really
         *  moved. An amount not above 0 (or not given) leaves the stored one. */
        fun withChangeNowStatus(swap: SwapTransaction, status: String, amountFrom: Double?, amountTo: Double?): SwapTransaction {
            var updated = swap.copy(status = status)
            if (status.lowercase() == "finished") {
                if (amountFrom != null && amountFrom.isFinite() && amountFrom > 0) updated = updated.copy(fromAmount = formatQuotedAmount(amountFrom))
                if (amountTo != null && amountTo.isFinite() && amountTo > 0) updated = updated.copy(toAmount = formatQuotedAmount(amountTo))
            }
            return updated
        }

        // Swaps and Portfolio (iOS 46bde0ad, audit 2026-12-01-2 M11)

        /** The swap's own Kaspa transactions, under which it may also be in a portfolio (added from
         *  that address's history, as a plain transaction): a Trestly trade's id is its Kaspa txid,
         *  and a ChangeNOW sale K paid has its deposit's (iOS 46bde0ad `kaspaTxIds(of:)`). */
        fun kaspaTxIds(swap: SwapTransaction): List<String> {
            val ids = ArrayList<String>()
            if (swap.isTrestly) ids.add(swap.id)
            val sent = swap.kasSendTxId
            if (!sent.isNullOrEmpty() && sent !in ids) ids.add(sent)
            return ids
        }

        /** Whether [keys] (portfolio rows' `sourceTxId`s) hold this swap: under its swap key
         *  ([swapSourceTxId]) or one of its Kaspa transactions (iOS 46bde0ad `isInPortfolio`). */
        fun isInPortfolio(swap: SwapTransaction, keys: Set<String>): Boolean =
            swapSourceTxId(swap.id) in keys || kaspaTxIds(swap).any { it in keys }

        /** The other keys a Kaspa transaction may be in a portfolio under: the swap it was part of,
         *  added from Buy/Sell History (a Trestly trade with this txid, or a ChangeNOW sale whose
         *  deposit K paid with it) (iOS 46bde0ad `portfolioKeys(forKaspaTxId:)`). Pure: [history]
         *  is the account's saved list. */
        fun portfolioKeys(kaspaTxId: String, history: List<SwapTransaction>): List<String> {
            if (kaspaTxId.isEmpty()) return emptyList()
            val keys = mutableListOf(swapSourceTxId(kaspaTxId))
            for (swap in history) {
                if (swap.id != kaspaTxId && swap.kasSendTxId == kaspaTxId) keys.add(swapSourceTxId(swap.id))
            }
            return keys
        }

        /** [portfolioKeys] from [walletAddress]'s saved Buy/Sell History, read without starting the
         *  service. */
        fun portfolioKeys(context: Context, walletAddress: String?, kaspaTxId: String): List<String> =
            portfolioKeys(kaspaTxId, storedHistory(context, walletAddress))

        /** The Kaspa transactions of the account's swaps that [keys] (one portfolio's `sourceTxId`s)
         *  already hold as a swap, added from Buy/Sell History: Import Address leaves these out, so a
         *  swap isn't counted twice (iOS 46bde0ad `kaspaTxIdsHeldAsSwaps`, audit 2026-12-01-3 W2).
         *  Pure: [history] is the account's saved list. */
        fun kaspaTxIdsHeldAsSwaps(keys: Set<String>, history: List<SwapTransaction>): Set<String> {
            if (keys.isEmpty()) return emptySet()
            val ids = HashSet<String>()
            for (swap in history) if (isInPortfolio(swap, keys)) ids.addAll(kaspaTxIds(swap))
            return ids
        }

        /** [kaspaTxIdsHeldAsSwaps] from [walletAddress]'s saved Buy/Sell History. */
        fun kaspaTxIdsHeldAsSwaps(context: Context, walletAddress: String?, keys: Set<String>): Set<String> =
            if (keys.isEmpty()) emptySet() else kaspaTxIdsHeldAsSwaps(keys, storedHistory(context, walletAddress))

        /** An account's saved Buy/Sell History as it is. */
        private fun storedHistory(context: Context, walletAddress: String?): List<SwapTransaction> {
            val account = walletAddress?.lowercase()?.takeIf { it.isNotEmpty() } ?: return emptyList()
            return SwapTransaction.listFromJson(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(historyKey(account), null))
        }

        /**
         * The account is being removed (Delete Account): its swap history and its accepted
         * agreements, every version (iOS `SwapService.removeAllData`, audit 2026-11-24 #5).
         */
        fun removeAllData(context: Context, walletAddress: String) {
            val account = walletAddress.lowercase()
            val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            editor.remove(historyKey(account))
            editor.remove(com.kachat.app.util.SavedJsonList.asideKey(historyKey(account)))
            editor.remove(historyCountKey(account))
            // its sale sources, deposits with no answer and trades' coins (iOS 1c54aa68)
            editor.remove(saleSourcesKey(account))
            editor.remove(unconfirmedDepositsKey(account))
            editor.remove(trestlyInputsKey(account))
            for (version in 1..AGREEMENTS_VERSION) {
                editor.remove(agreementsStorageKey(version, account))
                for (provider in AgreementProvider.entries) editor.remove(agreementKey(provider, version, account))
            }
            editor.apply()
        }

        // Saved per account (iOS 1c54aa68's keys)

        fun saleSourcesKey(account: String): String = "kachat_swap_sale_sources_$account"
        fun unconfirmedDepositsKey(account: String): String = "kachat_swap_unconfirmed_deposits_$account"
        fun trestlyInputsKey(account: String): String = "kachat_swap_trestly_inputs_$account"

        private fun JsonObject.stringAt(key: String): String? =
            get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

        private fun parseObject(text: String?): JsonObject? = text?.let {
            runCatching { com.google.gson.JsonParser.parseString(it) }.getOrNull()?.takeIf { e -> e.isJsonObject }?.asJsonObject
        }

        /** Sale sources by swap id as saved (label, address, spending index); null when there are none. */
        internal fun encodeSaleSources(sources: Map<String, TrestlyTarget>): String? {
            if (sources.isEmpty()) return null
            val json = JsonObject()
            for ((id, target) in sources) json.add(id, JsonObject().apply {
                addProperty("label", target.label)
                addProperty("address", target.address)
                target.spendingIndex?.let { addProperty("spendingIndex", it) }
            })
            return json.toString()
        }

        internal fun decodeSaleSources(text: String?): Map<String, TrestlyTarget> {
            val json = parseObject(text) ?: return emptyMap()
            val out = HashMap<String, TrestlyTarget>()
            for ((id, value) in json.entrySet()) {
                val o = value.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val label = o.stringAt("label") ?: continue
                val address = o.stringAt("address")?.takeIf { it.isNotEmpty() } ?: continue
                val index = o.get("spendingIndex")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                    ?.let { runCatching { it.asBigDecimal.intValueExact() }.getOrNull() }
                out[id] = TrestlyTarget(label, address, index)
            }
            return out
        }

        /** Deposits with no answer by swap id as saved; null when there are none. */
        internal fun encodeUnconfirmedDeposits(deposits: Map<String, UnconfirmedDeposit>): String? {
            if (deposits.isEmpty()) return null
            val json = JsonObject()
            for ((id, d) in deposits) json.add(id, JsonObject().apply {
                addProperty("txId", d.txId)
                addProperty("sentAt", d.sentAtMs)
                d.spent?.let { spent -> add("spent", com.google.gson.JsonArray().apply { spent.forEach { add(it) } }) }
                d.address?.let { addProperty("address", it) }
            })
            return json.toString()
        }

        internal fun decodeUnconfirmedDeposits(text: String?): Map<String, UnconfirmedDeposit> {
            val json = parseObject(text) ?: return emptyMap()
            val out = HashMap<String, UnconfirmedDeposit>()
            for ((id, value) in json.entrySet()) {
                val o = value.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                // an entry that can't be read keeps its "Not confirmed" mark off, never offers a send
                val txId = o.stringAt("txId") ?: continue
                val sentAt = o.get("sentAt")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                    ?.let { runCatching { it.asLong }.getOrNull() } ?: continue
                val spent = o.get("spent")?.takeIf { it.isJsonArray }?.asJsonArray?.let { array ->
                    array.mapNotNull { e -> e.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString }
                        .takeIf { it.size == array.size() }
                }
                out[id] = UnconfirmedDeposit(txId, sentAt, spent, o.stringAt("address"))
            }
            return out
        }

        /** "Sending" trades' coins by trade txid as saved; null when there are none. */
        internal fun encodeTrestlyInputs(inputs: Map<String, List<String>>): String? {
            if (inputs.isEmpty()) return null
            val json = JsonObject()
            for ((id, spent) in inputs) json.add(id, com.google.gson.JsonArray().apply { spent.forEach { add(it) } })
            return json.toString()
        }

        internal fun decodeTrestlyInputs(text: String?): Map<String, List<String>> {
            val json = parseObject(text) ?: return emptyMap()
            val out = HashMap<String, List<String>>()
            for ((id, value) in json.entrySet()) {
                val array = value.takeIf { it.isJsonArray }?.asJsonArray ?: continue
                val spent = array.mapNotNull { e -> e.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString }
                // a partly unreadable list is no proof: left out, so the trade stays "Sending"
                if (spent.size == array.size() && spent.isNotEmpty()) out[id] = spent
            }
            return out
        }
    }
}
