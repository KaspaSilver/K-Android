package com.kachat.app.services

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.gson.JsonObject
import com.kachat.app.R
import com.kachat.app.models.SwapCoin
import com.kachat.app.models.SwapAddress
import com.kachat.app.models.SwapTransaction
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Swap (iOS 518fdc8c `SwapService`, the Wallet tab's Swap and Buy): KAS for coins on other networks
 * through ChangeNOW, opened only after its third-party agreement ("Before You Swap"). kUSDT through
 * Trestly's pool was here too until Trestly closed (iOS cf8b57dd); past Trestly swaps still read.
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
    private val nodePoolManager: NodePoolManager,
    /** Refresh Status on a past kUSDT swap asks the network whether its transaction was accepted
     *  (iOS `KachatNamesRegistry.isAccepted`). Lazy: only a Refresh reads it. */
    private val namesRegistry: dagger.Lazy<com.kachat.app.services.kachatnames.KachatNamesRegistry>,
    /** The saved Portfolio ledger, read for [swapKeysInPortfolios] (iOS 5d9bb760). Lazy: only a
     *  swap's details read it. */
    private val database: dagger.Lazy<com.kachat.app.services.database.KaChatDatabase>,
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

    /** A sale's address, picked on the order's From row, by ChangeNOW exchange id: its deposit
     *  screen sends from it (iOS bbb15042 `sellSourceBySwapId`, owner 2026-12-04). A sale paid from
     *  another wallet has none, and K offers no send for it. In memory: only the deposit screen
     *  right after the exchange reads it. Cleared on an account switch (audit 2026-11-28 L7). */
    val sellSourceBySwapId: MutableMap<String, SwapAddress> = HashMap()

    var estimateState by mutableStateOf(EstimateUiState())
        private set
    var createSwapState by mutableStateOf(CreateSwapUiState())
        private set

    private var estimateJob: Job? = null

    /** A sale's From: one of K's addresses (iOS cf8b57dd `saleFrom`; the kUSDT swap's address
     *  before Trestly closed). Null with [saleFromAnotherWallet] (or nothing picked). */
    var saleFrom by mutableStateOf<SwapAddress?>(null)
        private set
    /** [saleFrom] was tapped by the person, not a default pick (iOS efebfbf2 + 09c9e601
     *  `pickedByPerson`). Kept here, not in the step, so it lasts through the step going and coming
     *  back, as iOS's NavigationStack keeps it. */
    var saleFromPickedByPerson by mutableStateOf(false)
        private set
    /** Selling Kaspa for another network's coin: it comes from a wallet outside K (From > Another
     *  Wallet, iOS bbb15042 `saleFromAnotherWallet`). Otherwise From is [saleFrom], and nothing is
     *  picked while both are unset. */
    var saleFromAnotherWallet by mutableStateOf(false)
        private set
    /** The most the From address can send in one transaction after the network fee: Max (iOS
     *  bbb15042 `saleMaxSompi`). Null while it isn't known. */
    var saleMaxSompi by mutableStateOf<Long?>(null)
        private set
    /** The Swap screen's ChangeNOW exchange now being created (iOS 46bde0ad `changeNowSession`,
     *  audit 2026-12-01-3 W1): a create still in flight when Swap
     *  closes, the account changes or a newer swap starts only files its exchange into the history.
     *  It never touches the next swap's state, amounts or payout address. Main thread only. */
    private var changeNowSession: String? = null
    /** Bumped when the agreements are accepted or the account changes ([agreementsAccepted]). */
    private var agreementsRevision by mutableIntStateOf(0)

    val fromCoin: SwapCoin get() = if (kasIsSendSide) SwapCoin.KAS else otherCoin
    val toCoin: SwapCoin get() = if (kasIsSendSide) otherCoin else SwapCoin.KAS

    init {
        account = currentAccount()
        history = loadHistory(account)
        savedIds = history.map { it.id }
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
        sellSourceBySwapId.clear()
        history = loadHistory(now)
        savedIds = history.map { it.id }
        estimateJob?.cancel()
        balanceJob?.cancel()
        saleFrom = null
        saleFromPickedByPerson = false
        saleFromAnotherWallet = false
        saleMaxSompi = null
        saleFromKasSompi = null
        toAddressOverrideIndex = null
        toChatting = false
        payoutAddressText = ""
        payoutExtraIdText = ""
        amountText = ""
        receiveAmountText = ""
        editedSide = AmountSide.SEND
        estimateState = EstimateUiState()
        changeNowSession = null
        createSwapState = CreateSwapUiState()
        refreshToAddress()
        agreementsRevision += 1
    }

    /**
     * Swap went away (the screen left composition): a "creating" state goes back to idle, so the
     * next open starts clean (iOS 5d9bb760 `swapScreenClosed`, audit 2026-12-01 M4; the kUSDT
     * approval it declined left with Trestly, iOS cf8b57dd).
     */
    fun swapScreenClosed() {
        // a ChangeNOW create still in flight only files its exchange (iOS 46bde0ad, audit
        // 2026-12-01-3 W1)
        changeNowSession = null
        if (createSwapState.status == CreateSwapStatus.CREATING) createSwapState = CreateSwapUiState()
    }

    /** The sale's From address's Kaspa, for "Available" (iOS cf8b57dd `saleFromKasSompi`). Null
     *  until read ([refreshSaleBalance]). */
    var saleFromKasSompi by mutableStateOf<Long?>(null)
        private set
    private var balanceJob: Job? = null

    /** Raised as each read of it ends, the same number or not: a sale's Max is worked out again
     *  after every one (iOS bbb15042). */
    var saleBalanceReads by mutableStateOf(0)
        private set

    /** The address [saleFromKasSompi] was read for. */
    private var saleFromKasAddress: String? = null

    /** A new swap screen (iOS 09c9e601 `resetPickedAddress`, audit 2026-11-28 M5): no address
     *  picked for an earlier swap carries in. */
    fun resetPickedAddress() {
        saleFrom = null
        saleFromPickedByPerson = false
        saleFromAnotherWallet = false
        saleMaxSompi = null
        refreshSaleBalance()
        rescheduleEstimate()
    }

    /** Kaspa sold through ChangeNOW, the one order with a From row (iOS bbb15042 `isCoinSale`;
     *  every sale since kUSDT left, iOS cf8b57dd). */
    val isCoinSale: Boolean get() = kasIsSendSide

    /** From is settled: an address of K's, or another wallet. */
    val hasSaleSource: Boolean get() = saleFromAnotherWallet || saleFrom != null

    /** From: one of K's addresses, or another wallet (null) (iOS bbb15042 `setSaleSource`). The
     *  quote is the same from anywhere, so it stays. */
    fun setSaleSource(target: SwapAddress?) {
        clearSwapFailure()
        saleFromAnotherWallet = target == null
        if (target?.address != saleFrom?.address) saleMaxSompi = null
        saleFrom = target
        saleFromPickedByPerson = target != null
        refreshSaleBalance()
    }

    /** The From address can't send what's typed ([saleExceeds], iOS bbb15042 `saleIsShort`). */
    val saleIsShort: Boolean
        get() = isCoinSale && !saleFromAnotherWallet && saleFrom != null &&
            saleExceeds(KaspaUnit.sompiFromUserText(amountText), saleMaxSompi, saleFromKasSompi)

    /**
     * Max for a sale: what one transaction can send from the address after its fee (iOS bbb15042
     * `readSaleMax`), once its balance is known. [read] is the wallet's own Max, with the sale's
     * own address standing in for ChangeNOW's deposit address, which isn't known until the exchange
     * is made. The order calls it as From or its balance changes; an answer for an address no
     * longer picked is dropped.
     */
    suspend fun readSaleMax(read: suspend (SwapAddress) -> Long) {
        if (!isCoinSale) return
        val target = saleFrom ?: return
        val held = saleFromKasSompi ?: return
        val most: Long? = if (held == 0L) 0L else try {
            read(target)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (isCoinSale && saleFrom?.address == target.address) saleMaxSompi = most
    }

    /** Reads a sale's From address's Kaspa (iOS cf8b57dd `refreshSaleBalance`; the kUSDT swap's
     *  address before Trestly closed). Its Max follows from [readSaleMax] once it's read. */
    fun refreshSaleBalance() {
        balanceJob?.cancel()
        // From another wallet, or nothing picked yet: no balance of K's stands for it (iOS bbb15042)
        val target = saleFrom
        if (!isCoinSale || target == null) {
            saleFromKasSompi = null
            saleFromKasAddress = null
            saleMaxSompi = null
            return
        }
        val address = target.address
        // another address: the last one's balance never stands in for it (audit 2026-11-28 L2)
        if (saleFromKasAddress != address) saleFromKasSompi = null
        saleFromKasAddress = address
        if (address.equals(walletManager.activeAddressFlow.value, ignoreCase = true)) {
            if (walletService.balanceKnown.value) saleFromKasSompi = walletService.balance.value
        }
        balanceJob = scope.launch {
            val utxos = withContext(Dispatchers.IO) { nodePoolManager.getUtxosByAddress(address) } ?: return@launch
            if (saleFrom?.address != address) return@launch
            saleFromKasSompi = utxos.sumOf { it.utxoEntry.amount }
            saleBalanceReads++
        }
    }

    /** Max: "You Send" becomes all the sale's From address can send (iOS cf8b57dd). */
    fun setMaxAmount() {
        if (!isCoinSale) return
        val max = saleMaxSompi?.takeIf { it > 0 } ?: return
        val whole = max / 100_000_000L
        val frac = String.format(Locale.US, "%08d", max % 100_000_000L).trimEnd('0')
        typeAmount(if (frac.isEmpty()) "$whole" else "$whole.$frac")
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
        clearQuotedAmount()
        rescheduleEstimate()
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
        amountText = KaspaUnit.sanitizeAmountInput(text)
        editedSide = AmountSide.SEND
        receiveAmountText = ""
        rescheduleEstimate()
    }

    /** "You Get" typed: the reverse quote will fill "You Send" with what that costs. */
    fun typeReceiveAmount(text: String) {
        clearSwapFailure()
        receiveAmountText = KaspaUnit.sanitizeAmountInput(text)
        editedSide = AmountSide.GET
        amountText = ""
        rescheduleEstimate()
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
     *  out elsewhere (waiting receive addresses), held for the swap so none of them gives it out
     *  meanwhile (iOS e0ecf6ec `heldFreshPayoutIndex`). The same slot while it's still unrevealed.
     *  Regular, as ChangeNOW pays it: a quantum (P2SH) address isn't one it's known to take (iOS
     *  cf8b57dd). */
    private fun heldFreshPayoutIndex(): Int? =
        walletManager.holdFreshRegularIndex(WalletManager.FreshSlotPurpose.SWAP_PAYOUT)

    fun refreshToAddress() {
        if (toChatting) {
            freshPayoutIndex = null
            toAddress = walletManager.activeAddressFlow.value ?: ""
            return
        }
        val override = toAddressOverrideIndex
        val fresh = if (override == null) heldFreshPayoutIndex() else null
        freshPayoutIndex = fresh
        scope.launch {
            val address = withContext(Dispatchers.Default) {
                val index = override ?: fresh ?: return@withContext ""
                try { walletManager.deriveSpendingAddress(index) } catch (e: Exception) { "" }
            }
            // still the choice it was worked out for (not the Chatting Address meanwhile)
            if (!toChatting && override == toAddressOverrideIndex && fresh == freshPayoutIndex) toAddress = address
        }
    }

    // Live quote

    /** Debounced live quote: re-fires on every relevant change rather than a "Get Rate" tap. */
    private fun rescheduleEstimate() {
        estimateJob?.cancel()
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
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                estimateState = EstimateUiState(status = EstimateStatus.FAILED, errorMessage = changeNowMessage(e, from))
            }
        }
    }

    /** ChangeNOW's refusal of too small an amount as a sentence with its minimum ("Send at least
     *  8.59 KAS."), not its raw answer; anything else as it is (iOS bbb15042 `changeNowMessage`). */
    private fun changeNowMessage(error: Exception, from: SwapCoin): String? {
        val least = (error as? ChangeNowError.Http)?.let { depositMinimum(it.body) } ?: return error.message
        val amount = com.kachat.app.ui.screens.KaspaAmountGrouping.grouped(formatQuotedAmount(least))
        return context.getString(R.string.swapbb_send_at_least, "$amount ${if (from == SwapCoin.KAS) "KAS" else from.displayName}")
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
        val saleSource: SwapAddress? = if (from == SwapCoin.KAS && !saleFromAnotherWallet) saleFrom else null
        // nothing picked under From: no exchange (the order's Swap is off too)
        if (from == SwapCoin.KAS && !saleFromAnotherWallet && saleSource == null) return
        // The most that address can send in one transaction (its Max), when known: the deposit
        // ChangeNOW asks for must fit it, or Send KAS from K would refuse (iOS f5def5c8, audit 2026-12-05)
        val saleMost: Long? = if (saleSource == null) null else (saleMaxSompi ?: saleFromKasSompi)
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
        if (saleSource != null && !saleSourceIsThisAccount(saleSource)) {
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
                val derived = withContext(Dispatchers.Default) {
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
                // revealed as every fresh receive address is: watched, hidden while it waits for the
                // Kaspa, and recorded as handed out, so nothing gives it to someone else (iOS
                // 5d9bb760, audit 2026-12-01 L4; iOS cf8b57dd `revealFreshRegularAddress`, TokenWallet's
                // before)
                try {
                    withContext(Dispatchers.Default) { revealFreshRegularAddress(previewedIndex) }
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
                    val label = saleSource?.label ?: context.getString(R.string.chatting_address)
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
                if (saleSource != null) sellSourceBySwapId[transaction.id] = saleSource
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

    /**
     * The sale's address is one of the account signed in now (release audit 2026-11-29 S1, as Send's
     * `sendSourceMatchesAccount`): the Chatting Address must be the signed-in one, a spending slot
     * must derive to its address. A pick listed from the previous account's rows is refused rather
     * than sold from or refunded to. (Was `trestlyTargetIsThisAccount` before Trestly closed, iOS
     * cf8b57dd.)
     */
    private fun saleSourceIsThisAccount(source: SwapAddress): Boolean {
        if (walletManager.loggedOutFlow.value) return false
        val derived = source.spendingIndex?.let { index -> runCatching { walletManager.deriveSpendingAddress(index) }.getOrNull() }
        return saleSourceMatchesAccount(source, walletManager.activeAddressFlow.value, derived)
    }

    /**
     * A fresh regular address handed out (the swap's payout): revealed up to its slot, so it's
     * watched, and hidden while it waits for its first payment (iOS cf8b57dd
     * `WalletManager.revealFreshRegularAddress`; TokenWallet's `revealFreshReceiveAddress` before).
     */
    private fun revealFreshRegularAddress(index: Int) {
        if (walletManager.isLoggedOut || WalletManager.isQuantumIndex(index)) return
        val owner = walletManager.activeAddressFlow.value ?: return
        fun maxIndex(): Int = walletManager.getActiveAccount()?.let { WalletManager.legacyMaxSpendingIndex(it) } ?: -1
        val newlyRevealed = index > maxIndex()
        // up to that slot; any it passes that are handed out elsewhere stay hidden as waiting
        walletManager.extendRegularChain(index, owner = owner)
        if (walletManager.activeAddressFlow.value != owner || !newlyRevealed || index > maxIndex()) return
        walletManager.hideWaitingReceiveAddress(owner, index)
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

    /** K sent the deposit for this swap ("Send KAS from K"): kept on the swap, so the deposit
     *  screen stops offering a second payment (iOS d88891ea `recordDepositSent`, audit 2026-11-27
     *  M1). An empty [txId] (a send cancelled mid-submit, which may still land) counts too. */
    fun recordDepositSent(swapId: String, txId: String) {
        if (history.none { it.id == swapId }) return
        history = history.map { if (it.id == swapId) it.copy(kasSendTxId = txId) else it }
        saveHistory()
    }

    /** For the detail page's Refresh: the fresh status on success (history updated either way).
     *  A past kUSDT swap (Trestly, until iOS cf8b57dd) asks the network whether its transaction
     *  was accepted. */
    suspend fun refreshSwapStatusNow(id: String): String? {
        history.firstOrNull { it.id == id }?.takeIf { it.isTrestly }?.let { swap ->
            if (!namesRegistry.get().isAccepted(id)) return swap.status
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

    /** Swap opens only once ChangeNOW's agreement is accepted on this account (Trestly's was beside
     *  it until Trestly closed, iOS cf8b57dd). */
    val agreementsAccepted: Boolean
        get() {
            @Suppress("UNUSED_VARIABLE") val revision = agreementsRevision
            val key = currentAccount()?.let { agreementsStorageKey(AGREEMENTS_VERSION, it) } ?: return false
            return prefs.getBoolean(key, false)
        }

    fun acceptAgreements() {
        val key = currentAccount()?.let { agreementsStorageKey(AGREEMENTS_VERSION, it) } ?: return
        prefs.edit().putBoolean(key, true).apply()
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
        fun saleRefundAddress(from: SwapCoin, soldFrom: SwapAddress?, chattingAddress: String?, soldFromIsOwn: Boolean = true): String? {
            if (from != SwapCoin.KAS) return null
            val index = soldFrom?.spendingIndex
            if (soldFrom != null && index != null && !WalletManager.isQuantumIndex(index) && soldFromIsOwn) return soldFrom.address
            return chattingAddress
        }

        /** [saleSourceIsThisAccount]'s rule, pure: [chatting] is the signed-in Chatting Address,
         *  [derived] the source's spending slot's address on that account (null when it can't be
         *  worked out, or for the Chatting Address). */
        fun saleSourceMatchesAccount(source: SwapAddress, chatting: String?, derived: String?): Boolean =
            if (source.spendingIndex == null) {
                chatting != null && chatting.equals(source.address, ignoreCase = true)
            } else {
                derived != null && derived.equals(source.address, ignoreCase = true)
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

        /** Tickers whose amount is a US dollar figure (iOS e0ecf6ec `isDollarTicker`): kUSDT (past swaps) and
         *  ChangeNOW's USDT / USDC on any network, and DAI. */
        fun isDollarTicker(ticker: String): Boolean {
            val t = ticker.lowercase()
            return t == "kusdt" || t == "dai" || t.startsWith("usdt") || t.startsWith("usdc")
        }

        fun historyKey(account: String): String = "kachat_swap_history_$account"
        fun agreementsStorageKey(version: Int, account: String): String = "kachat_swap_agreements_v${version}_$account"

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

        /** A ChangeNOW status after which nothing more happens (iOS d88891ea `isEndStatus`). */
        fun isEndStatus(status: String): Boolean = status.lowercase() in END_STATUSES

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
        fun depositSendSompi(swap: SwapTransaction, soldFrom: SwapAddress?): Long? {
            if (swap.fromTicker != "kas" || soldFrom == null || !offersDepositSend(swap.status, swap.kasSendTxId)) return null
            return KaspaUnit.sompiFromUserText(swap.fromAmount)?.takeIf { it > 0 }
        }

        /** The key a ChangeNOW swap is recorded under in Portfolio (iOS `swapSourceTxId`). */
        fun swapSourceTxId(swapId: String): String = "changenow:$swapId"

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
            prefs.edit()
                .putString(historyKey(account), SwapTransaction.listToJson(list))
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
            editor.remove(historyCountKey(account))
            for (version in 1..AGREEMENTS_VERSION) editor.remove(agreementsStorageKey(version, account))
            editor.apply()
        }
    }
}
