package com.kachat.app.ui.screens

import com.kachat.app.services.AddressBookManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.filled.ArrowBackIosNew
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.statusBars

import androidx.compose.foundation.layout.navigationBarsPadding

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.CallMerge
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardDoubleArrowRight
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.drawBehind
import com.kachat.app.ui.components.panelMenuTap
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.collectAsState
import com.kachat.app.viewmodels.WalletViewModel
import com.kachat.app.services.UtxoEntry
import com.kachat.app.ui.theme.IosRoundedFontFamily
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaFiatAmountState
import com.kachat.app.util.KaspaUnit
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue

// The pieces every Send Kaspa screen is built from, so they look and behave the same: the 1:1
// chat's Send KAS sheet, Send Kaspa (Chats > + > Send Kaspa, the Address Book, an address's Send,
// paying a payment request), KaPosts tips, and KasSigner's send. Every send but KasSigner's has a
// From step: Chatting Address or Choose an Address ([OwnAddressList]). Then the
// recipient (paste, scan a QR, names resolve), the big amount (KAS or your currency, Max), the
// fee speed and coin control, and a slide-to-send button. Mirrors iOS's
// Views/Shared/SendKaspaComponents.swift (4d0324f, 6333dd3). Change these pieces rather than one
// screen, so the screens stay matched.

/** The frosted card the Send Kaspa pieces sit on (iOS `sendKaspaGlass`). */
@Composable
fun Modifier.sendKaspaGlass(cornerRadius: Dp): Modifier {
    val shape = RoundedCornerShape(cornerRadius)
    return this
        .clip(shape)
        .background(LocalAppColors.current.surface)
        .border(0.8.dp, Color.White.copy(alpha = 0.18f), shape)
}

// MARK: - Recipient

/**
 * Who the Kaspa goes to: an address or a name, with Paste, Scan QR and Contacts as labelled pills
 * under the field (iOS bc3e1ff3) and a line saying what the input resolved to. The screen keeps
 * its own lookup logic (it watches [input]); this only shows it. With [lockedAddress] (Compound
 * UTXOs) the recipient is fixed.
 */
@Composable
fun SendRecipientCard(
    input: String,
    onInputChange: (String) -> Unit,
    isResolving: Boolean,
    resolvedAddress: String?,
    resolvedName: String?,
    lookupError: String?,
    isValidAddress: Boolean,
    onScan: () -> Unit,
    lockedAddress: String? = null,
    enabled: Boolean = true,
    /** Every service's answer for a typed name (`NameServicesClient.resolveEverywhere`, .kachat
     *  first) and the one in use: the rest are offered under "Other domains" (iOS 6ac48a7). */
    nameResolutions: List<com.kachat.app.services.NameResolution> = emptyList(),
    selectedTld: com.kachat.app.services.NameServiceTLD? = null,
    onSelectResolution: (com.kachat.app.services.NameResolution) -> Unit = {},
    /** Puts the cursor in the field when it appears empty (a send's first step). */
    focusOnAppear: Boolean = false,
    /** Your Other Addresses (iOS 47463893 `ownMenu`, owner 2026-12-17): a dropdown of the account's own addresses. The
     *  screen draws its panel ([com.kachat.app.ui.components.PanelMenuOverlay]); null leaves the pill out. */
    ownMenu: com.kachat.app.ui.components.PanelMenu? = null,
    ownChoices: () -> List<com.kachat.app.ui.components.FloatingActionItem> = { emptyList() },
    /** A fresh one is being worked out. */
    isFindingOwn: Boolean = false,
) {
    val colors = LocalAppColors.current
    val clipboard = LocalClipboardManager.current
    val trimmed = input.trim()
    val addressBook = rememberAddressBookEntries()
    var showAddressBook by remember { mutableStateOf(false) }
    if (showAddressBook) {
        AddressBookPickerSheet(onDismiss = { showAddressBook = false }, onSelect = { onInputChange(it.address) })
    }
    val focus = remember { FocusRequester() }
    if (focusOnAppear && lockedAddress == null) {
        LaunchedEffect(Unit) {
            if (input.isNotBlank()) return@LaunchedEffect
            // The field doesn't exist yet on the tap that presented the screen.
            delay(350)
            runCatching { focus.requestFocus() }
        }
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .sendKaspaGlass(20.dp)
            .padding(14.dp),
    ) {
        Text(stringResource(R.string.to), color = colors.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        if (lockedAddress != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.AutoMirrored.Filled.CallMerge, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(18.dp))
                MiddleEllipsisText(
                    lockedAddress,
                    color = colors.textPrimary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                )
            }
            Text(stringResource(R.string.consolidating_this_address), color = colors.textSecondary, fontSize = 12.sp)
        } else {
            val placeholder = stringResource(R.string.shell54_kaspa_qr_or_username)
            BasicTextField(
                value = input,
                onValueChange = onInputChange,
                singleLine = true,
                enabled = enabled,
                textStyle = TextStyle(color = colors.textPrimary, fontSize = 15.sp, fontFamily = FontFamily.Monospace),
                cursorBrush = SolidColor(KaspaTeal),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrect = false,
                    keyboardType = KeyboardType.Uri,
                ),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                decorationBox = { inner ->
                    Box {
                        if (input.isEmpty()) {
                            Text(placeholder, color = colors.textTertiary, fontSize = 15.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
                        }
                        inner()
                    }
                },
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SendInputPill(stringResource(R.string.paste), Icons.Default.ContentPaste, enabled) {
                    clipboard.getText()?.text?.let { onInputChange(KaspaAddress.fromScanned(it)) }
                }
                SendInputPill(stringResource(R.string.scan_qr), Icons.Default.QrCodeScanner, enabled, onClick = onScan)
                // Always there, empty or not: the picker says how to add some (iOS bc3e1ff3).
                SendInputPill(stringResource(R.string.contacts), ContactsIcon, enabled) { showAddressBook = true }
            }
            if (ownMenu != null) {
                val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
                val ownLabel = stringResource(R.string.w56_your_other_addresses)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(KaspaTeal.copy(alpha = 0.15f))
                        // a tap, not a press: the step scrolls from it
                        .then(
                            if (isFindingOwn || !enabled) Modifier
                            else Modifier.panelMenuTap(ownMenu, com.kachat.app.ui.components.PanelMenu.Placement.BELOW, ownLabel) {
                                focusManager.clearFocus()
                                ownChoices()
                            }
                        )
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Icon(com.kachat.app.ui.theme.IosSymbols.WalletPass, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(16.dp))
                    Text(ownLabel, color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    if (isFindingOwn) {
                        com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(14.dp), color = KaspaTeal, strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(16.dp))
                    }
                }
            }
            // Who the coins are going to - the card Create chat shows (iOS ac0ef19): the domain
            // typed, else the address's own .kachat name (iOS 6ac48a7).
            AddressResolutionCard(address = resolvedAddress ?: trimmed.takeIf { isValidAddress }, domain = resolvedName)
            // The name it has in your Address Book (iOS 00767a4).
            // Only a name you gave it - an entry without one shows nothing here (iOS 2831fab).
            val savedName = remember(addressBook, resolvedAddress, trimmed) {
                AddressBookManager.shared?.entry(resolvedAddress ?: trimmed)?.customName
            }
            if (savedName != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(ContactsFilledIcon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(14.dp))
                    Text(savedName, color = KaspaTeal, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (trimmed.isNotEmpty()) {
                SendRecipientStatusLine(
                    input = trimmed,
                    isResolving = isResolving,
                    resolvedAddress = resolvedAddress,
                    resolvedName = resolvedName,
                    lookupError = lookupError,
                    isValidAddress = isValidAddress,
                )
            }
        }
    }
}

/** Paste, Scan QR, Contacts: a labelled pill under the recipient field (iOS `inputPill`). */
@Composable
private fun SendInputPill(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val haptic = com.kachat.app.util.rememberHaptics()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier
            .alpha(if (enabled) 1f else 0.5f)
            .clip(RoundedCornerShape(50))
            .background(KaspaTeal.copy(alpha = 0.15f))
            .clickable(enabled = enabled, role = Role.Button) {
                haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                onClick()
            }
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(16.dp))
        Text(title, color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun SendRecipientStatusLine(
    input: String,
    isResolving: Boolean,
    resolvedAddress: String?,
    resolvedName: String?,
    lookupError: String?,
    isValidAddress: Boolean,
) {
    val colors = LocalAppColors.current
    when {
        isResolving -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(14.dp), color = colors.textSecondary, strokeWidth = 2.dp)
            Text(stringResource(R.string.shell54_looking_up_username), color = colors.textSecondary, fontSize = 12.sp)
        }
        lookupError != null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Default.Cancel, contentDescription = null, tint = colors.danger, modifier = Modifier.size(14.dp))
            Text(lookupError, color = colors.danger, fontSize = 12.sp)
        }
        // The card above already shows the name and its address: a "Resolved: name" line under
        // it said the name twice (iOS 01f71184, release audit).
        resolvedAddress != null -> Unit
        else -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val tint = if (isValidAddress) colors.success else colors.danger
            Icon(
                if (isValidAddress) Icons.Default.CheckCircle else Icons.Default.Cancel,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(14.dp),
            )
            Text(
                addressValidityText(input, isValidAddress),
                color = tint,
                fontSize = 12.sp,
            )
        }
    }
}

// MARK: - Amount

/**
 * The big centred amount and its unit, with the KAS / your-currency switch (showing the converted
 * value) and Max under it. [fiatAmountState] hands the screen the KAS amount text after every edit
 * (its own `onKasTextChange`). [sanitize] cleans what was typed before it's used: by default
 * digits and one decimal point ("," read as "." for comma-decimal keyboards), at most 8 decimals
 * (iOS 16b64bc); [focusOnAppear] puts the cursor in the amount when the screen appears.
 */
@Composable
fun KaspaAmountEntry(
    fiatAmountState: KaspaFiatAmountState,
    priceInCurrency: Double?,
    currencyCode: String,
    onMax: () -> Unit,
    modifier: Modifier = Modifier,
    sanitize: (String) -> String = KaspaUnit::sanitizeAmountInput,
    isEstimatingMax: Boolean = false,
    maxEnabled: Boolean = true,
    focusOnAppear: Boolean = false,
    /** False leaves Max out (asking for an amount, not sending one: Request Payment, iOS c6851d6). */
    showsMax: Boolean = true,
) {
    val colors = LocalAppColors.current
    val focus = remember { FocusRequester() }
    if (focusOnAppear) {
        LaunchedEffect(Unit) {
            // The field doesn't exist yet on the tap that presented the screen.
            delay(300)
            runCatching { focus.requestFocus() }
        }
    }
    // no amount typed in your currency on an old price (iOS 1c54aa68, audit 2026-12-10-5 M8)
    val priceIsStale = stalePriceFiatGuard(fiatAmountState, priceInCurrency)
    val display = fiatAmountState.displayText
    // Sized by what's shown, thousands commas included (iOS 40c5258).
    val shown = KaspaAmountGrouping.grouped(display)
    val fontSize = when {
        shown.length <= 7 -> 52.sp
        shown.length <= 10 -> 40.sp
        else -> 30.sp
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    runCatching { focus.requestFocus() }
                },
        ) {
            val amountLabel = KaspaUnit.label(stringResource(R.string.amount_kas))
            BasicTextField(
                value = display,
                // Shown with thousands commas ("12,345.5"); what the screen gets stays plain (iOS 40c5258).
                onValueChange = { raw ->
                    fiatAmountState.onDisplayTextChange(sanitize(KaspaAmountGrouping.ungrouped(raw, previous = display)), priceInCurrency)
                },
                visualTransformation = KaspaAmountGrouping.visualTransformation,
                singleLine = true,
                textStyle = TextStyle(
                    color = colors.textPrimary,
                    fontSize = fontSize,
                    fontWeight = FontWeight.Bold,
                    fontFamily = IosRoundedFontFamily,
                    textAlign = TextAlign.Center,
                ),
                cursorBrush = SolidColor(KaspaTeal),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier
                    .widthIn(min = 40.dp, max = 260.dp)
                    .focusRequester(focus)
                    .clearAndSetSemantics { contentDescription = amountLabel },
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.Center) {
                        if (display.isEmpty()) {
                            Text("0", color = colors.textTertiary, fontSize = fontSize, fontWeight = FontWeight.Bold, fontFamily = IosRoundedFontFamily)
                        }
                        inner()
                    }
                },
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (fiatAmountState.isFiatMode) currencyCode.uppercase() else KaspaUnit.symbol,
                color = colors.textSecondary,
                fontSize = fontSize * 0.55f,
                fontWeight = FontWeight.SemiBold,
                fontFamily = IosRoundedFontFamily,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (priceInCurrency != null) {
                val switchLabel = stringResource(R.string.payment_switch_currency)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .alpha(if (priceIsStale) 0.4f else 1f)
                        .sendKaspaGlass(14.dp)
                        .clickable(enabled = !priceIsStale) { fiatAmountState.toggleMode(priceInCurrency) }
                        .clearAndSetSemantics {
                            contentDescription = switchLabel
                            role = Role.Button
                        }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Icon(Icons.Default.SwapVert, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(14.dp))
                    Text(
                        fiatAmountState.conversionLabelText(priceInCurrency, currencyCode)
                            ?: if (fiatAmountState.isFiatMode) KaspaUnit.symbol else currencyCode.uppercase(),
                        color = colors.textPrimary,
                        fontSize = 12.sp,
                    )
                }
            }
            if (showsMax) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .alpha(if (maxEnabled) 1f else 0.5f)
                    .sendKaspaGlass(14.dp)
                    .clickable(enabled = maxEnabled && !isEstimatingMax, role = Role.Button) { onMax() }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            ) {
                if (isEstimatingMax) {
                    com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(14.dp), color = KaspaTeal, strokeWidth = 2.dp)
                } else {
                    Text(stringResource(R.string.max), color = KaspaTeal, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                }
            }
            }
        }
        if (priceIsStale && priceInCurrency != null) StalePriceNote()
    }
}

/**
 * Thousands separators on an amount field while it's shown ("12,345.5", or "12 345,5" where "," is
 * the decimal point), the plain number kept as the field's value (iOS 40c5258 `KaspaAmountEntry.grouped` / `ungrouped`, `Binding.groupedAmount`).
 * Used by [KaspaAmountEntry], the .kachat offer and list price, Add to Portfolio and a portfolio
 * transaction's quantity: put [visualTransformation] on the field and pass what's typed through
 * [ungrouped] before it's stored. The separators are only drawn, so the value never contains them.
 */
object KaspaAmountGrouping {
    /**
     * Where the device writes the decimal point as "," (de, fr, es, it, pt, ru, tr, id, vi...), a
     * comma is ALWAYS the decimal point - "0,001" pasted from a chat is 0.001, never 1 (iOS 73af28a,
     * IOS-078) - and thousands show as a thin space ("2 500"), which no reader takes for a decimal.
     * Elsewhere thousands show as "," ("12,345.5").
     */
    fun usesCommaDecimal(locale: java.util.Locale = java.util.Locale.getDefault()): Boolean =
        java.text.DecimalFormatSymbols.getInstance(locale).decimalSeparator == ','

    fun groupingSeparator(locale: java.util.Locale = java.util.Locale.getDefault()): Char =
        if (usesCommaDecimal(locale)) '\u202F' else ','

    /** The decimal point as the device writes it: "," where [usesCommaDecimal], else ".". */
    fun decimalPoint(locale: java.util.Locale = java.util.Locale.getDefault()): Char =
        if (usesCommaDecimal(locale)) ',' else '.'

    /** "12345.5" -> "12,345.5", or "12 345,5" where "," is the decimal point: a separator every
     *  three digits of the whole part, the decimal point the device's own (so the person sees the
     *  "," they typed and doesn't type it again - iOS b383ff0, IOS-082), the rest as typed. */
    fun grouped(plain: String, locale: java.util.Locale = java.util.Locale.getDefault()): String {
        val dot = plain.indexOf('.')
        val whole = if (dot >= 0) plain.substring(0, dot) else plain
        if (!whole.all { it in '0'..'9' }) return plain
        val out = StringBuilder()
        if (whole.length > 3) {
            val separator = groupingSeparator(locale)
            for ((i, ch) in whole.withIndex()) {
                if (i > 0 && (whole.length - i) % 3 == 0) out.append(separator)
                out.append(ch)
            }
        } else {
            out.append(whole)
        }
        return if (dot >= 0) out.toString() + decimalPoint(locale) + plain.substring(dot + 1) else out.toString()
    }

    /**
     * The edited field back to a plain number ("." the decimal point). [edited] is the field's
     * value after the edit and [previous] its value before (both without the drawn separators),
     * so every comma in [edited] was typed or pasted.
     * - Comma-decimal device: the first "," is the decimal point and any further one is dropped,
     *   the value's own point (drawn as ",") counting as one - so a second tap on the key at the
     *   end never moves the point (iOS b383ff0, IOS-082), and a "," typed before the point becomes
     *   the point, as on iOS, Desktop and the extension (XP-027). A pasted "1.234,5" (dots as
     *   grouping, a comma decimal) is 1234.5. Pasted spaces go.
     * - Otherwise: a comma TYPED as the decimal point stays one: typed at the end, or a single
     *   comma not three digits from the end in a number that showed no grouping ("0,5" is 0.5),
     *   or after a lone leading zero ("0,001" is 0.001, as no grouped number starts "0,"). Any
     *   other comma goes.
     */
    fun ungrouped(edited: String, previous: String, locale: java.util.Locale = java.util.Locale.getDefault()): String {
        if (usesCommaDecimal(locale)) {
            var text = edited.replace("\u202F", "").replace(" ", "").replace("\u00A0", "")
            // The field keeps its point as "." but draws it as ",": that point is the "," the
            // reader sees, so it counts as one here - exactly the text iOS edits (XP-027).
            if (previous.contains('.') && text.count { it == '.' } == 1) text = text.replace('.', ',')
            val first = text.indexOf(',')
            if (first >= 0) {
                // a comma is the decimal point; dots beside it can only be grouping
                val head = text.substring(0, first).replace(".", "")
                val tail = text.substring(first + 1).replace(".", "").replace(",", "")
                text = "$head.$tail"
            }
            return text
        }
        if (edited == "$previous,") {
            return previous.replace(",", "") + "."
        }
        val comma = edited.indexOf(',')
        if (!grouped(previous, locale).contains(',') && !edited.contains('.') &&
            edited.count { it == ',' } == 1 &&
            (edited.substring(0, comma) == "0" || comma == 0 || edited.length - (comma + 1) != 3)
        ) {
            return edited.replace(',', '.')
        }
        return edited.replace(",", "")
    }

    /** Draws [grouped] over the field's plain text, the cursor kept on the same digit. */
    val visualTransformation: VisualTransformation = GroupedAmountTransformation
}

private object GroupedAmountTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val plain = text.text
        val shown = KaspaAmountGrouping.grouped(plain)
        val point = KaspaAmountGrouping.decimalPoint()
        if (shown == plain) return TransformedText(text, OffsetMapping.Identity)
        // Each plain character's position in the shown text; a cursor just before a digit that
        // has a comma in front of it sits after that comma.
        val toShown = IntArray(plain.length + 1)
        val toPlain = IntArray(shown.length + 1)
        var o = 0
        for (t in shown.indices) {
            toPlain[t] = o
            // Only the drawn commas are extra: grouped() inserts them, and a groupable whole part
            // has none of its own (the fraction is copied as is, so it lines up 1:1 again). The
            // plain "." is drawn as the device's own decimal point.
            if (o < plain.length && (shown[t] == plain[o] || (plain[o] == '.' && shown[t] == point))) {
                toShown[o] = t
                o++
            }
        }
        toPlain[shown.length] = plain.length
        toShown[plain.length] = shown.length
        val mapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int = toShown[offset.coerceIn(0, plain.length)]
            override fun transformedToOriginal(offset: Int): Int = toPlain[offset.coerceIn(0, shown.length)]
        }
        return TransformedText(AnnotatedString(shown), mapping)
    }
}

// MARK: - Fee and coin control

/** The localized label for a fee speed (iOS shows `WithdrawFeeTier.rawValue` localized). */
@Composable
fun feeTierLabel(tier: FeeTier): String = stringResource(
    when (tier) {
        FeeTier.NORMAL -> R.string.fee_tier_normal
        FeeTier.FAST -> R.string.fee_tier_fast
        FeeTier.PRIORITY -> R.string.fee_tier_priority
    }
)

/**
 * UTXO Selection (coin control) in its own card above, so people notice they can pick the coins
 * a send spends (iOS, 2026-11-22), then the network fee (tap the amount to set a custom one,
 * edited in place) and the fee speed in the fee card. [feeText] is the fee as shown ("0.0001 KAS"), null while unknown. With
 * [onEditFee] (a send's review) the fee shows with an Edit pill that opens the screen's own fee
 * editor ([SendFeeEditorScreen], iOS bc3e1ff3) instead of being typed here.
 *
 * On a quiet network that's one line, the fee and Advanced, which opens the rest; busy, it's all there from the start.
 * Once open it stays open, so nothing moves under a finger (iOS f4e704f4, [sendFeeShowsAll]).
 */
@Composable
fun SendFeeControls(
    feeTier: FeeTier,
    onFeeTierChange: (FeeTier) -> Unit,
    isEditingFee: Boolean,
    customFeeText: String,
    onCustomFeeTextChange: (String) -> Unit,
    isEstimatingFee: Boolean,
    feeText: String?,
    onStartEditing: () -> Unit,
    onCommit: () -> Unit,
    showsCoinControl: Boolean = true,
    coinControlSummary: String = "",
    onCoinControl: () -> Unit = {},
    onEditFee: (() -> Unit)? = null,
    /** A fee of one's own is set: no speed is lit (iOS 7d3fc478 `isCustomFee`, audit 2026-12-08-3 L6). */
    isCustomFee: Boolean = false,
    /** The Network Fee panels, opened to pick one, and Raise the Fee: always all of it (iOS f4e704f4). */
    alwaysFull: Boolean = false,
) {
    val colors = LocalAppColors.current
    val haptic = com.kachat.app.util.rememberHaptics()
    val congestion = com.kachat.app.services.NetworkCongestion.shared
    val networkIsBusy by congestion.isBusy.collectAsState()
    var isOpen by remember { mutableStateOf(false) }
    val showsAll = sendFeeShowsAll(alwaysFull, isOpen, networkIsBusy, isCustomFee, isEditingFee, feeTier, canEditFee = onEditFee != null)
    val showsAllNow by rememberUpdatedState(showsAll)
    LaunchedEffect(alwaysFull) {
        if (alwaysFull) return@LaunchedEffect
        // looked at again on the shared beat, resting in the background (iOS 03fbc59c)
        while (true) {
            congestion.refresh()
            if (showsAllNow || congestion.isBusy.value) {
                isOpen = true
                return@LaunchedEffect
            }
            com.kachat.app.services.ForegroundBeat.sleepUntilNextBeat()
            com.kachat.app.util.AppActiveGate.awaitActive()
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
    if (showsCoinControl) UtxoSelectionCard(coinControlSummary, onCoinControl)
    Box(Modifier.fillMaxWidth().animateContentSize(tween(200))) {
    if (!showsAll) ShortFeeCard(isEstimatingFee, feeText, onAdvanced = { isOpen = true }) else Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .sendKaspaGlass(20.dp)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.network_fee), color = colors.textPrimary, fontSize = 15.sp)
            Spacer(Modifier.weight(1f))
            when {
                onEditFee != null -> {
                    if (isEstimatingFee) {
                        com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(16.dp), color = colors.textSecondary, strokeWidth = 2.dp)
                    } else {
                        Text(
                            feeText ?: "—",
                            color = if (feeText == null) colors.textSecondary else colors.textPrimary,
                            fontSize = 15.sp,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .alpha(if (feeText == null) 0.5f else 1f)
                            .clip(RoundedCornerShape(50))
                            .background(KaspaTeal.copy(alpha = 0.15f))
                            .clickable(enabled = feeText != null, role = Role.Button) {
                                haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                                onEditFee()
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(14.dp))
                        Text(stringResource(R.string.ab_edit), color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                isEditingFee -> {
                    // Not focused on its own: as on iOS, the keyboard comes up when the field is
                    // tapped, not the moment it appears.
                    BasicTextField(
                        value = customFeeText,
                        onValueChange = onCustomFeeTextChange,
                        singleLine = true,
                        textStyle = TextStyle(color = colors.textPrimary, fontSize = 15.sp, textAlign = TextAlign.End),
                        cursorBrush = SolidColor(KaspaTeal),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { onCommit() }),
                        modifier = Modifier.widthIn(max = 110.dp),
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.CenterEnd) {
                                if (customFeeText.isEmpty()) {
                                    Text("0.00", color = colors.textTertiary, fontSize = 15.sp)
                                }
                                inner()
                            }
                        },
                    )
                    // The checkmark draws at 22 but takes taps over 44 (iOS audit 2026-11-24 #39:
                    // the fee's checkmark was too small a target); the 11 around it stands in for
                    // the gap that sat before it.
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.done)) { onCommit() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Default.CheckCircle,
                            contentDescription = stringResource(R.string.done),
                            tint = KaspaTeal,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                isEstimatingFee -> com.kachat.app.ui.theme.IosActivityIndicator(
                    modifier = Modifier.size(16.dp),
                    color = colors.textSecondary,
                    strokeWidth = 2.dp,
                )
                feeText != null -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.clickable(role = Role.Button) { onStartEditing() },
                ) {
                    Text(feeText, color = KaspaTeal, fontSize = 15.sp, textDecoration = TextDecoration.Underline)
                    Icon(Icons.Default.Edit, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(11.dp))
                }
                else -> Text("—", color = colors.textSecondary, fontSize = 15.sp)
            }
        }
        // a fee of one's own: no speed lit, so any one can be tapped to go back to it (iOS 7d3fc478, audit 2026-12-08-3 L6)
        SendFeeTierPicker(feeTier.takeUnless { isCustomFee }, onFeeTierChange)
        Text(
            stringResource(if (onEditFee == null) R.string.send_fee_tier_footer else R.string.send_fee_tier_footer_edit),
            color = colors.textSecondary,
            fontSize = 12.sp,
        )
    }
    }
    }
}

/** Whether [SendFeeControls] shows all of it rather than the one line (iOS f4e704f4 `showsAll`): a fee that isn't the
 *  normal one is never tucked away, and neither is one there's no editor for. */
internal fun sendFeeShowsAll(
    alwaysFull: Boolean,
    isOpen: Boolean,
    networkIsBusy: Boolean,
    isCustomFee: Boolean,
    isEditingFee: Boolean,
    feeTier: FeeTier,
    canEditFee: Boolean,
): Boolean = alwaysFull || isOpen || networkIsBusy || isCustomFee || isEditingFee || feeTier != FeeTier.NORMAL || !canEditFee

/** The fee on a quiet network: one line, and Advanced for the speeds and Edit (iOS f4e704f4 `shortFeeCard`). */
@Composable
private fun ShortFeeCard(isEstimatingFee: Boolean, feeText: String?, onAdvanced: () -> Unit) {
    val colors = LocalAppColors.current
    val haptic = com.kachat.app.util.rememberHaptics()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .sendKaspaGlass(20.dp)
            .padding(14.dp),
    ) {
        Text(stringResource(R.string.network_fee), color = colors.textPrimary, fontSize = 15.sp, maxLines = 1)
        Box(contentAlignment = Alignment.CenterEnd, modifier = Modifier.weight(1f)) {
            if (isEstimatingFee) {
                com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(16.dp), color = colors.textSecondary, strokeWidth = 2.dp)
            } else {
                // smaller when the line is tight
                CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(fontFeatureSettings = "tnum")) {
                    KachatFitText(
                        feeText ?: "—",
                        color = if (feeText == null) colors.textSecondary else colors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Normal,
                    )
                }
            }
        }
        Text(
            stringResource(R.string.s561_advanced),
            color = KaspaTeal,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(KaspaTeal.copy(alpha = 0.15f))
                .clickable(role = Role.Button) {
                    haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                    onAdvanced()
                }
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/** iOS SendFeeControls.utxoSelectionCard: one tappable glass card - an accent circle with the
 *  stacked-layers icon ("square.stack.3d.up.fill"), "UTXO Selection" over its caption, then the
 *  summary ("Automatic" / "3 UTXOs selected") and a chevron. Opens coin control. */
@Composable
private fun UtxoSelectionCard(summary: String, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    val haptic = com.kachat.app.util.rememberHaptics()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .sendKaspaGlass(20.dp)
            .clickable(role = Role.Button) {
                haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                onClick()
            }
            .padding(14.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(KaspaTeal.copy(alpha = 0.15f)),
        ) {
            Icon(Icons.Filled.Layers, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.utxo_selection), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.utxo_selection_caption), color = colors.textSecondary, fontSize = 12.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(summary, color = colors.textSecondary, fontSize = 15.sp, maxLines = 1)
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** Normal / Fast / Priority as iOS's segmented Picker draws it: a tinted track with the chosen
 *  segment on a raised thumb. */
@Composable
private fun SendFeeTierPicker(selected: FeeTier?, onSelect: (FeeTier) -> Unit) {
    val colors = LocalAppColors.current
    val thumb = if (colors.isDark) Color(0xFF636366) else Color.White
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.textPrimary.copy(alpha = 0.08f))
            .padding(2.dp)
    ) {
        FeeTier.entries.forEach { tier ->
            val isSelected = tier == selected
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (isSelected) thumb else Color.Transparent)
                    .clickable(role = Role.Tab) { onSelect(tier) }
                    .padding(vertical = 6.dp),
            ) {
                Text(
                    feeTierLabel(tier),
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * The fee speeds alone, for a Review that already shows its fee (multisig): there from the start on a busy network, behind
 * Advanced on a quiet one, as [SendFeeControls] (iOS f4e704f4 `SendFeeSpeeds`).
 */
@Composable
fun SendFeeSpeeds(tier: FeeTier, onTierChange: (FeeTier) -> Unit, modifier: Modifier = Modifier) {
    val haptic = com.kachat.app.util.rememberHaptics()
    val congestion = com.kachat.app.services.NetworkCongestion.shared
    val networkIsBusy by congestion.isBusy.collectAsState()
    var isOpen by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { congestion.refresh() }
    if (isOpen || networkIsBusy || tier != FeeTier.NORMAL) {
        // once shown it stays, so nothing moves under a finger
        LaunchedEffect(Unit) { isOpen = true }
        com.kachat.app.ui.screens.coldstorage.ColdSegmentedPicker(
            titles = FeeTier.entries.map { feeTierLabel(it) },
            selected = tier.ordinal,
            onSelect = { index -> onTierChange(FeeTier.entries[index]) },
            modifier = modifier.fillMaxWidth(),
        )
    } else {
        Text(
            stringResource(R.string.s561_advanced),
            color = KaspaTeal,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(role = Role.Button) {
                    haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                    isOpen = true
                }
                .padding(horizontal = 8.dp, vertical = 6.dp),
        )
    }
}

/** "Automatic" or "3 UTXOs selected", for the UTXO Selection card. The count stays English, as on
 *  iOS (`coinControlSummary`). */
@Composable
fun coinControlSummary(manualUtxos: List<UtxoEntry>?): String {
    val automatic = stringResource(R.string.automatic)
    return manualUtxos?.let { "${it.size} UTXO${if (it.size == 1) "" else "s"} selected" } ?: automatic
}

/** A small glass capsule for one line of context (available balance, fee). Text inside takes the
 *  pill's caption style and secondary colour unless it sets its own. */
@Composable
fun SendInfoPill(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = LocalAppColors.current
    CompositionLocalProvider(
        LocalContentColor provides colors.textSecondary,
        LocalTextStyle provides TextStyle(fontSize = 12.sp, color = colors.textSecondary),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = modifier
                .sendKaspaGlass(14.dp)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            content = content,
        )
    }
}

// MARK: - From (which of your addresses a send comes out of)

/** A spending address as the Send screens name it: its nickname, else "Address #N", numbered on
 *  its own chain (iOS `SpendingAddressEntry.displayLabel`), in the app's language (iOS 5d9bb760,
 *  audit 2026-12-01 M11). */
fun spendingAddressDisplayLabel(index: Int, label: String?): String =
    label?.trim()?.takeIf { it.isNotEmpty() } ?: com.kachat.app.services.WalletManager.spendingAddressTitle(index)

/**
 * Where a send comes from (iOS 6333dd3 `SendSource`): the chatting address (every send screen's
 * default), or one of the spending addresses picked under Choose an Address.
 */
sealed class SendSource {
    object Chatting : SendSource()
    data class Spending(val index: Int, val address: String, val label: String) : SendSource()

    /** The spending index the send signs with, or null for the chatting address. */
    val spendingIndex: Int? get() = (this as? Spending)?.index

    /** The address the Kaspa leaves from - [chattingAddress] for the chatting address. */
    fun address(chattingAddress: String?): String? = when (this) {
        Chatting -> chattingAddress
        is Spending -> address
    }
}

/**
 * A pill to pick one of a few choices, like the amount's currency switch: the chosen one filled
 * in teal (iOS 6333dd3 `SelectablePill`). Send screens' From, Request Payment's address.
 */
@Composable
fun SelectablePill(
    title: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = LocalAppColors.current
    val haptic = com.kachat.app.util.rememberHaptics()
    val shape = RoundedCornerShape(50)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(shape)
            .then(
                if (selected) Modifier.background(KaspaTeal)
                else Modifier.background(colors.surface).border(1.dp, KaspaTeal.copy(alpha = 0.35f), shape)
            )
            .clickable(role = Role.Tab) {
                haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                onClick()
            }
            .padding(vertical = 10.dp, horizontal = 6.dp),
    ) {
        Text(
            title,
            color = if (selected) Color.Black else colors.textPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The address list itself, to sit on a screen (a send's From step, Request Payment's "Where do you
 * want to be paid?", iOS bc3e1ff3 `OwnAddressList`): the
 * chatting address, then the spending addresses (the ones Manage Addresses shows, plus hidden ones
 * holding Kaspa), as tappable cards with Used / Unused and the balance; the picked one has a check
 * and a teal outline. Used is a balance, else the cached answer, else a history lookup, eight at a
 * time; "Checking" until answered, never a possibly-wrong "Unused".
 *
 * Every address with a balance shows from the moment it opens (iOS 09c9e601): the saved list
 * first, the live one a moment later (reused for 20 s, [RecentAddressListLoad], audit 2026-11-28
 * L12). Where quantum ones can't be used ([excludeQuantum]), one holding Kaspa still shows, dimmed,
 * locked and with the reason under it ([BlockedAddressNote]), not pickable.
 */
@Composable
fun OwnAddressList(
    selected: String?,
    walletViewModel: WalletViewModel,
    onPick: (SendSource) -> Unit,
    excludeQuantum: Boolean = false,
    /** Only the ones holding Kaspa (and the chatting address): where it's being spent whole (iOS
     *  bbb15042 `onlyFunded`). */
    onlyFunded: Boolean = false,
    /** Every address but the Chatting Address (iOS 01fb2214 `excludeChatting`: Kaspa for a Timed Vault). */
    excludeChatting: Boolean = false,
    /** No headings: the Chatting Address is one of the list (Send Kaspa's From, iOS 47463893 `isOneList`, owner
     *  2026-12-17). */
    isOneList: Boolean = false,
    /** Where the Kaspa is going: a quantum-protected address can't pay itself (the send puts its key on chain), so it isn't
     *  in the list at all (iOS 47463893, owner 2026-12-17: picked and then refused, it only confused). */
    recipient: String? = null,
    /** Multi Send (iOS 01fb2214 `picks`): several can be picked, each with Kaspa on it, with what they hold together and
     *  Select All on top; [onPick] isn't called, [onPicksChange] is. Null: one pick. */
    picks: List<SendSource>? = null,
    onPicksChange: (List<SendSource>) -> Unit = {},
    /** Once a node has said what each holds: what can be picked, and whether every balance is known (iOS 47463893
     *  `onLoaded`). */
    onLoaded: (pickable: List<SendSource>, isSure: Boolean) -> Unit = { _, _ -> },
) {
    val colors = LocalAppColors.current
    val chattingAddress by walletViewModel.address.collectAsState()
    val chattingBalance by walletViewModel.balanceSompi.collectAsState()
    // null until a fetch has answered: "--", never 0 (iOS 1e8a5e22, audit 2026-12-06 L2)
    val knownChattingBalance by walletViewModel.knownChattingSompi.collectAsState()
    val allEntries by walletViewModel.manageAddresses.collectAsState()
    var loaded by remember { mutableStateOf(false) }
    /** Retry under "Some addresses couldn't be checked" (iOS 47463893, audit 2026-12-17 M2): the nodes asked again. */
    var retry by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(retry) {
        if (retry == 0 && RecentAddressListLoad.isFresh(chattingAddress) && allEntries.isNotEmpty()) {
            loaded = true
            return@LaunchedEffect
        }
        walletViewModel.loadManageAddressesAndAwait()
        RecentAddressListLoad.loaded(chattingAddress)
        loaded = true
    }
    val entries = remember(allEntries, excludeQuantum, onlyFunded, recipient) {
        ownAddressListOrder(
            ownAddressListShown(allEntries, excludeQuantum, { it.hidden }, { it.isQuantum }, { it.balanceSompi }, onlyFunded)
                .filter { !it.isQuantum || recipient == null || !it.address.equals(recipient.trim(), ignoreCase = true) }
        ) {
            it.isQuantum to it.index
        }
    }
    /** A balance couldn't be read: one holding Kaspa may be missing (only where the list is the funded ones). */
    val unknownBalances = remember(allEntries, onlyFunded, entries) {
        (if (onlyFunded) allEntries else entries).filter { it.balanceUnknown }.map { it.address }.toSet()
    }
    /** Every address that can be picked for a Multi Send, with what it holds (iOS `pickable`). */
    val pickable: List<Pair<SendSource, Long>> = buildList {
        val chattingHeld = knownChattingBalance
        if (!excludeChatting && chattingAddress != null && chattingHeld != null && chattingHeld > 0L) add(SendSource.Chatting to chattingHeld)
        entries.filter { it.balanceSompi > 0L }.forEach {
            add(SendSource.Spending(it.index, it.address, spendingAddressDisplayLabel(it.index, it.label)) to it.balanceSompi)
        }
    }
    val latestOnLoaded by androidx.compose.runtime.rememberUpdatedState(onLoaded)
    LaunchedEffect(loaded, allEntries, knownChattingBalance) {
        if (loaded) latestOnLoaded(pickable.map { it.first }, unknownBalances.isEmpty())
    }
    val blockedNote = stringResource(R.string.swap09c_quantum_cant_use)
    // Each quantum address's tag, worked out once when the list loads, from this phone's spend
    // marks as Manage Addresses first shows them (iOS 01f71184, release audit: the quantum #0
    // showed beside the regular #0 with nothing to tell them apart).
    // Then the chain's word, as Manage Addresses asks it (iOS 5cea3c5d, owner 2026-12-06): a spend made
    // on another device or before a restore put the key on chain too, and this list read Quantum
    // Protected for it. The list's load runs that check ([WalletViewModel.quantumSpentAddresses]).
    val chainSpent by walletViewModel.quantumSpentAddresses.collectAsState()
    val quantumTags = remember(entries, chainSpent) {
        entries.filter { it.isQuantum }.associate {
            it.address to QuantumProtection.of(
                isQuantum = true,
                spent = walletViewModel.isQuantumAddressSpentLocally(it.address) || it.address.lowercase() in chainSpent,
                balanceSompi = it.balanceSompi,
            )
        }
    }
    /** Used / unused per address; missing while its lookup is out (or failed). */
    val used = remember { androidx.compose.runtime.mutableStateMapOf<String, Boolean>() }
    val items = buildList {
        chattingAddress?.let { add(it to chattingBalance) }
        entries.forEach { add(it.address to it.balanceSompi) }
    }
    LaunchedEffect(items) {
        val toProbe = mutableListOf<String>()
        val known = HashMap<String, Boolean>()
        for ((address, balance) in items) {
            if (used[address] == true) continue
            if (balance > 0L) {
                known[address] = true
                continue
            }
            val cached = walletViewModel.cachedSpendingAddressUsedState(address)
            if (cached != null) known[address] = cached else toProbe.add(address)
        }
        known.forEach { (address, value) -> if (used[address] != value) used[address] = value }
        if (toProbe.isEmpty()) return@LaunchedEffect
        // Let the step's slide finish before the answers start redrawing the list (iOS 01f71184).
        delay(350)
        // Answers are written in batches, at most every 0.3 s, so the list redraws a few times
        // rather than once per answer (iOS 01f71184, smoothness audit L2).
        val batch = HashMap<String, Boolean>()
        var lastFlush = System.currentTimeMillis()
        fun flush() {
            synchronized(batch) {
                batch.forEach { (address, value) -> used[address] = value }
                batch.clear()
            }
            lastFlush = System.currentTimeMillis()
        }
        // a few at a time, like Manage Addresses (a burst gets rate-limited)
        val gate = kotlinx.coroutines.sync.Semaphore(8)
        kotlinx.coroutines.coroutineScope {
            toProbe.forEach { address ->
                launch {
                    gate.acquire()
                    try {
                        // a failed lookup leaves it Checking, never a guessed Unused
                        walletViewModel.spendingAddressUsedState(address)?.let { answer ->
                            synchronized(batch) { batch[address] = answer }
                        }
                        if (System.currentTimeMillis() - lastFlush >= 300L) flush()
                    } finally {
                        gate.release()
                    }
                }
            }
        }
        flush()
    }

    /** Whether [address] is ticked in a Multi Send's list. */
    fun isPicked(address: String?): Boolean =
        picks?.any { it.address(chattingAddress).equals(address, ignoreCase = true) } == true
    /** A tap: one pick, or a tick added or taken off. */
    fun tap(source: SendSource) {
        val current = picks ?: return onPick(source)
        val address = source.address(chattingAddress)
        onPicksChange(if (isPicked(address)) current.filterNot { it.address(chattingAddress).equals(address, ignoreCase = true) } else current + source)
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (picks != null) OwnAddressPicksBar(pickable, picks, chattingAddress, onPicksChange)
        val chatting = chattingAddress
        val chattingTitle = stringResource(com.kachat.app.services.WalletOnly.word(R.string.chatting_address))
        val walletOnly by com.kachat.app.services.WalletOnly.on.collectAsState()
        if (chatting != null && !excludeChatting && (picks == null || (knownChattingBalance ?: 0L) > 0L)) {
            // one list on a wallet-only account: "Addresses" over them all, no Spending heading (iOS 5.6)
            if (!isOneList) OwnAddressListSectionTitle(if (walletOnly) stringResource(R.string.addresses) else chattingTitle)
            OwnAddressCard(
                title = chattingTitle,
                address = chatting,
                balance = knownChattingBalance,
                used = used[chatting],
                isSelected = chatting == selected || isPicked(chatting),
                onClick = { tap(SendSource.Chatting) },
            )
        }
        // no heading over nothing, when none of them holds Kaspa (iOS bbb15042)
        if (!isOneList && !walletOnly && (!onlyFunded || entries.isNotEmpty() || !loaded)) {
            OwnAddressListSectionTitle(stringResource(R.string.pr_spending_addresses), Modifier.padding(top = 8.dp))
        }
        if (entries.isEmpty() && !loaded) {
            Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                com.kachat.app.ui.theme.IosActivityIndicator(color = colors.textSecondary)
            }
        } else {
            entries.forEach { entry ->
                val label = spendingAddressDisplayLabel(entry.index, entry.label)
                // where quantum ones can't be used, one holding Kaspa still shows, just not pickable
                val blocked = excludeQuantum && entry.isQuantum
                OwnAddressCard(
                    title = label,
                    address = entry.address,
                    // the last read couldn't learn it: "--", never 0 (iOS 1e8a5e22, audit 2026-12-06 L2)
                    balance = entry.balanceSompi.takeUnless { entry.balanceUnknown },
                    used = used[entry.address],
                    quantum = quantumTags[entry.address],
                    isSelected = (entry.address == selected || isPicked(entry.address)) && !blocked,
                    onClick = { tap(SendSource.Spending(entry.index, entry.address, label)) },
                    blockedNote = if (blocked) blockedNote else null,
                )
            }
        }
        // one whose balance couldn't be read isn't listed as holding any: said, never left out in silence (iOS 47463893,
        // audit 2026-12-17 M2)
        if (onlyFunded && loaded && unknownBalances.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.w56_some_unchecked), color = colors.warning, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text(
                    stringResource(R.string.retry),
                    color = colors.accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable { retry += 1 },
                )
            }
        } else if (onlyFunded && loaded && pickable.isEmpty()) {
            Text(stringResource(R.string.w56_none_hold_kaspa), color = colors.textSecondary, fontSize = 13.sp)
        }
    }
}

/** A Multi Send's list's top (iOS 01fb2214 `picksBar`): how many are ticked and what they hold together, and Select All
 *  (or Deselect All once every one is). */
@Composable
private fun OwnAddressPicksBar(
    pickable: List<Pair<SendSource, Long>>,
    picks: List<SendSource>,
    chattingAddress: String?,
    onPicksChange: (List<SendSource>) -> Unit,
) {
    val colors = LocalAppColors.current
    val haptic = com.kachat.app.util.rememberHaptics()
    val picked = picks.mapNotNull { it.address(chattingAddress)?.lowercase() }.toSet()
    val total = pickable.filter { it.first.address(chattingAddress)?.lowercase() in picked }
        .fold(0L) { acc, it -> com.kachat.app.util.UtxoMath.addingSaturated(acc, it.second) }
    val everyOne = pickable.isNotEmpty() && pickable.all { it.first.address(chattingAddress)?.lowercase() in picked }
    Row(
        Modifier.fillMaxWidth().padding(bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.w56_picked_count, picked.size), color = colors.textSecondary, fontSize = 12.sp)
            KachatFitText(
                "${KaspaUnit.plain(total)} ${KaspaUnit.symbol}",
                color = colors.textPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                minScale = 0.7f,
            )
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .alpha(if (pickable.isEmpty()) 0.4f else 1f)
                .clip(RoundedCornerShape(50))
                .background(KaspaTeal.copy(alpha = 0.15f))
                .clickable(enabled = pickable.isNotEmpty(), role = Role.Button) {
                    haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                    onPicksChange(if (everyOne) emptyList() else pickable.map { it.first })
                }
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(
                stringResource(if (everyOne) R.string.deselect_all else R.string.select_all),
                color = KaspaTeal,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun OwnAddressListSectionTitle(title: String, modifier: Modifier = Modifier) {
    Text(
        title.uppercase(),
        color = LocalAppColors.current.textSecondary,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier,
    )
}

@Composable
private fun OwnAddressCard(
    title: String,
    address: String,
    balance: Long?,
    used: Boolean?,
    isSelected: Boolean,
    onClick: () -> Unit,
    quantum: QuantumProtection? = null,
    /** Why it can't be picked (a funded quantum address where kUSDT goes): dimmed, locked, the
     *  reason under it at full strength (iOS 09c9e601). */
    blockedNote: String? = null,
) {
    val colors = LocalAppColors.current
    val haptic = com.kachat.app.util.rememberHaptics()
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .sendKaspaGlass(16.dp)
            .border(1.5.dp, if (isSelected) KaspaTeal.copy(alpha = 0.9f) else Color.Transparent, shape)
            .clickable(role = Role.Button, enabled = blockedNote == null) {
                haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                onClick()
            }
            .semantics { selected = isSelected }
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
    Row(
        Modifier.fillMaxWidth().alpha(if (blockedNote == null) 1f else 0.55f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // the name has all the room the balance leaves (SwiftUI's name, Spacer, balance): a weighted Spacer
                // beside it split that room in half, and "Address #37" read "Address ..." beside a 4-figure balance
                Row(
                    Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        title,
                        color = colors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    // only an empty address says Used / Unused (iOS 3ec67648, owner 2026-12-06); an unknown
                    // balance says neither (iOS 1e8a5e22, audit 2026-12-06 L2)
                    if (balance == 0L) OwnAddressUsedTag(used)
                }
                Spacer(Modifier.width(8.dp))
                // whole, on one line beside the name: the tag and the address have theirs to themselves (iOS 47463893);
                // unknown is "--", never 0 (iOS 1e8a5e22, audit 2026-12-06 L2)
                Text(
                    "${balance?.let { KaspaUnit.plain(it) } ?: "--"} ${KaspaUnit.symbol}",
                    color = if ((balance ?: 0L) > 0L) colors.textPrimary else colors.textSecondary,
                    fontSize = 15.sp,
                    maxLines = 1,
                    softWrap = false,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
            if (quantum != null) QuantumProtectionTag(quantum)
            // the whole address, cut in the middle where it doesn't fit (iOS 47463893)
            MiddleEllipsisText(
                address,
                color = colors.textSecondary,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
        Icon(
            when {
                blockedNote != null -> Icons.Default.Lock
                isSelected -> Icons.Default.CheckCircle
                else -> Icons.Outlined.Circle
            },
            contentDescription = null,
            tint = if (isSelected) KaspaTeal else colors.textSecondary,
            modifier = Modifier.size(22.dp),
        )
    }
    if (blockedNote != null) BlockedAddressNote(blockedNote)
    }
}

/** iOS's orange. */
private val BlockedNoteOrange = Color(0xFFFF9500)

/**
 * Why an address in a chooser can't be picked (iOS 09c9e601 `BlockedAddressNote`): full strength,
 * with a warning sign, under the dimmed address (owner, 2026-11-28: the reason has to be easy to
 * read).
 */
@Composable
fun BlockedAddressNote(text: String, modifier: Modifier = Modifier) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(BlockedNoteOrange.copy(alpha = 0.14f))
            .padding(10.dp),
    ) {
        Icon(Icons.Default.Warning, contentDescription = null, tint = BlockedNoteOrange, modifier = Modifier.size(16.dp))
        Text(text, color = BlockedNoteOrange, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
    }
}

/**
 * The addresses a chooser lists (iOS 09c9e601 `OwnAddressList.shownEntries`): every address not
 * hidden, and every hidden one holding Kaspa. Where quantum ones can't be used ([excludeQuantum]),
 * only those holding Kaspa (shown, not pickable). [onlyFunded]: only those holding Kaspa (iOS
 * bbb15042). Pure, for tests.
 */
internal fun <T> ownAddressListShown(
    entries: List<T>,
    excludeQuantum: Boolean,
    hidden: (T) -> Boolean,
    isQuantum: (T) -> Boolean,
    balance: (T) -> Long,
    onlyFunded: Boolean = false,
): List<T> = entries
    .filter { (!hidden(it) && !onlyFunded) || balance(it) > 0 }
    .filter { !excludeQuantum || !isQuantum(it) || balance(it) > 0 }

/**
 * When an address chooser last loaded the live list, per account (iOS 09c9e601
 * `recentSpendingAddressList`, audit 2026-11-28 L12): choosers (Buy's Choose an Address toggled,
 * the swap steps) asked the node again on every appear; the list is reused for 20 s. The shared
 * list itself follows every hide, label and reveal as they happen. Screens that must be current
 * (Manage Addresses, pull to refresh) load it themselves.
 */
internal object RecentAddressListLoad {
    const val MAX_AGE_MS = 20_000L
    private data class Load(val owner: String?, val at: Long, val changes: Long)
    private var last: Load? = null

    /** Fresh for the same account within [MAX_AGE_MS], and only while no address was hidden,
     *  shown, renamed or handed out since ([changes], iOS clears `RecentSpendingList` then). */
    fun isFresh(
        owner: String?,
        now: Long = System.currentTimeMillis(),
        changes: Long = com.kachat.app.services.WalletManager.spendingListChanges,
    ): Boolean {
        val load = last ?: return false
        return load.owner != null && load.owner.equals(owner, ignoreCase = true) &&
            load.changes == changes && now - load.at in 0 until MAX_AGE_MS
    }

    fun loaded(
        owner: String?,
        now: Long = System.currentTimeMillis(),
        changes: Long = com.kachat.app.services.WalletManager.spendingListChanges,
    ) {
        last = Load(owner, now, changes)
    }

    @androidx.annotation.VisibleForTesting
    fun clear() { last = null }
}

/** A send acted on by index (iOS 09c9e601 `WithdrawKaspaView.send`, audit 2026-11-28 L7): refused
 *  when the index's address isn't the source's (an account switched under a locked source).
 *  [derived] is the index's address on the account signed in, null when it can't be worked out. */
internal fun sendSourceMatchesAccount(source: SendSource, derived: String?): Boolean = when (source) {
    SendSource.Chatting -> true
    is SendSource.Spending -> derived != null && derived.equals(source.address, ignoreCase = true)
}

/** Choose an Address's order (iOS 01f71184): the regular addresses by number, then the quantum
 *  ones by number - not #2, #8, #0. [key] gives each entry's (is quantum, index). */
internal fun <T> ownAddressListOrder(entries: List<T>, key: (T) -> Pair<Boolean, Int>): List<T> =
    entries.sortedWith(compareBy<T>({ if (key(it).first) 1 else 0 }, { key(it).second }))

/** Used / Unused, or Checking while the lookup is out (iOS `usedTag`, 338d9f5). */
@Composable
private fun OwnAddressUsedTag(used: Boolean?) {
    val colors = LocalAppColors.current
    when (used) {
        true -> Text(
            stringResource(R.string.pr_used),
            color = colors.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(colors.textSecondary.copy(alpha = 0.15f))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
        false -> Text(
            stringResource(R.string.pr_unused),
            color = colors.success,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(colors.success.copy(alpha = 0.15f))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
        null -> Text(
            stringResource(R.string.pr_checking),
            color = colors.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

// MARK: - Send steps

// A send is steps (iOS bc3e1ff3, from KaPay's shared send pieces): To, From, Amount on the app's
// own keypad, a swipe-up Review, and the fee editor behind the Review's Edit. Each step slides in
// (forward from the right, back from the left: [SendStepTransition]) and draws its own header
// ([SendStepHeader]); keep these matched with KaPay's copy.

/** Puts the system keyboard away, wherever it is (iOS `dismissSystemKeyboard()`). */
@Composable
fun rememberDismissSystemKeyboard(): () -> Unit {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    return remember(focusManager, keyboard) {
        {
            keyboard?.hide()
            focusManager.clearFocus(force = true)
        }
    }
}

/**
 * The steps of a send, one at a time: [step] slides in from the right when [order] puts it after
 * the one leaving, from the left when before (iOS `go(to:)` with its asymmetric move transition).
 */
@Composable
fun <T> SendStepTransition(
    step: T,
    order: (T) -> Int,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,
) {
    androidx.compose.animation.AnimatedContent(
        targetState = step,
        modifier = modifier,
        transitionSpec = {
            // iOS .spring(response: 0.4, dampingFraction: 0.9)
            val spec = spring<IntOffset>(dampingRatio = 0.9f, stiffness = 250f)
            val forward = order(targetState) >= order(initialState)
            (androidx.compose.animation.slideInHorizontally(spec) { width -> if (forward) width else -width })
                .togetherWith(androidx.compose.animation.slideOutHorizontally(spec) { width -> if (forward) -width else width })
        },
        label = "sendStep",
    ) { shown -> content(shown) }
}

/**
 * The header every send step draws in place of a top bar (iOS `SendStepHeader`): Back (or Cancel
 * on the first step) on the left, the title in the middle, Cancel on the right once there is a
 * Back. Without [onCancel] (a step whose Cancel sits at the bottom, beside Continue) only the title
 * and Back show.
 */
@Composable
fun SendStepHeader(
    title: String,
    onBack: (() -> Unit)? = null,
    onCancel: (() -> Unit)? = null,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .padding(horizontal = 16.dp)
            .padding(top = 14.dp, bottom = 6.dp),
    ) {
        Text(
            title,
            color = LocalAppColors.current.textPrimary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 17.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            // room for the buttons only when there are any
            modifier = Modifier.padding(horizontal = if (onBack != null || onCancel != null) 96.dp else 16.dp),
        )
        if (onBack != null) {
            SheetBarIconButton(
                Icons.Filled.ArrowBackIosNew,
                contentDescription = stringResource(R.string.back),
                onClick = onBack,
                modifier = Modifier.align(Alignment.CenterStart).size(40.dp),
                iconSize = 18.dp,
            )
            if (onCancel != null) {
                SheetBarButton(stringResource(R.string.cancel), onClick = onCancel, modifier = Modifier.align(Alignment.CenterEnd))
            }
        } else if (onCancel != null) {
            SheetBarButton(stringResource(R.string.cancel), onClick = onCancel, modifier = Modifier.align(Alignment.CenterStart))
        }
    }
}

/**
 * A send step's Continue (iOS `SendContinueButton`): a teal capsule pinned at the bottom, full
 * width, or beside Cancel when the step has [onCancel] (its header then leaves Cancel out). An
 * optional second action ([secondaryTitle], [onSecondary]) sits full width under it - Request
 * Payment's QR (iOS 413f6d6d).
 */
@Composable
fun SendContinueButton(
    title: String,
    isEnabled: Boolean,
    onCancel: (() -> Unit)? = null,
    secondaryTitle: String? = null,
    secondaryIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onSecondary: (() -> Unit)? = null,
    action: () -> Unit,
) {
    val colors = LocalAppColors.current
    val haptic = com.kachat.app.util.rememberHaptics()
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            // no bar behind it: the button sits clean on the screen (iOS c0c4ee64, owner 2026-12-14)
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (onCancel != null) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp)
                    .clip(CircleShape)
                    .background(colors.surface)
                    .border(1.dp, KaspaTeal.copy(alpha = 0.35f), CircleShape)
                    .clickable(role = Role.Button, onClick = onCancel),
            ) {
                Text(stringResource(R.string.cancel), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .weight(1f)
                .height(56.dp)
                .clip(CircleShape)
                // A disabled button drains the accent on iOS: grey, not a dim teal (measured).
                .background(if (isEnabled) KaspaTeal else Color.Gray.copy(alpha = 0.25f))
                .clickable(enabled = isEnabled, role = Role.Button) {
                    haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                    action()
                },
        ) {
            Text(title, color = Color.Black.copy(alpha = if (isEnabled) 1f else 0.5f), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
    if (secondaryTitle != null && onSecondary != null) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .alpha(if (isEnabled) 1f else 0.4f)
                .clip(CircleShape)
                .background(colors.surface)
                .border(1.dp, KaspaTeal.copy(alpha = 0.35f), CircleShape)
                .clickable(enabled = isEnabled, role = Role.Button) {
                    haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                    onSecondary()
                },
        ) {
            if (secondaryIcon != null) Icon(secondaryIcon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
            Text(secondaryTitle, color = KaspaTeal, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
    }
}

/**
 * One step of a send (iOS `SendStepScreen`): the header, the step's [content], and Continue pinned
 * at the bottom. The first step (no [onBack]) has Cancel beside Continue; a later one has Back and
 * Cancel in its header.
 */
@Composable
fun SendStepScreen(
    title: String,
    onCancel: () -> Unit,
    canContinue: Boolean,
    onContinue: () -> Unit,
    onBack: (() -> Unit)? = null,
    continueTitle: String = stringResource(R.string.continue_label),
    /** An optional second button under Continue ([SendContinueButton]'s secondary action). */
    secondaryTitle: String? = null,
    secondaryIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onSecondary: (() -> Unit)? = null,
    /** Keyboard-sized, under a 1:1 chat's composer (iOS 7d3fc478 `SendStepScreen(compact:)`, owner 2026-12-08): one
     *  slim header line with Back, the content, and Cancel and Continue side by side under everything; no bottom bar. */
    compact: Boolean = false,
    /** Something is going out: Back and Cancel wait for it (a chat's slim steps; iOS audit 2026-12-08-4 H1). */
    isBusy: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (compact) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(LocalAppColors.current.background),
        ) {
            SendSlimHeader(title, onBack = if (isBusy) null else onBack)
            Column(Modifier.weight(1f).fillMaxWidth(), content = content)
            // Cancel and Continue under everything, the keypad too (owner, 2026-12-08)
            SendSlimButtons(
                onCancel = onCancel,
                actionTitle = continueTitle,
                canAct = canContinue && !isBusy,
                canCancel = !isBusy,
                action = onContinue,
            )
        }
        return
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LocalAppColors.current.background),
    ) {
        SendStepHeader(title, onBack = onBack, onCancel = if (onBack == null) null else onCancel)
        Column(Modifier.weight(1f).fillMaxWidth(), content = content)
        // no bar, but a long list fades out before the buttons: it read through them (iOS 47463893, 2026-12-17); a tap
        // beside or between the buttons never picks what's under them
        val fadeBase = LocalAppColors.current.background
        Box(
            Modifier
                .fillMaxWidth()
                .drawBehind {
                    val up = 12.dp.toPx()
                    val fade = 20.dp.toPx()
                    drawRect(
                        Brush.verticalGradient(listOf(fadeBase.copy(alpha = 0f), fadeBase), startY = -up, endY = -up + fade),
                        topLeft = androidx.compose.ui.geometry.Offset(0f, -up),
                        size = androidx.compose.ui.geometry.Size(size.width, fade),
                    )
                    drawRect(fadeBase, topLeft = androidx.compose.ui.geometry.Offset(0f, -up + fade), size = androidx.compose.ui.geometry.Size(size.width, size.height + up - fade))
                }
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            SendContinueButton(
                title = continueTitle,
                isEnabled = canContinue,
                onCancel = if (onBack == null) onCancel else null,
                secondaryTitle = secondaryTitle,
                secondaryIcon = secondaryIcon,
                onSecondary = onSecondary,
                action = onContinue,
            )
        }
    }
}

/** A keyboard-sized step's header line (iOS 7d3fc478 `SendSlimHeader`): Back at the left when there's a step to go back to,
 *  the title in the middle. */
@Composable
fun SendSlimHeader(title: String, onBack: (() -> Unit)? = null) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .padding(top = 6.dp, bottom = 2.dp)
            .height(30.dp),
    ) {
        KachatFitText(
            title,
            color = LocalAppColors.current.textPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            minScale = 0.7f,
            modifier = Modifier.padding(horizontal = 48.dp),
        )
        if (onBack != null) {
            SheetBarIconButton(
                Icons.Filled.ArrowBackIosNew,
                contentDescription = stringResource(R.string.back),
                onClick = onBack,
                modifier = Modifier.align(Alignment.CenterStart).size(30.dp),
                iconSize = 14.dp,
            )
        }
    }
}

/** A keyboard-sized step's Cancel and Continue, side by side at the bottom (iOS 7d3fc478 `SendSlimButtons`). */
@Composable
fun SendSlimButtons(
    onCancel: () -> Unit,
    actionTitle: String,
    canAct: Boolean,
    canCancel: Boolean = true,
    action: () -> Unit,
) {
    val colors = LocalAppColors.current
    val haptic = com.kachat.app.util.rememberHaptics()
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp)
            .padding(top = 6.dp, bottom = 4.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .weight(1f)
                .height(40.dp)
                .alpha(if (canCancel) 1f else 0.5f)
                .clip(CircleShape)
                .background(colors.surface)
                .border(1.dp, KaspaTeal.copy(alpha = 0.35f), CircleShape)
                .clickable(enabled = canCancel, role = Role.Button, onClick = onCancel),
        ) {
            Text(stringResource(R.string.cancel), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .weight(1f)
                .height(40.dp)
                .clip(CircleShape)
                // iOS: the accent, else tertiarySystemFill with secondary text
                .background(if (canAct) KaspaTeal else Color.Gray.copy(alpha = 0.25f))
                .clickable(enabled = canAct, role = Role.Button) {
                    haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                    action()
                },
        ) {
            Text(
                actionTitle,
                color = if (canAct) Color.Black else colors.textSecondary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

/**
 * "To alice.kachat", "From Chatting Address": one line of what a step is about, as a glass chip
 * above its content (iOS `SendStepChip`). [isAddress] shows an address monospaced, cut in the
 * middle.
 */
@Composable
fun SendStepChip(label: String, value: String, isAddress: Boolean = false) {
    val colors = LocalAppColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .sendKaspaGlass(18.dp)
            .padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
        Text(label, color = colors.textSecondary, fontSize = 15.sp)
        if (isAddress) {
            MiddleEllipsisText(value, color = colors.textPrimary, fontFamily = FontFamily.Monospace, fontSize = 14.sp)
        } else {
            Text(value, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The question a step asks, big, at the top of its content ("Who are you sending to?"). */
@Composable
fun SendStepQuestion(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = LocalAppColors.current.textPrimary,
        fontSize = 22.sp,
        fontWeight = FontWeight.Bold,
        modifier = modifier.fillMaxWidth(),
    )
}

/**
 * The From step (iOS bc3e1ff3 `fromStep`): "Where are you sending from?" with the Chatting Address
 * and Choose an Address pills. Chatting Address shows a card with its address and [balanceSompi];
 * Choose an Address lists every address right on the screen ([OwnAddressList]), no sheet. Picking
 * the chatting address from the list goes back to its pill. [header] goes above the question (the
 * chat sheet's "To <name>" chip). A website's Connect (iOS 48f5c357 `SiteConnectView`) asks its own
 * [question] with its own [pickNote], and leaves quantum addresses out ([excludeQuantum]).
 */
@Composable
fun SendFromStepContent(
    source: SendSource,
    onSourceChange: (SendSource) -> Unit,
    choosingFrom: Boolean,
    onChoosingFromChange: (Boolean) -> Unit,
    balanceSompi: Long?,
    walletViewModel: WalletViewModel,
    header: @Composable () -> Unit = {},
    /** The balance read failed: "No Kaspa node answered" with Retry under the card (iOS 1c54aa68, audit
     *  2026-12-10-4 L5); null when it isn't said here. */
    balanceFailed: Boolean = false,
    onRetryBalance: (() -> Unit)? = null,
    /** A chat payment's way of saying it (iOS 1c54aa68 ChatDetailView): Try Again in the card in place of the
     *  spinner, and the message in red under it. */
    retryInCard: Boolean = false,
    question: String = stringResource(R.string.send_step_where_from),
    pickNote: String = stringResource(R.string.send_step_pick_from),
    excludeQuantum: Boolean = false,
    /** Keyboard-sized, under a chat's composer (iOS 7d3fc478 `paymentFromStep`'s slim padding). */
    compact: Boolean = false,
) {
    val colors = LocalAppColors.current
    val chattingAddress by walletViewModel.address.collectAsState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(androidx.compose.foundation.rememberScrollState())
            .padding(horizontal = if (compact) 16.dp else 20.dp)
            .padding(top = if (compact) 6.dp else 12.dp, bottom = if (compact) 16.dp else 24.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp),
    ) {
        header()
        // keyboard-sized: the question as iPhone's panel words it, subheadline-sized (iOS 7d3fc478 `paymentFromStep`)
        if (compact) {
            Text(question, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.fillMaxWidth())
        } else {
            SendStepQuestion(question)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SelectablePill(
                title = com.kachat.app.services.accountString(R.string.chatting_address),
                selected = !choosingFrom,
                modifier = Modifier.weight(1f),
            ) {
                onChoosingFromChange(false)
                onSourceChange(SendSource.Chatting)
            }
            SelectablePill(
                title = stringResource(R.string.pr_choose_an_address),
                selected = choosingFrom,
                modifier = Modifier.weight(1f),
            ) { onChoosingFromChange(true) }
        }
        if (choosingFrom) {
            Text(pickNote, color = colors.textSecondary, fontSize = 13.sp)
            OwnAddressList(
                selected = if (source is SendSource.Chatting) null else source.address(chattingAddress),
                walletViewModel = walletViewModel,
                onPick = { picked ->
                    onSourceChange(picked)
                    // the chatting address picked from the list: back on its own pill
                    if (picked is SendSource.Chatting) onChoosingFromChange(false)
                },
                excludeQuantum = excludeQuantum,
            )
        } else {
            val address = source.address(chattingAddress)
            if (address != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .sendKaspaGlass(16.dp)
                        .padding(14.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(com.kachat.app.services.accountString(R.string.chatting_address), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "${address.take(14)}...${address.takeLast(6)}",
                            color = colors.textSecondary,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                        )
                    }
                    if (balanceSompi != null) {
                        Text(
                            "${KaspaUnit.plain(balanceSompi)} ${KaspaUnit.symbol}",
                            color = colors.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    } else if (balanceFailed && onRetryBalance != null && retryInCard) {
                        Text(
                            stringResource(R.string.try_again),
                            color = colors.accent,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable(onClick = onRetryBalance),
                        )
                    } else if (!(balanceFailed && onRetryBalance != null)) {
                        com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(18.dp), color = colors.textSecondary, strokeWidth = 2.dp)
                    }
                }
                if (balanceFailed && onRetryBalance != null && retryInCard) {
                    Text(stringResource(R.string.a7db734_no_node_answered), color = colors.danger, fontSize = 13.sp)
                }
                // a failed read says so, with a retry (iOS 1c54aa68, audit 2026-12-10-4 L5)
                if (balanceFailed && onRetryBalance != null && !retryInCard) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            stringResource(R.string.a7db734_no_node_answered),
                            color = colors.warning,
                            fontSize = 13.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            stringResource(R.string.retry),
                            color = colors.accent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable(onClick = onRetryBalance),
                        )
                    }
                }
            }
        }
    }
}

/** The name of where a send comes from: "Chatting Address", or the picked address's name. */
@Composable
fun sendSourceTitle(source: SendSource): String = when (source) {
    SendSource.Chatting -> com.kachat.app.services.accountString(R.string.chatting_address)
    is SendSource.Spending -> source.label
}

/** The From address's balance (the amount's Available and its check), loaded again whenever the
 *  source changes; null while it loads (iOS `.task(id: source)`). */
@Composable
fun rememberSendSourceBalance(source: SendSource, walletViewModel: WalletViewModel): Long? =
    rememberSendSourceBalanceState(source, walletViewModel).balanceSompi

/** The From address's balance, or that its read failed ([failed]: "No Kaspa node answered" with [retry], never a
 *  spinner for good; iOS 1c54aa68, audit 2026-12-10-4 L5). */
class SendSourceBalance(val balanceSompi: Long?, val failed: Boolean, val retry: () -> Unit)

@Composable
fun rememberSendSourceBalanceState(source: SendSource, walletViewModel: WalletViewModel): SendSourceBalance {
    val chattingAddress by walletViewModel.address.collectAsState()
    val address = source.address(chattingAddress)
    var attempt by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var failed by remember(source, address, attempt) { mutableStateOf(false) }
    val balance by androidx.compose.runtime.produceState<Long?>(initialValue = null, source, address, attempt) {
        value = null
        failed = false
        if (address == null) return@produceState
        val read = walletViewModel.addressBalanceSompi(address)
        value = read
        // a failed read says nothing about the balance: left unknown, and said, with a retry
        if (read == null) failed = true
    }
    return SendSourceBalance(balance, failed) { attempt += 1 }
}

/**
 * A review's big amount (iOS `reviewAmount`): [label] ("You're sending", "Consolidating"), the
 * amount, and its value in your currency under it; a spinner while there is no amount yet.
 */
@Composable
fun SendReviewAmount(
    label: String,
    amountSompi: Long?,
    priceInCurrency: Double?,
    currencyCode: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAppColors.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Text(label, color = colors.textSecondary, fontSize = 15.sp)
        if (amountSompi != null) {
            KachatFitText(
                "${KaspaUnit.plain(amountSompi)} ${KaspaUnit.symbol}",
                color = colors.textPrimary,
                fontSize = 40.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = IosRoundedFontFamily,
                minScale = 0.5f,
            )
            if (priceInCurrency != null && priceInCurrency > 0.0) {
                Text(
                    com.kachat.app.util.formatFiatAmount(amountSompi / 100_000_000.0 * priceInCurrency, currencyCode),
                    color = colors.textSecondary,
                    fontSize = 15.sp,
                )
            }
        } else {
            Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
                com.kachat.app.ui.theme.IosActivityIndicator(color = colors.textSecondary)
            }
        }
    }
}

/** A review's To / From / Total card: rows split by dividers (iOS `reviewRow`s on a glass card). */
@Composable
fun SendReviewCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .sendKaspaGlass(20.dp)
            .padding(14.dp),
        content = content,
    )
}

/** One row of [SendReviewCard]: the label on the left, its value on the right, trailing aligned. */
@Composable
fun SendReviewRow(label: String, value: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        Text(label, color = LocalAppColors.current.textSecondary, fontSize = 15.sp)
        // The value takes the rest of the row and sits at its trailing edge, however short.
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
            value()
        }
    }
}

/** A review row's main line: semibold, cut at the end. */
@Composable
fun SendReviewValue(text: String) {
    Text(
        text,
        color = LocalAppColors.current.textPrimary,
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.End,
        style = TextStyle(fontFeatureSettings = "tnum"),
    )
}

/** A review row's address line under its name: small, monospaced, in full and wrapped, as iOS's `SendReviewAddress`
 *  always is (vaults' Review, Inheritance's Trusted Address, Cold Storage); [middleEllipsis] cuts it in the middle. */
@Composable
fun SendReviewAddress(address: String, middleEllipsis: Boolean = false) {
    val colors = LocalAppColors.current
    if (middleEllipsis) {
        MiddleEllipsisText(address, color = colors.textSecondary, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
    } else {
        SendReviewFullAddress(address)
    }
}

/**
 * One side of a send on its Review, To or From (iOS 46bde0ad `SendReviewParty`, owner 2026-12-01):
 * inside the Review's summary card, the picture (the address's own, else the default empty avatar)
 * at 44 dp on the left, then the [label], the name and the full address, all left-aligned. Every
 * send's Review uses it for both rows, so they look alike.
 * - [name]: the name you saved for the address (a chat or Address Book name, [savedName]) shows
 *   as is. Any other name that is, or reads as, a username (typed "bob", the indexer's label for
 *   the address) shows only once the registry confirms the address holds it, as "@bob", so it
 *   can't pass for a saved contact; unconfirmed, it isn't shown (the full address still is). An
 *   indexer's label is only a claim: a lying one could make a scammer's address read "alice".
 *   Other names (a payment request's "ChangeNOW", "Shared Pot") show as is (iOS f5def5c8).
 * - [savedName]: the name you gave this address in a chat, when the caller knows it; the Address
 *   Book's name otherwise (iOS `savedName`: `assignedName`, else `customName`).
 * - [fallbackName]: shown only when the address has no confirmed username (From: "Chatting
 *   Address", "Address #3", "Cold Storage"), so your own address reads as your username when it
 *   has one.
 * - [isRecipient]: To. Paying someone counts as looking at them, so their `.kachat` picture may be
 *   looked up (`KachatSocialImageResolver.noteProfileOpened`).
 */
@Composable
fun SendReviewParty(
    label: String,
    address: String,
    name: String? = null,
    fallbackName: String? = null,
    isRecipient: Boolean = false,
    savedName: String? = null,
) {
    val colors = LocalAppColors.current
    val trimmedName = name?.trim()?.takeIf { it.isNotEmpty() }
    // the name you gave this address yourself: a chat name, else its Address Book name
    val saved = (savedName?.trim()?.takeIf { it.isNotEmpty() }
        ?: com.kachat.app.services.AddressBookManager.nameFor(address))?.trim()?.takeIf { it.isNotEmpty() }
    /** The username confirmed for this address (bare), shown as "@name". */
    var username by remember(address, trimmedName) { mutableStateOf<String?>(null) }
    /** [name] is a username claim the registry didn't (or hasn't yet) confirm: not shown. */
    var nameUnconfirmed by remember(address, trimmedName) { mutableStateOf(trimmedName != null && trimmedName != saved) }
    LaunchedEffect(address, trimmedName, isRecipient) {
        username = null
        // anything but your own name for the address waits for the identity check below
        nameUnconfirmed = trimmedName != null && trimmedName != saved
        if (isRecipient) com.kachat.app.services.kachatnames.KachatSocialImageResolver.instance?.noteProfileOpened(address)
        val registry = com.kachat.app.services.kachatnames.KachatNamesRegistry.shared
        if (!com.kachat.app.services.kachatnames.KachatNamesService.isEnabled || registry == null) {
            nameUnconfirmed = false
            return@LaunchedEffect
        }
        if (trimmedName != null) {
            if (trimmedName == saved) return@LaunchedEffect
            val identityLabel = try {
                registry.identity(address).label
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val claimed = com.kachat.app.models.KachatNameLabel.claimedUsername(trimmedName, identityLabel)
            if (claimed == null) {
                nameUnconfirmed = false // not a username: shown as given
                return@LaunchedEffect
            }
            if (registry.nameBelongs(claimed, address)) {
                username = claimed
                nameUnconfirmed = false
            }
            return@LaunchedEffect
        }
        username = registry.verifiedUsername(address)
    }
    val shownName = com.kachat.app.models.KachatNameLabel.reviewShownName(
        username = username, name = trimmedName, savedName = saved,
        nameUnconfirmed = nameUnconfirmed, fallbackName = fallbackName,
    )
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        ContactAvatar(imageUrl = null, fallbackText = "", size = 44.dp, address = address)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.weight(1f)) {
            Text(label, color = colors.textSecondary, fontSize = 15.sp)
            if (shownName != null) {
                Text(shownName, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            SendReviewFullAddress(address)
        }
    }
}

/**
 * An address on a send's Review, To or From (iOS 46bde0ad `SendReviewAddress`, owner 2026-12-01):
 * always in full, wrapped, never cut in the middle - the last check before money moves, so every
 * character must be there to compare. Display only ([SendReviewAddressText.wrappable]).
 */
@Composable
fun SendReviewFullAddress(address: String) {
    Text(
        com.kachat.app.util.SendReviewAddressText.wrappable(address),
        color = LocalAppColors.current.textSecondary,
        fontSize = 12.sp,
        fontFamily = FontFamily.Monospace,
        textAlign = TextAlign.Start,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** The Total row's value: amount + fee, a spinner while either is being worked out, else "—". */
@Composable
fun SendReviewTotal(amountSompi: Long?, feeSompi: Long?, isWorking: Boolean) {
    when {
        amountSompi != null && feeSompi != null -> SendReviewValue("${KaspaUnit.plain(amountSompi + feeSompi)} ${KaspaUnit.symbol}")
        isWorking -> com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(16.dp), color = LocalAppColors.current.textSecondary, strokeWidth = 2.dp)
        else -> Text("—", color = LocalAppColors.current.textSecondary, fontSize = 15.sp)
    }
}

/**
 * A review's fee editor (its fee row's Edit, iOS `SendFeeEditorScreen`): the whole network fee
 * typed on [KaspaKeypad]; Confirm hands it back, Cancel leaves it as it was. Says the network's
 * minimum when known ([minimumSompi]) and warns, in orange, at more than ten times
 * [referenceSompi] (the minimum, else the fee it opened with). Cancel sits at the bottom, beside
 * Confirm.
 */
@Composable
fun SendFeeEditorScreen(
    draft: String,
    onDraftChange: (String) -> Unit,
    onCancel: () -> Unit,
    onConfirm: (Long) -> Unit,
    minimumSompi: Long? = null,
    referenceSompi: Long? = null,
    /** Keyboard-sized ([SendStepScreen]'s `compact`, iOS 7d3fc478). */
    compact: Boolean = false,
) {
    val colors = LocalAppColors.current
    val haptic = com.kachat.app.util.rememberHaptics()
    val draftSompi = KaspaUnit.sompiFromUserText(draft)?.takeIf { it > 0 }
    val reference = minimumSompi ?: referenceSompi
    val isHigh = draftSompi != null && reference != null && reference > 0 && draftSompi > reference * 10
    val minimumLine = minimumSompi?.let { KaspaUnit.label(stringResource(R.string.send_fee_minimum, KaspaUnit.plain(it))) }
    val footnote = if (isHigh) {
        listOfNotNull(stringResource(R.string.send_fee_much_more), minimumLine).joinToString(" ")
    } else minimumLine
    BackHandler(onBack = onCancel)
    SendStepScreen(
        title = stringResource(R.string.network_fee),
        onCancel = onCancel,
        canContinue = draftSompi != null,
        continueTitle = stringResource(R.string.confirm),
        onContinue = {
            draftSompi?.let {
                haptic(com.kachat.app.util.IosHaptic.SUCCESS)
                onConfirm(it)
            }
        },
        compact = compact,
    ) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (!compact) {
                Text(
                    stringResource(R.string.send_set_fee),
                    color = colors.textPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            Spacer(if (compact) Modifier.weight(1f).heightIn(min = 2.dp) else Modifier.weight(1f))
            KeypadAmountText(typed = draft, unit = KaspaUnit.symbol, accessibilityName = stringResource(R.string.network_fee), compact = compact)
            Text(
                footnote ?: " ",
                color = if (isHigh) colors.warning else colors.textSecondary,
                fontSize = if (compact) 12.sp else 13.sp,
                textAlign = TextAlign.Center,
                maxLines = if (compact) 2 else Int.MAX_VALUE,
                modifier = Modifier.padding(top = if (compact) 2.dp else 10.dp).padding(horizontal = 24.dp),
            )
            Spacer(if (compact) Modifier.weight(1f).heightIn(min = 4.dp) else Modifier.weight(1f))
            KaspaKeypad(modifier = Modifier.padding(horizontal = 12.dp), compact = compact) { key ->
                val text = KaspaKeypad.applying(key, draft, maxDecimals = 8)
                if (text == draft) {
                    haptic(com.kachat.app.util.IosHaptic.IMPACT_HEAVY)
                } else {
                    onDraftChange(text)
                }
            }
        }
    }
}

/**
 * The amount on a send's Amount step, typed on the app's own number pad ([KaspaKeypad]), so no
 * system keyboard comes up (iOS `KaspaKeypadAmountEntry`): the big amount and its unit, the KAS /
 * your-currency switch and Max, a [footnote] (Available, or why the amount can't be sent; red with
 * [footnoteIsError]), then the keys. Hands the screen the KAS amount text after every key through
 * [fiatAmountState]'s own callback, like [KaspaAmountEntry]. [onKeyTyped] runs on any key (not
 * Max): the screen stops treating the amount as Max.
 */
@Composable
fun KaspaKeypadAmountEntry(
    fiatAmountState: KaspaFiatAmountState,
    priceInCurrency: Double?,
    currencyCode: String,
    onMax: () -> Unit,
    modifier: Modifier = Modifier,
    isEstimatingMax: Boolean = false,
    maxEnabled: Boolean = true,
    /** False leaves Max out (asking for an amount, not sending one: Request Payment). */
    showsMax: Boolean = true,
    footnote: String? = null,
    footnoteIsError: Boolean = false,
    onKeyTyped: () -> Unit = {},
    /** Keyboard-sized (iOS 7d3fc478 `compact`, [SendStepScreen]'s): the amount with the currency switch on its left and
     *  Max on its right, smaller keys. */
    compact: Boolean = false,
) {
    val colors = LocalAppColors.current
    val haptic = com.kachat.app.util.rememberHaptics()
    // no amount typed in your currency on an old price (iOS 1c54aa68, audit 2026-12-10-5 M8)
    val priceIsStale = stalePriceFiatGuard(fiatAmountState, priceInCurrency)
    val switchButton: @Composable () -> Unit = {
            if (priceInCurrency != null) {
                val switchLabel = stringResource(R.string.payment_switch_currency)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .alpha(if (priceIsStale) 0.4f else 1f)
                        .sendKaspaGlass(14.dp)
                        .clickable(enabled = !priceIsStale) { fiatAmountState.toggleMode(priceInCurrency) }
                        .clearAndSetSemantics {
                            contentDescription = switchLabel
                            role = Role.Button
                        }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Icon(Icons.Default.SwapVert, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(14.dp))
                    Text(
                        fiatAmountState.conversionLabelText(priceInCurrency, currencyCode)
                            ?: if (fiatAmountState.isFiatMode) KaspaUnit.symbol else currencyCode.uppercase(),
                        color = colors.textPrimary,
                        fontSize = 12.sp,
                    )
                }
            }
    }
    val maxButton: @Composable () -> Unit = {
            if (showsMax) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .alpha(if (maxEnabled) 1f else 0.5f)
                        .sendKaspaGlass(14.dp)
                        .clickable(enabled = maxEnabled && !isEstimatingMax, role = Role.Button) { onMax() }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    if (isEstimatingMax) {
                        com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(14.dp), color = KaspaTeal, strokeWidth = 2.dp)
                    } else {
                        Text(stringResource(R.string.max), color = KaspaTeal, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    }
                }
            }
    }
    val unit = if (fiatAmountState.isFiatMode) currencyCode.uppercase() else KaspaUnit.symbol
    val amountName = KaspaUnit.label(stringResource(R.string.amount_kas))
    Column(modifier = modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (compact) {
            Spacer(Modifier.weight(1f).heightIn(min = 2.dp))
            // the amount in the middle, the currency switch on its left and Max on its right (owner, 2026-12-08), room kept
            // on both sides so a long amount shrinks before it reaches them
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                KeypadAmountText(
                    typed = fiatAmountState.displayText,
                    unit = unit,
                    accessibilityName = amountName,
                    compact = true,
                    modifier = Modifier.padding(horizontal = 76.dp),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.matchParentSize().padding(horizontal = 16.dp),
                ) {
                    switchButton()
                    Spacer(Modifier.weight(1f).widthIn(min = 8.dp))
                    maxButton()
                }
            }
        } else {
            Spacer(Modifier.weight(1f))
            KeypadAmountText(typed = fiatAmountState.displayText, unit = unit, accessibilityName = amountName)
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 12.dp),
            ) {
                switchButton()
                maxButton()
            }
        }
        if (priceIsStale && priceInCurrency != null) StalePriceNote()
        Text(
            footnote ?: " ",
            color = if (footnoteIsError) colors.danger else colors.textSecondary,
            fontSize = if (compact) 12.sp else 13.sp,
            textAlign = TextAlign.Center,
            maxLines = if (compact) 1 else 2,
            overflow = if (compact) TextOverflow.Ellipsis else TextOverflow.Clip,
            modifier = Modifier.padding(top = if (compact) 2.dp else 10.dp).padding(horizontal = 20.dp),
        )
        Spacer(if (compact) Modifier.weight(1f).heightIn(min = 4.dp) else Modifier.weight(1f))
        KaspaKeypad(modifier = Modifier.padding(horizontal = if (compact) 8.dp else 12.dp), compact = compact) { key ->
            val shown = fiatAmountState.displayText
            val text = KaspaKeypad.applying(key, shown, maxDecimals = if (fiatAmountState.isFiatMode) 2 else 8)
            if (text == shown) {
                haptic(com.kachat.app.util.IosHaptic.IMPACT_HEAVY)
            } else {
                onKeyTyped()
                fiatAmountState.onDisplayTextChange(text, priceInCurrency)
            }
        }
    }
}

/** "The price is out of date.", under an amount entry while the KAS price is over 15 minutes old (iOS 1c54aa68
 *  `StalePriceNote`, audit 2026-12-10-5 M8). */
@Composable
fun StalePriceNote() {
    Text(
        stringResource(R.string.a1c54_wallet_price_out_of_date),
        color = LocalAppColors.current.warning,
        fontSize = 12.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(top = 4.dp),
    )
}

/**
 * Whether the KAS price is stale ([com.kachat.app.util.KasPriceAge]); while it is, an amount entry is in KAS: one typed
 * in your currency goes back to the KAS it holds (iOS 1c54aa68 `StalePriceFiatGuard`, audit 2026-12-10-5 M8: a fiat
 * amount was sent at a price of any age).
 */
@Composable
fun stalePriceFiatGuard(fiatAmountState: KaspaFiatAmountState, priceInCurrency: Double?): Boolean {
    val stale by com.kachat.app.util.KasPriceAge.isStale.collectAsState()
    // The price is fetched at launch and on Wallet only: an amount asked for anywhere else (a chat's gift or Send KAS)
    // after 15 minutes read "The price is out of date." and never fetched one (iOS 4ae506da, owner 2026-12-12). Asked on
    // appear and as it goes stale; a price over five minutes old is fetched again, one fetch at a time.
    val owner = androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner.current
    val priceModel = if (owner != null) androidx.hilt.navigation.compose.hiltViewModel<com.kachat.app.viewmodels.KasPriceViewModel>(owner) else null
    LaunchedEffect(priceModel) { priceModel?.refreshIfStale() }
    LaunchedEffect(stale) { if (stale) priceModel?.refreshIfStale() }
    LaunchedEffect(stale, priceInCurrency) {
        if (stale && fiatAmountState.isFiatMode && priceInCurrency != null) fiatAmountState.toggleMode(priceInCurrency)
    }
    return stale
}

/**
 * The big number a keypad types into (iOS `KeypadAmountText`): the typed text grouped
 * ("12,345.5", "0" while empty) and its unit, shrinking as it grows.
 */
@Composable
fun KeypadAmountText(
    typed: String,
    unit: String,
    accessibilityName: String,
    /** Keyboard-sized (iOS 7d3fc478 `compact`): 38 / 30 / 24 instead of 60 / 46 / 34. */
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAppColors.current
    val display = if (typed.isEmpty()) "0" else KaspaAmountGrouping.grouped(typed)
    val fontSize = when {
        display.length <= 7 -> if (compact) 38.sp else 60.sp
        display.length <= 10 -> if (compact) 30.sp else 46.sp
        else -> if (compact) 24.sp else 34.sp
    }
    Row(
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .clearAndSetSemantics { contentDescription = "$accessibilityName, $display" },
    ) {
        KachatFitText(
            display,
            color = if (typed.isEmpty()) colors.textSecondary else colors.textPrimary,
            fontSize = fontSize,
            fontWeight = FontWeight.Bold,
            fontFamily = IosRoundedFontFamily,
            minScale = 0.5f,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            unit,
            color = colors.textSecondary,
            fontSize = fontSize * 0.5f,
            fontWeight = FontWeight.SemiBold,
            fontFamily = IosRoundedFontFamily,
            maxLines = 1,
            modifier = Modifier.padding(bottom = 6.dp),
        )
    }
}

/**
 * The app's own number pad (iOS `KaspaKeypad`): 1-9, the decimal point (the device's own "," or
 * "."), 0 and delete - hold it to clear. Used where a system keyboard would cover the screen (a
 * send's Amount step, the fee editor).
 */
object KaspaKeypad {
    sealed class Key {
        data class Digit(val value: Int) : Key()
        object Decimal : Key()
        object Delete : Key()
        object Clear : Key()
    }

    internal val rows: List<List<Key>> = listOf(
        listOf(Key.Digit(1), Key.Digit(2), Key.Digit(3)),
        listOf(Key.Digit(4), Key.Digit(5), Key.Digit(6)),
        listOf(Key.Digit(7), Key.Digit(8), Key.Digit(9)),
        listOf(Key.Decimal, Key.Digit(0), Key.Delete),
    )

    /**
     * The amount text after a key: plain digits with "." as the point, at most [maxDecimals]
     * decimals and 11 whole digits (more than all the Kaspa there will ever be). A leading zero
     * gives way to the next digit; the point on an empty amount writes "0.". A key that can't
     * apply leaves the text as it was.
     */
    fun applying(key: Key, text: String, maxDecimals: Int): String = when (key) {
        Key.Clear -> ""
        Key.Delete -> text.dropLast(1)
        Key.Decimal -> when {
            text.contains('.') || maxDecimals == 0 -> text
            text.isEmpty() -> "0."
            else -> "$text."
        }
        is Key.Digit -> {
            val point = text.indexOf('.')
            when {
                point >= 0 -> if (text.length - point - 1 >= maxDecimals) text else text + key.value
                text == "0" -> key.value.toString()
                text.length >= 11 -> text
                else -> text + key.value
            }
        }
    }
}

/** The keys of [KaspaKeypad.rows], three to a row, each as wide as the others. */
@Composable
fun KaspaKeypad(
    modifier: Modifier = Modifier,
    /** Smaller keys, for a keyboard-sized step (iOS 7d3fc478 `KaspaKeypad(compact:)`): 38 high, 24 sp. */
    compact: Boolean = false,
    onKey: (KaspaKeypad.Key) -> Unit,
) {
    // a number pad keeps its layout in every language, delete at the right as on a phone's own pad
    // (iOS 1c54aa68, audit 2026-12-10-3 L10)
    com.kachat.app.ui.theme.LeftToRight { Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        KaspaKeypad.rows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { key -> KeypadKeyButton(key, onKey, Modifier.weight(1f), compact) }
            }
        }
    } }
}

/** A keypad key: a soft round highlight and a slight shrink while pressed. */
@Composable
private fun KeypadKeyButton(key: KaspaKeypad.Key, onKey: (KaspaKeypad.Key) -> Unit, modifier: Modifier, compact: Boolean = false) {
    val colors = LocalAppColors.current
    val haptic = com.kachat.app.util.rememberHaptics()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(if (pressed) 0.94f else 1f, androidx.compose.animation.core.tween(120), label = "keypadKey")
    val currentOnKey by rememberUpdatedState(onKey)
    val label = when (key) {
        is KaspaKeypad.Key.Digit -> key.value.toString()
        KaspaKeypad.Key.Decimal -> stringResource(R.string.keypad_decimal_point)
        else -> stringResource(R.string.delete)
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(if (compact) 38.dp else 58.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(16.dp))
            .background(colors.textPrimary.copy(alpha = if (pressed) 0.08f else 0f))
            .pointerInput(key) {
                detectTapGestures(
                    onPress = { offset ->
                        val press = androidx.compose.foundation.interaction.PressInteraction.Press(offset)
                        interaction.emit(press)
                        val released = tryAwaitRelease()
                        interaction.emit(
                            if (released) androidx.compose.foundation.interaction.PressInteraction.Release(press)
                            else androidx.compose.foundation.interaction.PressInteraction.Cancel(press)
                        )
                    },
                    onTap = {
                        haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                        currentOnKey(key)
                    },
                    // delete held: clear the whole amount
                    onLongPress = if (key == KaspaKeypad.Key.Delete) {
                        {
                            haptic(com.kachat.app.util.IosHaptic.IMPACT_MEDIUM)
                            currentOnKey(KaspaKeypad.Key.Clear)
                        }
                    } else null,
                )
            }
            .clearAndSetSemantics {
                contentDescription = label
                role = Role.Button
                onClick(label = label) {
                    currentOnKey(key)
                    true
                }
            },
    ) {
        when (key) {
            is KaspaKeypad.Key.Digit -> KeypadKeyText(key.value.toString(), compact)
            KaspaKeypad.Key.Decimal -> KeypadKeyText(KaspaAmountGrouping.decimalPoint().toString(), compact)
            else -> Icon(Icons.AutoMirrored.Outlined.Backspace, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(if (compact) 22.dp else 26.dp))
        }
    }
}

@Composable
private fun KeypadKeyText(text: String, compact: Boolean = false) {
    Text(text, color = LocalAppColors.current.textPrimary, fontSize = if (compact) 24.sp else 30.sp, fontWeight = FontWeight.Medium, fontFamily = IosRoundedFontFamily)
}

// MARK: - Send button

/**
 * The send button: slide the white knob to the right end to send, so a payment can't go out on a
 * stray touch. Haptics on the first move and on reaching the end; letting go before the end
 * springs it back; after a send that didn't go through (an error, the small-amount question) it
 * resets by itself, and again when the send finishes. Accessibility services get a plain click
 * action. With [requiresSlide] false it's an ordinary tap in the same look (KasSigner's "Build
 * Unsigned Transaction", which moves nothing by itself). Mirrors iOS's `SendActionButton`
 * (afaad34, was HoldToSendButton).
 */
@Composable
fun SendActionButton(
    title: String,
    isBusy: Boolean,
    isEnabled: Boolean,
    onSend: () -> Unit,
    requiresSlide: Boolean = true,
) {
    // iOS: a light impact as the knob leaves the start, a medium one when it reaches the end.
    val haptic = com.kachat.app.util.rememberHaptics()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val currentOnSend by rememberUpdatedState(onSend)
    val currentBusy by rememberUpdatedState(isBusy)
    val active = isEnabled && !isBusy
    val currentActive by rememberUpdatedState(active)
    val height = 56.dp
    val inset = 4.dp
    val knob = height - inset * 2
    // How far the knob has travelled, in px.
    var offset by remember { mutableFloatStateOf(0f) }
    var reachedEnd by remember { mutableStateOf(false) }
    var resetJob by remember { mutableStateOf<Job?>(null) }

    fun reset() {
        reachedEnd = false
        resetJob?.cancel()
        resetJob = scope.launch {
            // iOS .spring(response: 0.35, dampingFraction: 0.8).
            animate(offset, 0f, animationSpec = spring(dampingRatio = 0.8f, stiffness = 322f)) { value, _ -> offset = value }
        }
    }

    // The send finished (or failed after starting): put the knob back.
    LaunchedEffect(isBusy) { if (!isBusy && offset != 0f) reset() }

    // The knob's offset and the drag's width are one direction: a slider mirrored in Arabic, Persian or Hebrew
    // mixed the two (iOS 1c54aa68, audit 2026-12-10-3 L10).
    com.kachat.app.ui.theme.LeftToRight { BoxWithConstraints(
        contentAlignment = Alignment.CenterStart,
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clip(CircleShape)
            .background(KaspaTeal.copy(alpha = if (isEnabled || isBusy) 1f else 0.4f))
            .then(
                if (requiresSlide) Modifier
                else Modifier.pointerInput(Unit) { detectTapGestures(onTap = { if (currentActive) currentOnSend() }) }
            )
            .clearAndSetSemantics {
                contentDescription = title
                role = Role.Button
                onClick(label = title) {
                    if (active) currentOnSend()
                    true
                }
            },
    ) {
        val knobPx = with(density) { knob.toPx() }
        val insetPx = with(density) { inset.toPx() }
        val maxOffset = (constraints.maxWidth - knobPx - insetPx * 2).coerceAtLeast(1f)
        val progress = if (requiresSlide) (offset / maxOffset).coerceIn(0f, 1f) else 0f

        if (requiresSlide) {
            // The trail behind the knob.
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(inset * 2 + knob + with(density) { offset.toDp() })
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.25f)),
            )
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (isBusy) 1f else 1f - progress),
        ) {
            if (isBusy) {
                CircularProgressIndicator(color = Color.Black, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
            } else {
                Text(title, color = Color.Black, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            }
        }
        if (requiresSlide && !isBusy) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .offset { IntOffset((insetPx + offset).roundToInt(), 0) }
                    .size(knob)
                    .shadow(4.dp, CircleShape)
                    .clip(CircleShape)
                    .background(Color.White)
                    .pointerInput(maxOffset) {
                        detectHorizontalDragGestures(
                            onDragStart = { if (currentActive) resetJob?.cancel() },
                            onDragEnd = {
                                if (!currentActive) return@detectHorizontalDragGestures
                                if (offset >= maxOffset * 0.95f) {
                                    offset = maxOffset
                                    currentOnSend()
                                    // A send that didn't start (dust question, a validation
                                    // error) leaves it not busy: put the knob back.
                                    scope.launch {
                                        delay(600)
                                        if (!currentBusy) reset()
                                    }
                                } else {
                                    reset()
                                }
                            },
                            onDragCancel = { reset() },
                        ) { change, dragAmount ->
                            if (!currentActive) return@detectHorizontalDragGestures
                            change.consume()
                            val next = (offset + dragAmount).coerceIn(0f, maxOffset)
                            if (offset == 0f && next > 0f) haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                            offset = next
                            if (offset >= maxOffset && !reachedEnd) {
                                reachedEnd = true
                                haptic(com.kachat.app.util.IosHaptic.IMPACT_MEDIUM)
                            } else if (offset < maxOffset) {
                                reachedEnd = false
                            }
                        }
                    },
            ) {
                Icon(
                    Icons.Default.KeyboardDoubleArrowRight,
                    contentDescription = null,
                    tint = KaspaTeal,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    } }
}

/**
 * The line under an address field: "Valid address", the other network's reason ("This is a
 * Testnet address. KaChat is on Mainnet."), or "Invalid address format" (iOS
 * `KaspaAddress.validityText`, ce20e87).
 */
@Composable
fun addressValidityText(address: String, isValid: Boolean): String = when {
    isValid -> stringResource(R.string.valid_address)
    else -> KaspaAddress.otherNetworkMessageRes(address)?.let { stringResource(it) }
        ?: stringResource(R.string.invalid_address_format)
}
