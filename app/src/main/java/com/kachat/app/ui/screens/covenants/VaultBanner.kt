package com.kachat.app.ui.screens.covenants

import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.services.covenants.WaitingPeriodManager
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.AppText
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.rememberHaptics
import kotlinx.coroutines.delay
import kotlin.math.min
import kotlin.math.roundToInt

/** iOS's orange (`Color.orange`), the hold's colour on its banner. */
private val HoldOrange = Color(0xFFFF9500)

/**
 * While Kaspa is on hold to send from a Timed Vault (owner, 2026-12-14; iOS 0c5a227d `VaultHoldDropBanner`): a banner drops in
 * from the top, as a notification does, over whatever tab is up, when K opens or a new hold starts. Swiped up it goes until K
 * next opens; tapped, it opens Timed Vaults ([VaultRoutes.vaults]). The dock's Wallet dot stays the whole time. Laid over the
 * whole app, at the top ([isForeground]: K is in front, its look over again each time it comes back).
 */
@Composable
fun VaultHoldDropBanner(manager: WaitingPeriodManager, isForeground: Boolean) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val holds by manager.holdsFlow.collectAsState()
    val isListShown by manager.isListShown.collectAsState()
    val waiting = remember(holds) { WaitingPeriodManager.waiting(holds) }
    val waitingIds = remember(waiting) { waiting.map { it.txId }.toSet() }
    /** The holds it was swiped away for: a new one brings it back. */
    var dismissedFor by remember { mutableStateOf<Set<String>>(emptySet()) }
    var shown by remember { mutableStateOf(false) }
    var drag by remember { mutableFloatStateOf(0f) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    fun dismiss() {
        dismissedFor = waitingIds
        shown = false
        drag = 0f
    }

    // K opened again: swiped away until now, it comes back while anything is still on hold
    LaunchedEffect(isForeground) { if (isForeground) dismissedFor = emptySet() }
    // seen there: it doesn't drop in again on the way out
    LaunchedEffect(isListShown) { if (isListShown) dismiss() }
    LaunchedEffect(waitingIds, dismissedFor, isForeground, isListShown) {
        if (isListShown) dismissedFor = waitingIds
        if (waitingIds.isEmpty()) {
            shown = false
            return@LaunchedEffect
        }
        if (shown || !isForeground || dismissedFor.containsAll(waitingIds)) return@LaunchedEffect
        // a moment after the screen settles, as a notification arrives
        delay(900L)
        drag = 0f
        shown = true
        haptic(IosHaptic.IMPACT_LIGHT)
    }
    LaunchedEffect(shown) {
        while (shown) {
            now = System.currentTimeMillis()
            delay(30_000L)
        }
    }
    val first = waiting.firstOrNull()
    AnimatedVisibility(
        visible = shown && !isListShown && first != null,
        enter = slideInVertically { -it } + fadeIn(),
        exit = slideOutVertically { -it } + fadeOut(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        val hold = first ?: return@AnimatedVisibility
        val total = waiting.fold(0L) { s, h -> com.kachat.app.services.covenants.ContractSpend.plus(s, h.sompi) }
        val time = if (hold.leavesAt <= now) {
            if (hold.letsThroughBySelf) vs(R.string.vault56_banner_ready, "Ready to leave the next time K is open.")
            else if (hold.wasStartedHere) vs(R.string.vault56_over_any_moment, "Its wait is over, so it can leave at any moment.")
            else vs(R.string.vault56_banner_not_here, "Not started on this phone")
        } else {
            val relative = DateUtils.getRelativeTimeSpanString(hold.leavesAt, now, DateUtils.MINUTE_IN_MILLIS).toString()
            // one waiting: when it sends; several: the soonest (owner, 2026-12-15)
            if (waitingIds.size > 1) vs(R.string.vault56_banner_next_sends, "Next one sends %@.", relative) else vs(R.string.vault56_banner_sends, "Sends %@.", relative)
        }
        val body = vs(R.string.vault56_banner_body, "%@ waiting to leave your Timed Vault. Tap to see it or cancel it.", WaitingPeriodText.amount(total))
        val title = vs(R.string.vault56_banner_title, "Kaspa Is on Hold to Send")
        val hint = vs(R.string.vault56_banner_hint, "Swipe up to dismiss")
        Box(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 10.dp)
                .padding(top = 4.dp)
                .offset { IntOffset(0, (min(drag * 0.25f, 12f) + min(0f, drag)).roundToInt()) }
                // the swipe first: a swipe up must never land as a tap and open Timed Vaults
                .pointerInput(waitingIds) {
                    detectVerticalDragGestures(
                        onDragEnd = { if (drag < -30f * density) dismiss() else drag = 0f },
                        onDragCancel = { drag = 0f },
                    ) { _, amount -> drag += amount }
                }
                .shadow(18.dp, RoundedCornerShape(24.dp))
                .background(colors.surface, RoundedCornerShape(24.dp))
                .border(1.dp, colors.textSecondary.copy(alpha = 0.18f), RoundedCornerShape(24.dp))
                .clickable(role = Role.Button) {
                    dismiss()
                    VaultRoutes.vaults.value = true
                }
                .semantics { contentDescription = "$title. $time. $body. $hint" }
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(38.dp).background(HoldOrange, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.HourglassEmpty, contentDescription = null, tint = Color.Black, modifier = Modifier.size(20.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    // beside each other when both fit, else one under the other, never cut off (2026-12-17)
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text(title, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(end = 6.dp))
                        Text(time, color = HoldOrange, fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.align(Alignment.CenterVertically))
                    }
                    Text(body, color = colors.textSecondary, fontSize = 13.sp, maxLines = 2)
                }
            }
        }
    }
}

/** The count Wallet's dock dot adds for Timed Vaults (iOS `AppTabBadge`: `WaitingPeriodManager.shared.waiting.count`): Kaspa on
 *  hold to send, until it leaves or is cancelled. */
@Composable
fun rememberVaultHoldCount(manager: WaitingPeriodManager): Int {
    val holds by manager.holdsFlow.collectAsState()
    return remember(holds) { WaitingPeriodManager.waiting(holds).size }
}

@Suppress("unused")
private val locale get() = AppText.locale
