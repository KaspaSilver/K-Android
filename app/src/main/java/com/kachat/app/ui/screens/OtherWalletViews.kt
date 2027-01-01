package com.kachat.app.ui.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import com.kachat.app.R
import com.kachat.app.services.OtherWalletFunds
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.components.PanelMenu
import com.kachat.app.ui.components.PanelNotice
import com.kachat.app.ui.components.PanelPresence
import com.kachat.app.ui.components.PanelQuestion
import com.kachat.app.ui.screens.covenants.VaultActionScreen
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.rememberHaptics
import com.kachat.app.viewmodels.WaitingPeriodViewModel
import com.kachat.app.viewmodels.WalletViewModel
import kotlinx.coroutines.delay

// Kaspa another wallet left on this seed's other addresses ([OtherWalletFunds]; iOS 79dc29e8 OtherWalletViews.swift): the line on
// the import screen, the card in Manage Addresses, the question after an import, and the move's Review. It's only ever moved by hand.

/** What the words being imported hold on other addresses, asked with a passphrase; null where nobody can say. */
internal val LocalOtherWalletSearch = staticCompositionLocalOf<(suspend (String) -> OtherWalletFunds?)?> { null }

internal object OtherWalletText {
    /** "90 KAS on 3 other addresses", in a sentence of the caller's: [one] for a single address, [many] with the count too. */
    private fun sentence(context: Context, places: List<OtherWalletFunds.Place>, one: Int, many: Int): String {
        val amount = OtherWalletFunds.amount(OtherWalletFunds.sum(places))
        return if (places.size == 1) context.getString(one, amount) else context.getString(many, amount, places.size)
    }

    fun importing(context: Context, funds: OtherWalletFunds) = sentence(context, funds.movable, R.string.s561_import_one, R.string.s561_import_many)

    fun found(context: Context, funds: OtherWalletFunds) = sentence(context, funds.movable, R.string.s561_found_one, R.string.s561_found_many)

    fun ecdsa(context: Context, funds: OtherWalletFunds): String =
        context.getString(R.string.s561_ecdsa, OtherWalletFunds.amount(OtherWalletFunds.sum(funds.ecdsa)))
}

/** Under what an import opens: what else these words hold, and an ECDSA wallet's Kaspa, which K can't move. */
@Composable
internal fun OtherWalletImportNote(funds: OtherWalletFunds) {
    val context = LocalContext.current
    val colors = LocalAppColors.current
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (funds.movable.isNotEmpty()) ImportNoteLine(OtherWalletText.importing(context, funds), com.kachat.app.ui.theme.IosSymbols.TrayAndArrowDownFill, KaspaTeal)
        if (funds.ecdsa.isNotEmpty()) ImportNoteLine(OtherWalletText.ecdsa(context, funds), Icons.Filled.Warning, colors.warning)
    }
}

@Composable
private fun ImportNoteLine(text: String, icon: ImageVector, color: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
        Text(text, color = LocalAppColors.current.textPrimary, fontSize = 12.sp, modifier = Modifier.weight(1f))
    }
}

/** Manage Addresses, under Total Balance, while there's Kaspa to bring in. */
@Composable
internal fun OtherWalletCard(funds: OtherWalletFunds, onMove: () -> Unit) {
    val context = LocalContext.current
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .balanceCardBackground()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.s561_title), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        if (funds.movable.isNotEmpty()) {
            Text(OtherWalletText.found(context, funds), color = colors.textSecondary, fontSize = 15.sp)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CircleShape)
                    .background(KaspaTeal)
                    .clickable(role = Role.Button) {
                        haptic(IosHaptic.IMPACT_LIGHT)
                        onMove()
                    }
                    .padding(vertical = 11.dp),
            ) {
                Text(stringResource(R.string.s561_move), color = Color.Black, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (funds.ecdsa.isNotEmpty()) Text(OtherWalletText.ecdsa(context, funds), color = colors.textSecondary, fontSize = 15.sp)
    }
}

/** The move: its Review, then its transactions, as any vault action's. Only Cancel or the end closes it. */
@Composable
internal fun OtherWalletMoveSheet(viewModel: WalletViewModel, onDone: () -> Unit = {}, onDismissed: () -> Unit) {
    val vaults: WaitingPeriodViewModel = hiltViewModel()
    val explorer by viewModel.kaspaExplorer.collectAsState()
    IosFullSheet(onDismissed = onDismissed, swipeToDismiss = false) { close ->
        VaultActionScreen(vaults.manager, explorer, make = { viewModel.planOtherWalletMove() }, onCancel = close) { _, _ ->
            onDone()
            close()
        }
    }
}

/**
 * Asked after an import and on Wallet's pull down, when nothing else is on screen: move it, or leave it for Manage Addresses (iOS
 * `OtherWalletPresenter`). [screenIsFree]: nothing over the tabs, read live. [currentRoute]: a route elsewhere closes the move.
 */
@Composable
internal fun OtherWalletHost(viewModel: WalletViewModel, currentRoute: String?, screenIsFree: () -> Boolean) {
    val finder = viewModel.otherWallet
    val context = LocalContext.current
    val wanted by finder.shouldAsk.collectAsState()
    val found by finder.found.collectAsState()
    var asksToMove by remember { mutableStateOf(false) }
    var ecdsaNote by remember { mutableStateOf<String?>(null) }
    /** The page the move was opened over; null: it isn't open. */
    var moveOver by remember { mutableStateOf<String?>(null) }
    val isFree by rememberUpdatedState(screenIsFree)
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle

    // nowhere to move it on a chat-only account: asked once the words are another kind (iOS 5.7)
    LaunchedEffect(Unit) { if (!com.kachat.app.services.ChatOnly.isOn) finder.resumeOwedLook() }
    LaunchedEffect(wanted) {
        while (!com.kachat.app.services.ChatOnly.isOn && finder.shouldAsk.value) {
            val funds = finder.found.value
            if (funds != null && !BackupReminder.isAsking && !asksToMove && ecdsaNote == null &&
                moveOver == null && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && !PanelPresence.isAnyUp && isFree()
            ) {
                if (funds.movable.isEmpty()) {
                    ecdsaNote = OtherWalletText.ecdsa(context, funds)
                    finder.asked()
                    break
                }
                // refused when another panel came first: it's put away, and the next look asks again
                asksToMove = true
            }
            delay(1_000L)
        }
    }
    LaunchedEffect(currentRoute) { if (moveOver != null && currentRoute != null && moveOver != currentRoute) moveOver = null }

    if (asksToMove) {
        PanelQuestion(
            question = PanelMenu.Question(stringResource(R.string.s561_title), found?.let { OtherWalletText.found(context, it) }.orEmpty()),
            choices = listOf(
                FloatingActionItem(stringResource(R.string.s561_move), com.kachat.app.ui.theme.IosSymbols.TrayAndArrowDown) {
                    finder.asked()
                    moveOver = currentRoute.orEmpty()
                },
                FloatingActionItem(
                    stringResource(R.string.not_now), Icons.Filled.Close, hint = stringResource(R.string.s561_stays_hint), showsHint = true,
                ) { finder.asked() },
            ),
            onDone = { asksToMove = false },
        )
    }
    PanelNotice(stringResource(R.string.s561_title), ecdsaNote) { ecdsaNote = null }
    if (moveOver != null) OtherWalletMoveSheet(viewModel) { moveOver = null }
}
