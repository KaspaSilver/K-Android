package com.kachat.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.kachat.app.R
import com.kachat.app.ui.AppTab
import com.kachat.app.ui.DockLayout
import com.kachat.app.ui.theme.IosSwitch
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.rememberHaptics

/**
 * The drafts Settings > Customization > Kaspa Hub edits (iOS 09c9e601 `KaspaHubSettingsView`'s
 * `draftHidden` / `draftOrder`): nothing changes until Save. Pure.
 */
internal object HubSectionsDraft {
    /** [tab]'s switch set to [on]: off adds it to the hidden set, on takes it out. */
    fun toggled(hidden: Set<AppTab>, tab: AppTab, on: Boolean): Set<AppTab> = if (on) hidden - tab else hidden + tab

    /** [order] with the section at [from] moved to [to] (both indices in [order]). */
    fun moved(order: List<AppTab>, from: Int, to: Int): List<AppTab> {
        if (from !in order.indices || to !in order.indices || from == to) return order
        val list = order.toMutableList()
        list.add(to, list.removeAt(from))
        return list
    }

    /** Where a drag stands: the order, how far the lifted row is from its slot, and how many swaps it took. */
    data class Drag(val order: List<AppTab>, val offset: Float, val swaps: Int)

    /**
     * [tab], [offset] px from its slot in [order], swapped past every neighbour it has gone more
     * than half way over (audit 2026-11-29 U3: one drag event can pass several rows). Each swap
     * moves its slot by that neighbour's own height ([heightOf], px; null = not measured yet,
     * which stops there) plus the [divider] between them, and takes that off the offset, so the
     * lifted row stays under the finger whatever the rows' heights.
     */
    fun dragged(order: List<AppTab>, tab: AppTab, offset: Float, heightOf: (AppTab) -> Int?, divider: Int): Drag {
        var list = order
        var off = offset
        var swaps = 0
        var at = list.indexOf(tab)
        if (at < 0) return Drag(order, offset, 0)
        while (swaps < order.size) {
            if (off > 0f && at < list.lastIndex) {
                val h = heightOf(list[at + 1])?.takeIf { it > 0 } ?: break
                if (off <= h / 2f) break
                list = moved(list, at, at + 1)
                off -= h + divider
                at += 1
            } else if (off < 0f && at > 0) {
                val h = heightOf(list[at - 1])?.takeIf { it > 0 } ?: break
                if (off >= -h / 2f) break
                list = moved(list, at, at - 1)
                off += h + divider
                at -= 1
            } else {
                break
            }
            swaps += 1
        }
        return Drag(list, off, swaps)
    }
}

/**
 * Settings > Customization > Kaspa Hub (iOS 09c9e601 `KaspaHubSettingsView`, owner 2026-11-28): a
 * switch per section, in the menu's order; hold a row and drag to reorder. Off, it leaves the
 * menu; one left on, Kaspa Hub opens it with no menu; none, Kaspa Hub leaves the dock. Posts off
 * turns the feature off, its notifications too ([com.kachat.app.ui.KaPostsFeature]). Nothing
 * changes (the dock included) until Save, top right, which applies all and closes the page; Back
 * leaves without saving.
 */
@Composable
fun KaspaHubSettingsScreen(onBack: () -> Unit) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val savedHidden by DockLayout.hidden.collectAsState()
    val savedOrder = rememberOrderedHub()
    var draftHiddenKeys by rememberSaveable { mutableStateOf<List<String>?>(null) }
    var draftOrderKeys by rememberSaveable { mutableStateOf<List<String>?>(null) }
    val draftHidden = draftHiddenKeys?.mapNotNull { AppTab.fromKey(it) }?.toSet()
    val draftOrder = draftOrderKeys?.mapNotNull { AppTab.fromKey(it) }
    val sections = draftOrder ?: savedOrder
    val hidden = draftHidden ?: savedHidden
    val context = androidx.compose.ui.platform.LocalContext.current
    // Save would turn Posts off with posts still scheduled: how many, asked first (iOS 46bde0ad,
    // audit 2026-12-01-2 M6).
    var scheduledToCancel by remember { mutableStateOf<Int?>(null) }
    val save = {
        draftOrder?.let { DockLayout.setHubOrder(it) }
        draftHidden?.let { DockLayout.setHidden(it) }
        haptic(IosHaptic.SUCCESS)
        onBack()
    }

    SettingsFormPage(
        title = stringResource(R.string.shell_kaspa_hub),
        onBack = onBack,
        trailing = {
            SheetBarButton(
                stringResource(R.string.save),
                emphasized = true,
                onClick = {
                    // Turning Posts off cancels this account's scheduled posts (their words go to
                    // Drafts): asked first. Other saved accounts' are cancelled when they next
                    // sign in (iOS 46bde0ad, audit 2026-12-01-2 M6).
                    val turnsPostsOff = draftHidden?.let { AppTab.KAPOSTS in it && AppTab.KAPOSTS !in savedHidden } == true
                    val count = if (turnsPostsOff) {
                        runCatching {
                            dagger.hilt.android.EntryPointAccessors
                                .fromApplication(context.applicationContext, com.kachat.app.services.KaPostsScheduledStoreDeps::class.java)
                                .kaPostsScheduledStore()
                                .scheduledCountForCurrentAccount()
                        }.getOrDefault(0)
                    } else 0
                    if (count > 0) scheduledToCancel = count else save()
                },
            )
        },
    ) {
        scheduledToCancel?.let { count ->
            com.kachat.app.ui.theme.IosAlertDialog(
                onDismissRequest = { scheduledToCancel = null },
                title = { Text(stringResource(R.string.posts46_turn_off_title)) },
                text = {
                    Text(
                        if (count == 1) stringResource(R.string.posts46_turn_off_one)
                        else stringResource(R.string.posts46_turn_off_many, count)
                    )
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        scheduledToCancel = null
                        save()
                    }) {
                        Text(stringResource(R.string.posts46_turn_off_button), color = colors.danger)
                    }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { scheduledToCancel = null }) {
                        Text(stringResource(R.string.cancel))
                    }
                },
            )
        }
        SettingsFormSection(
            title = stringResource(R.string.hub09c_reorder_header),
            footer = stringResource(R.string.hub09c_sections_footer),
        ) {
            // The row being dragged and how far from its slot, in px (hold and drag to reorder).
            var dragging by remember { mutableStateOf<AppTab?>(null) }
            var dragOffset by remember { mutableFloatStateOf(0f) }
            // Each row's own height, px: rows wrap to different heights at large text sizes.
            val rowHeights = remember { mutableStateMapOf<AppTab, Int>() }
            val dividerPx = with(LocalDensity.current) { 0.5.dp.roundToPx() }
            val latestSections by rememberUpdatedState(sections)
            val moveUp = stringResource(R.string.fix29_hub_move_up)
            val moveDown = stringResource(R.string.fix29_hub_move_down)
            val liftedShape = RoundedCornerShape(12.dp)
            sections.forEachIndexed { index, tab ->
              // keyed, so a row moves with its section and a drag goes on across the swap
              androidx.compose.runtime.key(tab) {
                if (index > 0) SettingsDivider(inset = 56.dp)
                val isDragged = dragging == tab
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onSizeChanged { rowHeights[tab] = it.height }
                        .zIndex(if (isDragged) 1f else 0f)
                        .graphicsLayer { translationY = if (isDragged) dragOffset else 0f }
                        // lifted, an opaque cell with its shadow, as iOS lifts a Form row (U3)
                        .then(if (isDragged) Modifier.shadow(8.dp, liftedShape).background(colors.surface, liftedShape) else Modifier)
                        // TalkBack can't drag: Move Up / Move Down, as VoiceOver offers on iOS's Form
                        .semantics(mergeDescendants = true) {
                            customActions = listOfNotNull(
                                if (index > 0) CustomAccessibilityAction(moveUp) {
                                    draftOrderKeys = HubSectionsDraft.moved(sections, index, index - 1).map { it.key }
                                    true
                                } else null,
                                if (index < sections.lastIndex) CustomAccessibilityAction(moveDown) {
                                    draftOrderKeys = HubSectionsDraft.moved(sections, index, index + 1).map { it.key }
                                    true
                                } else null,
                            )
                        }
                        .pointerInput(tab) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    haptic(IosHaptic.IMPACT_LIGHT)
                                    dragging = tab
                                    dragOffset = 0f
                                },
                                onDragEnd = { dragging = null; dragOffset = 0f },
                                onDragCancel = { dragging = null; dragOffset = 0f },
                                onDrag = { change, amount ->
                                    change.consume()
                                    // past half a neighbour: it takes that neighbour's place, as
                                    // many as the finger has passed
                                    val step = HubSectionsDraft.dragged(
                                        latestSections, tab, dragOffset + amount.y, { rowHeights[it] }, dividerPx,
                                    )
                                    dragOffset = step.offset
                                    if (step.swaps > 0) {
                                        draftOrderKeys = step.order.map { it.key }
                                        haptic(IosHaptic.SELECTION)
                                    }
                                },
                            )
                        }
                        .heightIn(min = 52.dp)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // hold and drag to reorder (owner, 2026-11-28)
                    Icon(Icons.Default.DragHandle, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { AppTabIcon(tab, 20.dp) }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        stringResource(tab.labelRes),
                        color = colors.textPrimary,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Normal,
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                    )
                    IosSwitch(
                        checked = tab !in hidden,
                        onCheckedChange = { on ->
                            draftHiddenKeys = HubSectionsDraft.toggled(hidden, tab, on).map { it.key }.sorted()
                        },
                    )
                }
              }
            }
        }
    }
}

/**
 * Settings > Customization's Kaspa Hub row (iOS 09c9e601): the Kaspa logo, as on the dock, then
 * "Kaspa Hub" and the chevron; it opens [KaspaHubSettingsScreen].
 */
@Composable
fun KaspaHubSettingsRow(onClick: () -> Unit) {
    val colors = LocalAppColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { AppTabIcon(AppTab.HUB, 22.dp) }
        Spacer(Modifier.width(16.dp))
        Text(stringResource(R.string.shell_kaspa_hub), color = colors.textPrimary, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        IosDisclosureChevron()
    }
}
