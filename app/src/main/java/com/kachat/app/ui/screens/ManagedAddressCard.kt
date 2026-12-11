package com.kachat.app.ui.screens

import android.content.Context
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.components.PanelMenu
import com.kachat.app.ui.components.PanelMenuDots
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.ui.theme.mirrorInRtl
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.rememberHaptics

/** Manage Addresses' Used / Unused / Checking (iOS 824a30bb `ManagedAddressCard.UsedState`). */
enum class ManagedAddressUsed { USED, UNUSED, CHECKING }

/** Whether an address keeps its key hidden from a future quantum computer (iOS 824a30bb
 *  `QuantumProtection`). */
enum class QuantumProtection {
    /** A quantum-resistant address that has never spent. */
    PROTECTED,
    /** A regular address, or a quantum one whose key a spend revealed. */
    NOT_PROTECTED,
    /** A quantum address whose key a spend revealed, with funds on it again. */
    REVEALED_WITH_FUNDS;

    companion object {
        /**
         * The quantum (KIP-22) state of an address, spelled out on its card (iOS 824a30bb
         * `quantumState(for:)`): protected only for a quantum-resistant address whose key has never
         * been on chain; any regular address, or a quantum one that SPENT once (its key public
         * forever), is not protected, and that one is orange while funds sit on it again.
         */
        fun of(isQuantum: Boolean, spent: Boolean, balanceSompi: Long): QuantumProtection = when {
            !isQuantum -> NOT_PROTECTED
            !spent -> PROTECTED
            balanceSompi > 0L -> REVEALED_WITH_FUNDS
            else -> NOT_PROTECTED
        }
    }
}

/** The balance card's teal gradient (iOS 824a30bb `BalanceCardBackground`), also behind each
 *  address card on Manage Addresses and Manage kUSDT. */
fun Modifier.balanceCardBackground(cornerRadius: Dp = 22.dp): Modifier {
    val shape = RoundedCornerShape(cornerRadius)
    return this
        .clip(shape)
        .background(Brush.linearGradient(listOf(KaspaTeal.copy(alpha = 0.32f), KaspaTeal.copy(alpha = 0.08f))))
        .border(0.8.dp, KaspaTeal.copy(alpha = 0.35f), shape)
}

/**
 * "Quantum Protected" / "Not Quantum Protected", spelled out on an address card in place of the
 * shield icon (iOS 824a30bb `QuantumProtectionTag`): green when protected, orange when a revealed
 * key has funds on it again, gray otherwise.
 */
@Composable
fun QuantumProtectionTag(
    state: QuantumProtection,
    /** Below 1, the text shrinks to fit the width it's given, down to this (iOS b2d6775c: beside a
     *  card's name it shrinks rather than cutting the name). */
    minScale: Float = 1f,
) {
    val colors = LocalAppColors.current
    val protected = state == QuantumProtection.PROTECTED
    val color = when (state) {
        QuantumProtection.PROTECTED -> colors.success
        QuantumProtection.REVEALED_WITH_FUNDS -> colors.warning
        QuantumProtection.NOT_PROTECTED -> colors.textSecondary
    }
    val text = stringResource(if (protected) R.string.addrcard_quantum_protected else R.string.addrcard_not_quantum_protected)
    val modifier = Modifier
        .background(color.copy(alpha = 0.15f), RoundedCornerShape(50))
        .padding(horizontal = 8.dp, vertical = 3.dp)
    if (minScale < 1f) {
        KachatFitText(text, color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, minScale = minScale, modifier = modifier)
    } else {
        Text(
            text,
            color = color,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            modifier = modifier,
        )
    }
}

/**
 * Whether an address's receives ring (iOS b2d6775c `ReceiveNotifyTag`, owner 2026-11-28): a bell and
 * "Notifies" in the accent when they do, a slashed bell and "Silent" in gray when they don't (its own
 * switch in the card's ⋮, the spending switch, or notifications off).
 */
@Composable
fun ReceiveNotifyTag(on: Boolean) {
    val colors = LocalAppColors.current
    val color = if (on) KaspaTeal else colors.textSecondary
    val label = stringResource(if (on) R.string.b2d_addr_receive_notify_on else R.string.b2d_addr_receive_notify_off)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .background(color.copy(alpha = 0.15f), RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 3.dp)
            .clearAndSetSemantics { contentDescription = label },
    ) {
        Icon(
            if (on) Icons.Filled.Notifications else Icons.Filled.NotificationsOff,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(11.dp),
        )
        Text(
            stringResource(if (on) R.string.b2d_addr_notifies else R.string.b2d_addr_silent),
            color = color,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/**
 * A card's name with what sits beside it (its accessory, then the quantum tag), the name first
 * (iOS b2d6775c `.layoutPriority(1)`): with the ⋮ on the Chatting Address too, the tag shrinks
 * (down to [TAG_MIN_SCALE]) instead of cutting the name to "Chatting Add…". The name is cut only
 * when it wouldn't fit beside the tag at its smallest.
 */
@Composable
private fun NameFirstRow(
    spacing: Dp,
    name: @Composable () -> Unit,
    accessory: @Composable () -> Unit,
    tag: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Layout(
        modifier = modifier,
        content = {
            Box { name() }
            Box { accessory() }
            if (tag != null) Box { tag() }
        },
    ) { measurables, constraints ->
        val gap = spacing.roundToPx()
        val avail = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE / 2
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val accessoryPlaceable = measurables[1].measure(loose.copy(maxWidth = avail))
        val tagMeasurable = measurables.getOrNull(2)
        // The tag's full-size width and its width at its floor (text at TAG_MIN_SCALE plus its
        // unscaled padding), both steady: KachatFitText reports them from the full-size text
        // whatever size it's drawn at, so shrinking it no longer lowers them frame by frame
        // until the tag is cut (audit 2026-11-29 U2).
        val tagIdeal = tagMeasurable?.maxIntrinsicWidth(constraints.maxHeight) ?: 0
        val tagMin = tagMeasurable?.minIntrinsicWidth(constraints.maxHeight)?.coerceAtMost(tagIdeal) ?: 0
        val accessoryGap = if (accessoryPlaceable.width > 0) gap else 0
        val tagGap = if (tagMeasurable != null) gap else 0
        val nameMax = (avail - accessoryPlaceable.width - accessoryGap - tagMin - tagGap).coerceAtLeast(0)
        val namePlaceable = measurables[0].measure(loose.copy(maxWidth = nameMax))
        val tagPlaceable = tagMeasurable?.let {
            val room = (avail - namePlaceable.width - accessoryPlaceable.width - accessoryGap - tagGap).coerceAtLeast(0)
            it.measure(loose.copy(maxWidth = minOf(tagIdeal, room)))
        }
        val width = namePlaceable.width + accessoryGap + accessoryPlaceable.width +
            (tagPlaceable?.let { tagGap + it.width } ?: 0)
        val height = maxOf(namePlaceable.height, accessoryPlaceable.height, tagPlaceable?.height ?: 0)
        layout(width.coerceAtMost(avail), height) {
            var x = 0
            namePlaceable.placeRelative(x, (height - namePlaceable.height) / 2)
            x += namePlaceable.width + accessoryGap
            accessoryPlaceable.placeRelative(x, (height - accessoryPlaceable.height) / 2)
            x += accessoryPlaceable.width
            tagPlaceable?.let { p ->
                x += tagGap
                p.placeRelative(x, (height - p.height) / 2)
            }
        }
    }
}

/** How small the quantum tag beside a card's name may get (iOS b2d6775c `.minimumScaleFactor(0.6)`). */
private const val TAG_MIN_SCALE = 0.6f

/**
 * A card's in-place rename (iOS b49a021d `InlineRename`, owner 2026-11-27: no pop-up): the name it
 * has now ([current], "" for the default), the default shown while the field is empty
 * ([placeholder]), and where the name is saved when the rename ends ([onChange], once, not per
 * keystroke: iOS d88891ea, audit 2026-11-27 L20; an empty name goes back to the default).
 */
class InlineRename(
    val current: String,
    val placeholder: String,
    val onChange: (String) -> Unit,
)

/** The save rules behind [InlineRename] (iOS b49a021d), kept pure for tests. */
object InlineRenameRules {
    /** An address's label as saved from what's typed: trimmed, and null (the default name,
     *  "Address #n") when nothing is left. */
    fun addressLabel(typed: String): String? = typed.trim().ifEmpty { null }

    /** A Cold Storage account's name as saved from what's typed: trimmed; an empty name keeps the
     *  old one (iOS `ColdStorageManager.renameAccount`). */
    fun accountName(typed: String, old: String): String = typed.trim().ifEmpty { old }

    /** The text the field starts with for a kUSDT card: the name it was given, or empty when it
     *  has the default ([defaultTitle], "Address #n" as the card shows it). Only the default
     *  itself: a saved name like "Address #5 savings" is the person's own (iOS d88891ea, audit
     *  2026-11-27 L14). */
    fun kusdtStartingText(label: String, defaultTitle: String): String = if (label == defaultTitle) "" else label

    /** The rename ended: whether what's typed is saved (iOS d88891ea `finishRename`: only a
     *  change from the name it had). */
    fun shouldSave(draft: String, current: String): Boolean = draft != current

    /** A Cold Storage account's rename ended: the name to save, or null to keep the one it has
     *  (empty, or unchanged). Saved once here, not per keystroke, which left a cleared name as its
     *  first letter (iOS d88891ea, audit 2026-11-27 M6). */
    fun accountNameToSave(draft: String, current: String): String? =
        draft.trim().takeIf { it.isNotEmpty() && it != current }
}

/** An address card's top-right button (iOS e36493c5 `ManagedAddressMore`). */
sealed interface ManagedAddressMore {
    /** The dots: the address's other actions, in the app's panel beside them (owner, 2026-12-03), which the
     *  screen draws with [com.kachat.app.ui.components.PanelMenuOverlay]. */
    class Menu(val menu: PanelMenu, val items: () -> List<FloatingActionItem>) : ManagedAddressMore

    /** Hides the address at once: Cold Storage, where Hide is the only other action (owner, 2026-11-27). */
    class Hide(val onHide: () -> Unit) : ManagedAddressMore
}

/**
 * One address on Manage Addresses (iOS 824a30bb `ManagedAddressCard`, owner 2026-11-26): drawn like
 * the Total Balance card, with its [name], balance ([amount], large), worth in your currency
 * ([detail]) and Used / Unused, then Copy, Send, Receive and Rename, and "Tap to View History" (the
 * whole card opens the address's page, [onOpen], where the full address shows). The address itself
 * isn't on the card. Manage kUSDT and Cold Storage draw their addresses with it too.
 *
 * [quantum] null leaves the tag off (kUSDT: it only ever lives on regular addresses). [rename] is
 * in place (iOS b49a021d, owner 2026-11-27): Rename turns the name into a text field with the
 * keyboard up, the quantum tag steps aside and the button reads Done; the name is saved when the
 * rename ends (Done, return, the keyboard going away). Null for the Chatting Address, which keeps its name. [more] is
 * the top-right button, null for none. Send is off when [canSend] is false (nothing to send).
 */
@Composable
fun ManagedAddressCard(
    name: String,
    amount: String,
    canSend: Boolean,
    used: ManagedAddressUsed,
    ownsUsername: Boolean,
    quantum: QuantumProtection?,
    onCopy: () -> Unit,
    onSend: () -> Unit,
    onReceive: () -> Unit,
    rename: InlineRename?,
    more: ManagedAddressMore?,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    /** Whether a receive here rings (iOS b2d6775c, owner 2026-11-28): the Notifies / Silent tag
     *  beside Used / Unused. Null leaves the tag off. */
    notifies: Boolean? = null,
    nameAccessory: @Composable RowScope.() -> Unit = {},
    detail: @Composable ColumnScope.() -> Unit = {},
) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val focusManager = LocalFocusManager.current
    var isRenaming by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    val renamingNow = isRenaming && rename != null
    val latestRename by rememberUpdatedState(rename)
    // The rename ends (Done, return, the keyboard going away): the name typed is saved once,
    // here, not on every keystroke, which re-saved and redrew the list each time (iOS d88891ea,
    // audit 2026-11-27 L20). The field shows it as it's typed.
    val finishRename: () -> Unit = {
        if (isRenaming) {
            isRenaming = false
            latestRename?.let { r -> if (InlineRenameRules.shouldSave(draft, r.current)) r.onChange(draft) }
        }
    }
    // scrolled away or the screen closed mid-rename: what was typed is kept
    DisposableEffect(Unit) { onDispose { finishRename() } }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .balanceCardBackground()
            .clickable(onClick = onOpen)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (renamingNow && rename != null) {
                    InlineRenameField(
                        placeholder = rename.placeholder,
                        draft = draft,
                        onDraftChange = { draft = it },
                        onEnd = finishRename,
                        modifier = Modifier.weight(1f),
                    )
                    nameAccessory()
                } else {
                    // The name, then its accessory; the quantum tag has its own line below.
                    NameFirstRow(
                        spacing = 6.dp,
                        name = {
                            Text(
                                name,
                                color = colors.textPrimary,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        accessory = { Row(verticalAlignment = Alignment.CenterVertically) { nameAccessory() } },
                        tag = null,
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
            when (more) {
                is ManagedAddressMore.Menu -> PanelMenuDots(more.menu, Modifier.cardCorner(), items = more.items)
                // iOS: an "eye.slash", secondary, in a 30 frame (iOS b49a021d).
                is ManagedAddressMore.Hide -> Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) {
                            haptic(IosHaptic.IMPACT_LIGHT)
                            more.onHide()
                        },
                ) {
                    Icon(Icons.Filled.VisibilityOff, contentDescription = stringResource(R.string.hide_address), tint = colors.textSecondary, modifier = Modifier.size(20.dp))
                }
                null -> {}
            }
        }
        // Its own line under the name, above the balance (iOS ad71d70b, owner 2026-11-30): beside
        // the name it squeezed both until neither read well.
        if (quantum != null) QuantumProtectionTag(quantum)
        KachatFitText(
            amount,
            color = colors.textPrimary,
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            minScale = 0.5f,
        )
        // Its worth in your currency, and anything else the asset needs (subheadline, secondary).
        detail()
        val (usedText, usedColor) = when (used) {
            ManagedAddressUsed.USED -> stringResource(R.string.pr_used) to colors.warning
            ManagedAddressUsed.UNUSED -> stringResource(R.string.pr_unused) to colors.success
            ManagedAddressUsed.CHECKING -> stringResource(R.string.pr_checking) to colors.textSecondary
        }
        // With whether its receives ring beside it (iOS b2d6775c, owner 2026-11-28).
        Row(
            modifier = Modifier.padding(top = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // only for an empty address: one holding a balance is plainly used (iOS 3ec67648, owner
            // 2026-12-06). Every caller's [canSend] is "it holds something".
            if (!canSend) Text(usedText, color = usedColor, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            if (notifies != null) ReceiveNotifyTag(notifies)
        }
        if (ownsUsername) {
            Box(Modifier.padding(top = 2.dp)) { ContainsDomainTag() }
        }

        Row(Modifier.fillMaxWidth().padding(top = 10.dp)) {
            AddressCardActionButton(stringResource(R.string.copy), Icons.Filled.ContentCopy, enabled = true, onClick = onCopy)
            AddressCardActionButton(stringResource(R.string.send), Icons.Filled.ArrowUpward, enabled = canSend, onClick = onSend)
            AddressCardActionButton(stringResource(R.string.receive), Icons.Filled.ArrowDownward, enabled = true, onClick = onReceive)
            if (rename != null) {
                if (renamingNow) {
                    AddressCardActionButton(stringResource(R.string.done), Icons.Filled.Check, enabled = true) {
                        focusManager.clearFocus()
                        finishRename()
                    }
                } else {
                    AddressCardActionButton(stringResource(R.string.rename), Icons.Filled.Edit, enabled = true) {
                        draft = rename.current
                        isRenaming = true
                    }
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.addrcard_tap_to_view_history), color = KaspaTeal, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(14.dp).mirrorInRtl())
        }
    }
}

/**
 * The name as a text field, in the name's own place and size, while a card is being renamed (iOS
 * b49a021d `InlineRenameField`): focused with the keyboard up as it appears, [placeholder] (the
 * default name) while empty. Return, a lost focus or the keyboard going away ends it ([onEnd]).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InlineRenameField(
    placeholder: String,
    draft: String,
    onDraftChange: (String) -> Unit,
    onEnd: () -> Unit,
    modifier: Modifier = Modifier,
    /** The name's size: a card's 17, a saved account's row 15 (iOS 1c54aa68 `.subheadline`). */
    fontSize: androidx.compose.ui.unit.TextUnit = 17.sp,
) {
    val colors = LocalAppColors.current
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    var hadFocus by remember { mutableStateOf(false) }
    // A turn later: the field doesn't exist yet on the tap that shows it.
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    // The keyboard going away (Back, a swipe) ends the rename, as on iOS.
    val imeVisible = WindowInsets.isImeVisible
    var imeWasVisible by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible) {
        if (imeVisible) {
            imeWasVisible = true
        } else if (imeWasVisible) {
            focusManager.clearFocus()
            onEnd()
        }
    }
    val shape = RoundedCornerShape(8.dp)
    BasicTextField(
        value = draft,
        onValueChange = onDraftChange,
        singleLine = true,
        textStyle = TextStyle(color = colors.textPrimary, fontSize = fontSize, fontWeight = FontWeight.SemiBold),
        cursorBrush = SolidColor(KaspaTeal),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Words,
            autoCorrect = false,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = {
            focusManager.clearFocus()
            onEnd()
        }),
        modifier = modifier
            .focusRequester(focusRequester)
            .onFocusChanged {
                if (it.isFocused) hadFocus = true else if (hadFocus) onEnd()
            },
        decorationBox = { inner ->
            Box(
                modifier = Modifier
                    .background(colors.textPrimary.copy(alpha = 0.08f), shape)
                    .border(1.dp, KaspaTeal.copy(alpha = 0.6f), shape)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                if (draft.isEmpty()) {
                    Text(placeholder, color = colors.textSecondary, fontSize = fontSize, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
                inner()
            }
        },
    )
}

/** A round button with its name under it (iOS b49a021d `AddressCardActionButton`), on Manage
 *  Addresses' cards and Cold Storage's account cards: it takes only its own taps, so the rest of
 *  the card still opens what the card leads to. */
@Composable
fun RowScope.AddressCardActionButton(title: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .weight(1f)
            .alpha(if (enabled) 1f else 0.4f)
            .clickable(enabled = enabled, role = Role.Button) {
                haptic(IosHaptic.IMPACT_LIGHT)
                onClick()
            },
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(42.dp).background(KaspaTeal.copy(alpha = 0.18f), CircleShape),
        ) {
            Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(18.dp))
        }
        KachatFitText(
            title,
            color = colors.textPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            minScale = 0.8f,
        )
    }
}

/** The amount Manage Addresses' and Cold Storage's cards show: "1,234.50000000 KAS", "-- KAS"
 *  while unknown, and "0 KAS" for an empty address, not "0.00000000 KAS" (iOS 01f71184
 *  `ManagedAddressCardAmount.kas`, release audit). */
fun managedKasAmount(sompi: Long?): String =
    "${sompi?.let { if (it == 0L) "0" else com.kachat.app.util.KaspaUnit.groupedExact(it) } ?: "--"} ${com.kachat.app.util.KaspaUnit.symbol}"

/** A card's [PanelMenuDots] at its top right: a finger's width to press, in the 30 its dots had (iOS
 *  e36493c5 `.padding(-7)`). */
fun Modifier.cardCorner(): Modifier = layout { measurable, constraints ->
    val over = 7.dp.roundToPx()
    val placeable = measurable.measure(Constraints())
    layout((placeable.width - 2 * over).coerceAtLeast(0), (placeable.height - 2 * over).coerceAtLeast(0)) {
        placeable.place(-over, -over)
    }
}

/** What the Received switch in a card's ⋮ says (iOS e36493c5 `receiveSwitchItem`), kept pure
 *  for tests. */
object ReceiveSwitchRules {
    /** The row's title: Turn Off while the address's own switch is on, else Turn On. */
    fun title(on: Boolean): Int = if (on) R.string.kpui_turn_off_notifications else R.string.kpui_turn_on_notifications

    /**
     * The row's explanation. Off keeps the address out of Profile's bell too (iOS e99cde40). When the
     * address's own switch is on but it doesn't ring ([ringsNow] false: notifications, Address
     * Activity or the spending switch off), it says the app-wide switch is why.
     */
    fun subtitle(on: Boolean, ringsNow: Boolean, isChatting: Boolean): Int = when {
        on && !ringsNow -> R.string.b2d_addr_app_wide_off
        on && isChatting -> R.string.b2d_addr_stops_chatting
        on -> R.string.b2d_addr_stops_spending
        else -> R.string.b2d_addr_notifies_you
    }
}

/**
 * Turns one address's Received notification off or on (iOS b2d6775c, owner 2026-11-28), in a Manage
 * Addresses card's ⋮ (iOS e36493c5 `receiveSwitchItem`). [on] is the address's own switch, [ringsNow]
 * whether a receive there rings now ([com.kachat.app.services.AddressActivityNotifier.ringsOnReceive]).
 * [onToggle] gets the new value.
 */
fun receiveSwitchItem(
    context: Context,
    on: Boolean,
    ringsNow: Boolean,
    isChatting: Boolean,
    onToggle: (Boolean) -> Unit,
): FloatingActionItem = FloatingActionItem(
    context.getString(ReceiveSwitchRules.title(on)),
    if (on) Icons.Filled.NotificationsOff else Icons.Filled.Notifications,
    hint = context.getString(ReceiveSwitchRules.subtitle(on, ringsNow, isChatting)),
    showsHint = true,
) { onToggle(!on) }
