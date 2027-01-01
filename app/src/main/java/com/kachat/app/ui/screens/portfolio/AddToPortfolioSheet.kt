package com.kachat.app.ui.screens.portfolio

import com.kachat.app.ui.screens.*

import com.kachat.app.util.tr
import com.kachat.app.R
import androidx.compose.foundation.layout.statusBars

import androidx.compose.foundation.layout.navigationBarsPadding

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBackIos
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.services.ColdStorageAddressDiscovery
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.formatFiatAmount
import com.kachat.app.util.formatKasAmount
import com.kachat.app.viewmodels.PortfolioViewModel
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * What Add to Portfolio records (iOS `PortfolioCandidateTransaction`): an on-chain transaction from
 * an address's history, or a swap from Buy/Sell History (iOS 5d9bb760, owner 2026-12-01: the same
 * two steps as a transaction).
 */
data class PortfolioCandidateTransaction(
    /** What the Transaction (or Swap) section shows: the txid, ChangeNOW's exchange id, or a
     *  Trestly trade's Kaspa txid. */
    val txId: String,
    /** Your own address it came from or went to, recorded with the row; empty for none. */
    val address: String,
    val amountKas: Double,
    val isOutgoing: Boolean,
    val timestampMillis: Long,
    /** What the row is recorded under, so adding it again warns: the txid, or for a swap
     *  [com.kachat.app.services.SwapService.swapSourceTxId]. */
    val sourceTxId: String,
    val isSwap: Boolean = false,
    /** A swap's type ("buy" / "sell"), its price when the other coin was dollars, and its note. */
    val presetType: String? = null,
    val presetPricePerKas: Double? = null,
    /** Lowercase currency code of [presetPricePerKas]. */
    val presetPriceCurrency: String? = null,
    val presetNotes: String? = null,
    /** Other keys the same money may already be recorded under, checked for duplicates too (iOS
     *  46bde0ad, audit 2026-12-01-2 M11): for a swap, its Kaspa transaction ids (a Trestly trade's
     *  id, a ChangeNOW sale's deposit K paid), which an add from the address's history records. */
    val otherKeys: List<String> = emptyList(),
) {
    companion object {
        fun of(tx: ColdStorageAddressDiscovery.AddressTransaction, address: String) = PortfolioCandidateTransaction(
            txId = tx.txId,
            address = address,
            amountKas = tx.amountSompi / 100_000_000.0,
            isOutgoing = tx.sent,
            // A transaction with no block time yet is still in the mempool; "now" is the honest
            // stand-in and the date is editable anyway.
            timestampMillis = tx.blockTimeMillis ?: System.currentTimeMillis(),
            sourceTxId = tx.txId,
        )

        /** A ChangeNOW or Trestly swap (iOS 5d9bb760 `init(swapId:shownId:...)`). */
        fun swap(
            swapId: String, shownId: String, address: String, amountKas: Double, type: String,
            timestampMillis: Long, pricePerKas: Double?, priceCurrency: String?, notes: String,
            /** The swap's Kaspa txids ([com.kachat.app.services.SwapService.kaspaTxIds], M11). */
            otherKeys: List<String> = emptyList(),
        ) = PortfolioCandidateTransaction(
            txId = shownId,
            address = address,
            amountKas = amountKas,
            isOutgoing = type == "sell",
            timestampMillis = timestampMillis,
            sourceTxId = com.kachat.app.services.SwapService.swapSourceTxId(swapId),
            isSwap = true,
            presetType = type,
            presetPricePerKas = pricePerKas,
            presetPriceCurrency = priceCurrency,
            presetNotes = notes,
            otherKeys = com.kachat.app.services.SwapService.swapSourceTxId(swapId).let { own -> otherKeys.filter { it != own } },
        )

        /** The price a candidate brings with it, as typed text: a swap paid in dollars, when the app
         *  counts in that currency too; null means the day's price is looked up (iOS 5d9bb760). */
        fun presetPriceText(candidate: PortfolioCandidateTransaction, appCurrency: String): String? {
            val price = candidate.presetPricePerKas ?: return null
            if (!(price > 0) || !price.isFinite()) return null
            if (!candidate.presetPriceCurrency.equals(appCurrency, ignoreCase = true)) return null
            return trimmedAmount(price, 6)
        }
    }
}

/**
 * Adds an on-chain transaction to a portfolio: pick the portfolio, then check over what is being
 * recorded, then confirm. Mirrors iOS's `AddToPortfolioSheet`.
 *
 * Two steps rather than one long form. The portfolio is the decision that changes what everything
 * after it belongs to, and a half sheet cannot hold a picker AND five fields without becoming a
 * scroll.
 */
@Composable
fun AddToPortfolioSheet(
    tx: ColdStorageAddressDiscovery.AddressTransaction,
    /** The address the transaction was viewed under - recorded with the row. */
    address: String,
    viewModel: PortfolioViewModel,
    onDismiss: () -> Unit,
    onAdded: (String) -> Unit,
) {
    AddToPortfolioSheet(
        candidate = remember(tx, address) { PortfolioCandidateTransaction.of(tx, address) },
        viewModel = viewModel,
        onDismiss = onDismiss,
        onAdded = onAdded,
    )
}

/** [AddToPortfolioSheet] for any candidate: a transaction, or a swap from Buy/Sell History. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToPortfolioSheet(
    candidate: PortfolioCandidateTransaction,
    viewModel: PortfolioViewModel,
    onDismiss: () -> Unit,
    onAdded: (String) -> Unit,
) {
    com.kachat.app.util.AppText.init(androidx.compose.ui.platform.LocalContext.current)
    val colors = LocalAppColors.current
    // A full sheet everywhere it opens (iOS 5d9bb760, owner 2026-12-01): the details step is a
    // whole form.
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val portfolios by viewModel.portfolios.collectAsState()
    val activePortfolioId by viewModel.activePortfolioId.collectAsState()
    val currencyCode by viewModel.currency.collectAsState()

    val amountKas = candidate.amountKas
    // Editable, like iOS: the block time is when the chain saw it, which is not always when the
    // trade you are recording actually happened.
    var timestamp by remember { mutableStateOf(candidate.timestampMillis) }
    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }

    var selectedId by remember { mutableStateOf<String?>(null) }
    var selectedName by remember { mutableStateOf("") }
    // Money leaving the address is a sale, money arriving is a buy. Both editable: a transfer
    // between your own addresses is neither, and only you know which it was. A swap brings its own.
    var type by remember { mutableStateOf(candidate.presetType ?: if (candidate.isOutgoing) "sell" else "buy") }
    var amountText by remember { mutableStateOf(trimmedAmount(amountKas)) }
    // A swap paid in dollars carries its own price, used when the app counts in dollars too;
    // otherwise the day's price, as for any transaction (iOS 5d9bb760).
    var priceText by remember { mutableStateOf(PortfolioCandidateTransaction.presetPriceText(candidate, currencyCode).orEmpty()) }
    // a swap's own note, else the transaction ID, as Import Address writes it (iOS bbb15042, owner
    // 2026-12-04)
    var notes by remember { mutableStateOf(candidate.presetNotes ?: candidate.txId) }
    var isLookingUpPrice by remember { mutableStateOf(false) }
    var alreadyAdded by remember { mutableStateOf(false) }
    // Set on the first Confirm tap, so a second tap before the sheet closes adds nothing (iOS 5848fb0).
    var isSaving by remember { mutableStateOf(false) }
    // The row couldn't be saved: said here, the sheet left open and Confirm working again (iOS 1c54aa68, audit 2026-12-10-7).
    var saveError by remember { mutableStateOf<String?>(null) }
    com.kachat.app.ui.components.PanelNotice(stringResource(com.kachat.app.R.string.msg_not_saved), saveError) { saveError = null }
    // Every key this transaction may already be in a portfolio under: its own, the swap's Kaspa
    // transactions, and for a plain transaction the Buy/Sell History swap it belongs to (iOS
    // 46bde0ad, audit 2026-12-01-2 M11). Worked out once, as the sheet opens.
    val duplicateKeys = remember(candidate) {
        com.kachat.app.services.PortfolioSwapKeys.duplicateKeys(
            sourceTxId = candidate.sourceTxId,
            otherKeys = candidate.otherKeys,
            isSwap = candidate.isSwap,
            txId = candidate.txId,
            swapKeysForTxId = { viewModel.swapPortfolioKeys(it) },
        )
    }
    // With no portfolio (every one deleted, iOS 5213b7a2, owner 2026-12-01) step 1 makes one first.
    val hasNoPortfolios by viewModel.hasNoPortfolios.collectAsState()
    var newPortfolioName by remember { mutableStateOf(com.kachat.app.services.PortfolioManager.defaultName(1)) }
    val haptic = com.kachat.app.util.rememberHaptics()

    // The price ON THAT DAY, not today's: today's price on a transaction from last year would
    // quietly misstate every figure the portfolio derives from it.
    LaunchedEffect(timestamp) {
        // a swap's own price is already in: nothing to look up
        if (priceText.isNotEmpty()) return@LaunchedEffect
        // testnet Kaspa has no price (iOS audit 2026-12-10-5 L4)
        if (!portfolioValuesOnMainnet()) return@LaunchedEffect
        isLookingUpPrice = true
        // its own moment, as iOS: local midnight is the day before in UTC, which the price is kept by, east of it
        val price = viewModel.historicalPrice(timestamp)
        isLookingUpPrice = false
        // Never overwrite something already typed - the lookup can land late.
        if (priceText.isEmpty() && price != null) priceText = trimmedAmount(price, 6)
    }

    val amount = amountText.replace(',', '.').toDoubleOrNull()
    val price = priceText.replace(',', '.').toDoubleOrNull()
    val total = if (amount != null && price != null) amount * price else null

    com.kachat.app.ui.theme.IosSheetColors(grouped = true) {
        val colors = LocalAppColors.current
        ModalBottomSheet(shape = com.kachat.app.ui.theme.IosSheetShape, tonalElevation = com.kachat.app.ui.theme.IosSheetTonalElevation, windowInsets = androidx.compose.foundation.layout.WindowInsets.statusBars, onDismissRequest = onDismiss, sheetState = sheetState, containerColor = colors.background) {
            // The sheet runs down behind the navigation bar, as iOS's does behind the home indicator;
            // its content stays above it.
            Column(Modifier.navigationBarsPadding()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (selectedId == null && hasNoPortfolios && portfolios.isEmpty()) {
                        Text(tr(R.string.kp_add_to_portfolio_9eb23), color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        // No portfolio yet: name one, and the details step opens on it (iOS 5213b7a2).
                        CreateFirstPortfolioSection(
                            name = newPortfolioName,
                            onNameChange = { newPortfolioName = it },
                            onCreate = { name ->
                                viewModel.createPortfolio(name) { made ->
                                    if (made == null) return@createPortfolio
                                    haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                                    selectedId = made.id
                                    selectedName = made.name
                                    alreadyAdded = made.id in viewModel.portfolioIdsContaining(duplicateKeys)
                                }
                            },
                        )
                    } else if (selectedId == null) {
                        Text(tr(R.string.kp_add_to_portfolio_9eb23), color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        // iOS's list section header over the portfolios.
                        Text(tr(R.string.kp_which_portfolio_a39e0), color = colors.textSecondary, fontSize = 13.sp)
                        // Which portfolios already hold this transaction, so the duplicate is visible
                        // while the choice is being made rather than only after it - same as iOS, and the
                        // same question the swap chooser asks. Under any of its keys (M11).
                        val duplicateIds = viewModel.portfolioIdsContaining(duplicateKeys)
                        portfolios.forEach { portfolio ->
                            val isDuplicate = portfolio.id in duplicateIds
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(colors.surface)
                                    .clickable {
                                        selectedId = portfolio.id
                                        selectedName = portfolio.name
                                        alreadyAdded = isDuplicate
                                    }
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(portfolio.name, color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
                                    when {
                                        isDuplicate -> Text(
                                            tr(R.string.kp_already_added_26837),
                                            color = Color_Warning,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        portfolio.id == activePortfolioId -> Text(
                                            tr(R.string.kp_current_4fc0e),
                                            color = KaspaTeal,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                                Icon(Icons.Default.KeyboardArrowRight, null, tint = colors.textSecondary)
                            }
                        }
                        // iOS's section footer: what is about to be recorded, so the choice is
                        // made with the transaction in view.
                        // Translated (iOS's "Sent %@ on %@" / "Received %@ on %@" keys), the
                        // date in the phone's own format.
                        val summaryDate = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(Date(timestamp))
                        Text(
                            stringResource(
                                if (candidate.isOutgoing) com.kachat.app.R.string.shell54_sent_on else com.kachat.app.R.string.shell54_received_on,
                                formatKasAmount(amountKas),
                                summaryDate,
                            ),
                            color = colors.textSecondary,
                            fontSize = 13.sp
                        )
                    } else {
                        // Back / title / Confirm on one row, the way iOS's navigation bar carries them -
                        // rather than a full-width button the form has to be scrolled past to reach.
                        // iOS 26: Back and Confirm (semibold) on glass capsules, the title in headline.
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SheetBarButton(stringResource(com.kachat.app.R.string.back), onClick = { selectedId = null })
                            // iOS's step-2 title (navigationTitle "Transaction Details").
                            Text(
                                tr(R.string.kp_transaction_details_ef1f8),
                                color = colors.textPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 17.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                            )
                            SheetBarButton(
                                tr(R.string.kp_confirm_04a21),
                                emphasized = true,
                                onClick = {
                                    if (isSaving) return@SheetBarButton
                                    val finalAmount = amount ?: return@SheetBarButton
                                    isSaving = true
                                    // No price yet (the lookup still running, or it failed) and none
                                    // typed: the row carries the import's "price loading" marker, so it
                                    // reads as pending, not as bought for nothing, and the background
                                    // backfill prices it by its date. A typed 0 is a price (iOS f5def5c8).
                                    val typedNotes = notes.trim()
                                    val priceMissing = portfolioValuesOnMainnet() && type != "transfer" && total == null && priceText.trim().isEmpty()
                                    val savedNotes = when {
                                        !priceMissing -> typedNotes.ifEmpty { null }
                                        typedNotes.isEmpty() -> com.kachat.app.repository.PRICE_LOADING_NOTE
                                        else -> "$typedNotes · ${com.kachat.app.repository.PRICE_LOADING_NOTE}"
                                    }
                                    viewModel.addTransaction(
                                        type = type,
                                        amountKas = finalAmount,
                                        fiatValue = total ?: 0.0,
                                        timestampMillis = timestamp,
                                        notes = savedNotes,
                                        portfolioId = selectedId,
                                        sourceAddress = candidate.address.ifEmpty { null },
                                        sourceTxId = candidate.sourceTxId,
                                        // the price was looked up and shown in it (iOS e0ecf6ec)
                                        currency = currencyCode,
                                        onSaved = { saved ->
                                            if (saved) {
                                                onAdded(selectedName)
                                                onDismiss()
                                            } else {
                                                // never looks done when it isn't; the unreadable sentence only when that's why
                                                isSaving = false
                                                saveError = viewModel.unsavedNotice()
                                            }
                                        },
                                    )
                                },
                                // An amount the portfolio can't store (past the supply cap) can't be confirmed.
                                enabled = amount != null && amount > 0 && !isSaving &&
                                    PortfolioViewModel.kasToSompiOrNull(amount) != null,
                            )
                        }

                        if (alreadyAdded) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color_Warning.copy(alpha = 0.12f))
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Warning, null, tint = Color_Warning, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    tr(R.string.kp_this_transaction_is_already_in_adding_c9362, selectedName.ifEmpty { stringResource(com.kachat.app.R.string.shell54_this_portfolio) }),
                                    color = colors.textSecondary,
                                    fontSize = 12.sp
                                )
                            }
                        }

                        Text(tr(R.string.kp_type_3deb7), color = colors.textSecondary, fontSize = 12.sp)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("buy" to tr(R.string.kp_buy_7ceca), "sell" to tr(R.string.kp_sell_fa3cf), "transfer" to stringResource(com.kachat.app.R.string.portfolio_type_transfer)).forEach { (value, label) ->
                                val active = type == value
                                Text(
                                    text = label,
                                    color = if (active) KaspaTeal else colors.textSecondary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (active) KaspaTeal.copy(alpha = 0.15f) else colors.surface)
                                        .clickable { type = value }
                                        .padding(vertical = 10.dp),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                            }
                        }

                        // iOS's Section("Amount and price") over Amount, Price per KAS and Total.
                        Text(tr(R.string.kp_amount_and_price_08599), color = colors.textSecondary, fontSize = 12.sp)
                        com.kachat.app.ui.theme.IosTextField(
                            value = amountText,
                            // Thousands commas while shown, stored plain (iOS 40c5258).
                            onValueChange = { amountText = KaspaAmountGrouping.ungrouped(it, previous = amountText) },
                            visualTransformation = KaspaAmountGrouping.visualTransformation,
                            label = { Text(stringResource(com.kachat.app.R.string.shell54_amount_unit, KaspaUnit.symbol), color = colors.textSecondary) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        com.kachat.app.ui.theme.IosTextField(
                            value = priceText,
                            // Thousands commas while shown, stored plain (iOS 40c5258).
                            onValueChange = { priceText = KaspaAmountGrouping.ungrouped(it, previous = priceText) },
                            visualTransformation = KaspaAmountGrouping.visualTransformation,
                            label = { Text(stringResource(com.kachat.app.R.string.shell54_price_per_kas), color = colors.textSecondary) },
                            trailingIcon = {
                                if (isLookingUpPrice) {
                                    com.kachat.app.ui.theme.IosActivityIndicator(strokeWidth = 1.5.dp, modifier = Modifier.size(16.dp), color = colors.textSecondary)
                                }
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (total != null) {
                            Text(stringResource(com.kachat.app.R.string.shell54_total_value, formatFiatAmount(total, currencyCode)), color = colors.textSecondary, fontSize = 13.sp)
                        }
                        com.kachat.app.ui.theme.IosTextField(
                            value = notes,
                            onValueChange = { notes = it },
                            label = { Text(tr(R.string.kp_note_optional_4e395), color = colors.textSecondary) },
                            singleLine = false,
                            maxLines = 3,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(tr(R.string.kp_date_eb9a4), color = colors.textSecondary, fontSize = 12.sp)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { showDatePicker = true },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text(
                                    SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(timestamp)),
                                    color = colors.textPrimary,
                                    fontSize = 13.sp
                                )
                            }
                            OutlinedButton(
                                onClick = { showTimePicker = true },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text(
                                    SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(timestamp)),
                                    color = colors.textPrimary,
                                    fontSize = 13.sp
                                )
                            }
                        }

                        Text(
                            if (candidate.isSwap) stringResource(R.string.wallet_swap) else tr(R.string.kp_transaction_1a7b7),
                            color = colors.textSecondary, fontSize = 12.sp,
                        )
                        Text(
                            candidate.txId,
                            color = colors.textPrimary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            // Recording the txid is what lets a later add of the same transaction warn
                            // instead of silently double-counting it.
                            tr(R.string.kp_recorded_with_the_row_so_this_5ca27),
                            color = colors.textSecondary,
                            fontSize = 11.sp
                        )
                        Spacer(Modifier.height(4.dp))
                    }
                }
            }
        }
    }

    if (showDatePicker) {
        val state = rememberDatePickerState(initialSelectedDateMillis = com.kachat.app.ui.screens.covenants.CovenantTime.utcDay(timestamp, java.util.TimeZone.getDefault()))
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    // Keep the time of day: the picker returns midnight UTC for the chosen day,
                    // and replacing the whole timestamp with it would silently move the entry.
                    state.selectedDateMillis?.let { picked ->
                        timestamp = onPickedDay(timestamp, picked, java.util.TimeZone.getDefault())
                    }
                    showDatePicker = false
                }) { Text(stringResource(com.kachat.app.R.string.ok), color = KaspaTeal, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text(stringResource(com.kachat.app.R.string.cancel), color = colors.textSecondary)
                }
            },
        ) {
            DatePicker(state = state)
        }
    }

    if (showTimePicker) {
        val now = Calendar.getInstance().apply { timeInMillis = timestamp }
        val state = rememberTimePickerState(
            initialHour = now.get(Calendar.HOUR_OF_DAY),
            initialMinute = now.get(Calendar.MINUTE),
        )
        com.kachat.app.ui.theme.IosAlertDialog(
            onDismissRequest = { showTimePicker = false },
            containerColor = colors.surface,
            title = { Text(stringResource(com.kachat.app.R.string.shell54_time), color = colors.textPrimary) },
            text = { TimePicker(state = state) },
            confirmButton = {
                TextButton(onClick = {
                    timestamp = Calendar.getInstance().apply {
                        timeInMillis = timestamp
                        set(Calendar.HOUR_OF_DAY, state.hour)
                        set(Calendar.MINUTE, state.minute)
                    }.timeInMillis
                    showTimePicker = false
                }) { Text(stringResource(com.kachat.app.R.string.ok), color = KaspaTeal, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showTimePicker = false }) {
                    Text(stringResource(com.kachat.app.R.string.cancel), color = colors.textSecondary)
                }
            },
        )
    }
}

private val Color_Warning = androidx.compose.ui.graphics.Color(0xFFFFA000)

private fun trimmedAmount(value: Double, maxDecimals: Int = 8): String {
    var text = String.format(Locale.US, "%.${maxDecimals}f", value)
    while (text.endsWith("0") && text.substringAfter('.').length > 2) text = text.dropLast(1)
    return text
}

/**
 * Brief confirmation that a transaction landed in a portfolio.
 *
 * The sheet closing is not on its own proof that anything happened - it closes on dismiss too -
 * so this says which portfolio got the row, then takes itself away.
 */
@Composable
fun PortfolioAddedSnackbar(portfolioName: String, onDismiss: () -> Unit) {
    com.kachat.app.util.AppText.init(androidx.compose.ui.platform.LocalContext.current)
    val colors = LocalAppColors.current
    LaunchedEffect(portfolioName) {
        kotlinx.coroutines.delay(2_200)
        onDismiss()
    }
    Box(modifier = Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.BottomCenter) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(24.dp))
                .background(colors.surface)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Default.CheckCircle,
                contentDescription = null,
                tint = LocalAppColors.current.success,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(tr(R.string.kp_added_to_2c931, portfolioName), color = colors.textPrimary, fontSize = 14.sp)
        }
    }
}

/** [timestampMs]'s time of day on the day picked: the picker answers with that day's midnight in UTC, so its year, month and day
 *  are read there, never here. */
internal fun onPickedDay(timestampMs: Long, pickedUtcMidnightMs: Long, zone: java.util.TimeZone): Long {
    val day = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply { timeInMillis = pickedUtcMidnightMs }
    return Calendar.getInstance(zone).apply {
        timeInMillis = timestampMs
        set(day.get(Calendar.YEAR), day.get(Calendar.MONTH), day.get(Calendar.DAY_OF_MONTH))
    }.timeInMillis
}
