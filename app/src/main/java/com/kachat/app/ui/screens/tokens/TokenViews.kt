package com.kachat.app.ui.screens.tokens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ArrowCircleDown
import androidx.compose.material.icons.filled.ArrowCircleUp
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Merge
import androidx.compose.material.icons.filled.SwapHorizontalCircle
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.viewModelScope
import com.kachat.app.R
import com.kachat.app.services.tokens.TokenActivity
import com.kachat.app.services.tokens.TokenAmount
import com.kachat.app.services.tokens.TokenHolding
import com.kachat.app.services.tokens.WalletToken
import com.kachat.app.ui.screens.AddressReceivePage
import com.kachat.app.ui.screens.AddressReceiveView
import com.kachat.app.ui.screens.IosFullSheet
import com.kachat.app.ui.screens.KachatFitText
import com.kachat.app.ui.screens.LargeTitleSize
import com.kachat.app.ui.screens.MiddleEllipsisText
import com.kachat.app.ui.screens.QrPageDismiss
import com.kachat.app.ui.screens.ReceiveNote
import com.kachat.app.ui.screens.ReceiveNotes
import com.kachat.app.ui.screens.SelectablePill
import com.kachat.app.ui.screens.amount
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.ui.theme.mirrorInRtl
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.rememberHaptics
import com.kachat.app.viewmodels.TokenViewModel
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// iOS 5b7c772c `Views/Tokens/TokenViews.swift`: a history row, and Receive.

// The Wallet tab's balance cards and their pager went with iOS 09c9e601 (a balance list,
// WalletScreen's WalletBalanceRow, took their place).

// MARK: - Activity

/**
 * One line of a token's history, drawn like a transaction on a Kaspa address's page (iOS
 * `TokenActivityRow`): the circled arrow, Received or Sent in its colour, the transaction id, the
 * date and time; on the right the signed amount, the fee when this phone paid it, and the explorer
 * mark. A tap opens the transaction in the explorer Settings names.
 */
@Composable
fun TokenActivityRow(
    token: WalletToken,
    row: TokenActivity,
    modifier: Modifier = Modifier,
    tokenViewModel: TokenViewModel = hiltViewModel(),
) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val uriHandler = LocalUriHandler.current
    val explorer by tokenViewModel.kaspaExplorer.collectAsState()
    val kind = row.kindValue ?: TokenActivity.Kind.RECEIVED
    val isIn = kind == TokenActivity.Kind.RECEIVED || kind == TokenActivity.Kind.BRIDGED || kind == TokenActivity.Kind.SWAPPED
    // A combine moves nothing in or out: no sign.
    val sign = if (kind == TokenActivity.Kind.COMBINED) "" else if (isIn) "+" else "-"
    val tint = when (kind) {
        TokenActivity.Kind.RECEIVED, TokenActivity.Kind.BRIDGED, TokenActivity.Kind.SWAPPED -> colors.success
        TokenActivity.Kind.SENT -> colors.danger
        TokenActivity.Kind.COMBINED -> KaspaTeal
    }
    val icon = when (kind) {
        TokenActivity.Kind.RECEIVED, TokenActivity.Kind.BRIDGED -> Icons.Filled.ArrowCircleDown
        TokenActivity.Kind.SENT -> Icons.Filled.ArrowCircleUp
        TokenActivity.Kind.SWAPPED -> Icons.Filled.SwapHorizontalCircle
        TokenActivity.Kind.COMBINED -> Icons.Filled.Merge
    }
    val title = stringResource(
        when (kind) {
            TokenActivity.Kind.RECEIVED -> R.string.payment_received
            TokenActivity.Kind.SENT -> R.string.sent
            TokenActivity.Kind.SWAPPED -> R.string.token_activity_swapped
            TokenActivity.Kind.BRIDGED -> R.string.token_activity_bridged_in
            TokenActivity.Kind.COMBINED -> R.string.token_activity_combined_coins
        }
    )
    val txid = row.txid
    val dateText = remember(row.date) {
        java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(row.date))
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .clickable(enabled = txid != null) {
                val id = txid ?: return@clickable
                haptic(IosHaptic.IMPACT_LIGHT)
                runCatching { uriHandler.openUri(explorer.txUrl(id)) }
            }
            .padding(vertical = 4.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(26.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, color = tint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                if (row.pending) {
                    Text(stringResource(R.string.token_pending), color = colors.warning, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
            MiddleEllipsisText(
                txid ?: row.counterparty,
                color = colors.textSecondary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
            Text(dateText, color = colors.textSecondary, fontSize = 11.sp)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                sign + TokenAmount.amount(row.units, token),
                color = tint,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
            row.fee?.let { fee ->
                Text(stringResource(R.string.token_fee, tokenFeeText(fee)), color = colors.textSecondary, fontSize = 11.sp)
            }
            if (txid != null) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(14.dp))
            }
        }
    }
}

// MARK: - Receive

/**
 * Receive a token, on the shared receive screen ([AddressReceiveView]; iOS `TokenReceiveSheet`).
 * Fresh Address first (owner's call, 2026-11-19: privacy from the start): a brand-new regular
 * address of yours, so the payment can't be tied to your name; or the Chatting Address, which
 * shows your .kachat name and profile. From an address's own page ([fixedHolding]) it shows that
 * address only. A fresh address goes on Manage Addresses' list once it's copied or shared.
 *
 * Presents itself (a sheet with Done); [onDismiss] once it has gone.
 */
@Composable
fun TokenReceiveSheet(
    token: WalletToken,
    chattingAddress: String,
    fixedHolding: TokenHolding? = null,
    onDismiss: () -> Unit,
    tokenViewModel: TokenViewModel = hiltViewModel(),
) {
    var useFresh by remember { mutableStateOf(true) }
    var fresh by remember(fixedHolding) { mutableStateOf<Pair<Int, String>?>(null) }
    LaunchedEffect(fixedHolding) {
        if (fixedHolding == null && fresh == null) fresh = tokenViewModel.freshReceiveAddress()
    }
    /** The fresh address was copied or shared: it's being revealed, so its hold isn't let go. */
    var freshHandedOut by remember { mutableStateOf(false) }
    androidx.compose.runtime.DisposableEffect(fixedHolding) {
        onDispose {
            // shown but never handed out: other screens may give it out (iOS e0ecf6ec)
            if (fixedHolding == null && !freshHandedOut) tokenViewModel.releaseFreshReceiveAddress()
        }
    }
    // found used on chain while shown: the next one instead (iOS 7d3fc478, audit 2026-12-08-2 L13)
    LaunchedEffect(fixedHolding) {
        if (fixedHolding != null) return@LaunchedEffect
        tokenViewModel.wallet.freshSlotPassedOver.collect { (purpose, index) ->
            if (freshHandedOut || purpose != com.kachat.app.services.WalletManager.FreshSlotPurpose.KUSDT_RECEIVE || index != fresh?.first) return@collect
            fresh = tokenViewModel.freshReceiveAddress()
        }
    }
    /** The fresh address handed out: revealed, so it goes on the list (and is watched) from now on. */
    val revealIfFresh: () -> Unit = {
        val picked = fresh
        if (fixedHolding == null && useFresh && picked != null && !freshHandedOut) {
            freshHandedOut = true
            tokenViewModel.viewModelScope.launch { tokenViewModel.revealFreshReceiveAddress(picked.first) }
        }
    }
    // a second on screen counts as handed out, as Kaspa's Receive: it may be photographed, never copied (iOS 7d3fc478,
    // audit 2026-12-08-2 L14)
    LaunchedEffect(useFresh, fresh?.first) {
        if (fixedHolding != null || !useFresh || fresh == null || freshHandedOut) return@LaunchedEffect
        kotlinx.coroutines.delay(1_000L)
        revealIfFresh()
    }
    val fixedLabel = fixedHolding?.let { rememberHoldingLabel(it, tokenViewModel) }
    val shownAddress = when {
        fixedHolding != null -> fixedHolding.address
        useFresh -> fresh?.second.orEmpty()
        else -> chattingAddress
    }
    val privacyNote = when {
        fixedHolding != null -> if (fixedHolding.isChatting) ReceiveNotes.chattingAddress() else ReceiveNotes.spendingAddress()
        useFresh -> ReceiveNotes.freshAddress()
        else -> ReceiveNotes.chattingAddress()
    }
    val notes = listOf(
        ReceiveNote(ReceiveNote.Kind.ALLOWED, stringResource(R.string.token_receive_only, token.symbol)),
        ReceiveNote(ReceiveNote.Kind.WARNING, stringResource(R.string.token_receive_no_usdt_warning)),
    )
    IosFullSheet(onDismissed = onDismiss, swipeToDismiss = true, qrScreen = true) { close ->
        AddressReceivePage(dismiss = QrPageDismiss.DONE, onDismiss = close) {
            AddressReceiveView(
                title = stringResource(R.string.token_receive_title, token.symbol),
                address = shownAddress,
                addressLabel = fixedLabel,
                privacyNote = privacyNote,
                notes = notes,
                // A fresh address handed out goes on the list (and is watched) from now on.
                onHandedOut = revealIfFresh,
                icon = { TokenIcon(token, size = 34.dp) },
                choices = {
                    if (fixedHolding == null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            SelectablePill(stringResource(R.string.pr_fresh_address), selected = useFresh, modifier = Modifier.weight(1f)) { useFresh = true }
                            SelectablePill(com.kachat.app.services.accountString(R.string.chatting_address), selected = !useFresh, modifier = Modifier.weight(1f)) { useFresh = false }
                        }
                    }
                },
            )
        }
    }
}
