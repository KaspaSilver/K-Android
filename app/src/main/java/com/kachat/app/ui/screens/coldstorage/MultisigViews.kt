package com.kachat.app.ui.screens.coldstorage

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.kachat.app.R
import com.kachat.app.services.MultisigManager
import com.kachat.app.services.MultisigWallet
import com.kachat.app.ui.components.PanelMenu
import com.kachat.app.ui.components.PanelNotice
import com.kachat.app.ui.screens.AddressCardActionButton
import com.kachat.app.ui.screens.InlineRenameField
import com.kachat.app.ui.screens.IosFullSheet
import com.kachat.app.ui.screens.KachatFitText
import com.kachat.app.ui.screens.SheetBarButton
import com.kachat.app.ui.screens.SheetNavBar
import com.kachat.app.ui.screens.balanceCardBackground
import com.kachat.app.ui.screens.kaspaFiatText
import com.kachat.app.ui.screens.managedKasAmount
import com.kachat.app.ui.screens.sendKaspaGlass
import com.kachat.app.ui.theme.IosSwitch
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.ui.theme.mirrorInRtl
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.MultisigGroup
import com.kachat.app.util.MultisigText
import com.kachat.app.util.QrFrameChunker
import com.kachat.app.util.rememberHaptics
import com.kachat.app.viewmodels.MultisigViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// KasSigner multisig in Cold Storage (owner, 2026-12-03, iOS e36493c5 `MultisigViews.swift`): a wallet that
// moves only when M of its N KasSigners sign. K holds the group's public keys, shows its addresses, builds a
// spend and collects the signatures one KasSigner, or one seed on it, at a time. Signers somewhere else copy
// and paste (`MultisigText`). Making or adding one is in MultisigSetup.kt, the wallet's own
// screen in MultisigWalletScreen.kt, sending and collecting signatures in MultisigSend.kt.

// MARK: - Its card on the Cold Storage list

/** One multisig wallet on the Cold Storage list, laid out as [ColdStorageAccountCard]. */
@Composable
internal fun MultisigWalletCard(
    wallet: MultisigWallet,
    sompi: Long?,
    /** Its spends waiting for signatures. */
    waiting: Int,
    onOpen: () -> Unit,
    onShowKeys: () -> Unit,
    onToggleAlerts: () -> Unit,
    onRename: (String) -> Unit,
    /** The trash asks in this panel, then removes (iOS e36493c5). */
    removeMenu: PanelMenu,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAppColors.current
    val focusManager = LocalFocusManager.current
    var isRenaming by remember(wallet.id) { mutableStateOf(false) }
    var draft by remember(wallet.id) { mutableStateOf("") }
    val latestOnRename by rememberUpdatedState(onRename)
    // saved once, when the rename ends; an empty name keeps the one it had
    val finishRename: () -> Unit = {
        if (isRenaming) {
            isRenaming = false
            draft.trim().takeIf { it.isNotEmpty() }?.let { latestOnRename(it) }
        }
    }
    DisposableEffect(wallet.id) { onDispose { finishRename() } }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .balanceCardBackground()
            .clickable(onClick = onOpen)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Filled.Groups, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(18.dp))
            if (isRenaming) {
                InlineRenameField(
                    placeholder = wallet.label,
                    draft = draft,
                    onDraftChange = { draft = it },
                    onEnd = finishRename,
                    modifier = Modifier.weight(1f),
                )
                MultisigPolicyTag(wallet.group)
            } else {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        wallet.label,
                        color = colors.textPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    MultisigPolicyTag(wallet.group)
                }
            }
            ColdStorageRemoveButton(
                removeMenu, title = stringResource(R.string.mview345_remove_title), note = stringResource(R.string.mview345_remove_message),
                onRemove = onRemove,
            )
        }
        KachatFitText(managedKasAmount(sompi), color = colors.textPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold, minScale = 0.5f)
        if (sompi != null) {
            kaspaFiatText(sompi)?.let { Text(it, color = colors.textSecondary, fontSize = 15.sp) }
        }
        if (waiting > 0) {
            Row(
                modifier = Modifier.padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(Icons.Filled.Draw, contentDescription = null, tint = colors.warning, modifier = Modifier.size(14.dp))
                Text(stringResource(R.string.mview345_waiting_for_signatures), color = colors.warning, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        Row(Modifier.fillMaxWidth().padding(top = 10.dp)) {
            AddressCardActionButton(stringResource(R.string.mview345_keys), Icons.Filled.Key, onClick = onShowKeys)
            if (isRenaming) {
                AddressCardActionButton(stringResource(R.string.done), Icons.Filled.Check) {
                    focusManager.clearFocus()
                    finishRename()
                }
            } else {
                AddressCardActionButton(stringResource(R.string.rename), Icons.Filled.Edit) {
                    draft = wallet.label
                    isRenaming = true
                }
            }
            AddressCardActionButton(
                stringResource(if (wallet.notifyOnReceive) R.string.cold_alerts_on else R.string.cold_alerts_off),
                if (wallet.notifyOnReceive) Icons.Filled.Notifications else Icons.Filled.NotificationsOff,
                onClick = onToggleAlerts,
            )
        }

        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.mview345_tap_to_open), color = KaspaTeal, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(14.dp).mirrorInRtl())
        }
    }
}

/** "2 of 3" */
@Composable
fun MultisigPolicyTag(group: MultisigGroup) {
    Text(
        group.title,
        color = KaspaTeal,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier
            .clip(CircleShape)
            .background(KaspaTeal.copy(alpha = 0.18f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

// MARK: - Pieces the multisig screens share

/** A full-width capsule button: filled with the accent, or tinted with it ([filled] false). */
@Composable
internal fun MultisigWideButton(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    filled: Boolean = true,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val haptic = rememberHaptics()
    val content = if (filled) Color.Black else KaspaTeal
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .background(if (filled) KaspaTeal else KaspaTeal.copy(alpha = 0.18f))
            .clickable(enabled = enabled, role = Role.Button) {
                haptic(IosHaptic.IMPACT_LIGHT)
                onClick()
            }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
    ) {
        Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(18.dp))
        KachatFitText(title, color = content, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
    }
}

/** Half an hour: long enough to paste it in a chat or a note. It shows every address to whatever reads the
 *  clipboard later (iOS 7d1617b9, audit 2026-12-04 L13). */
private const val COPIED_FOR_MS = 1_800_000L

/** Copies a piece of multisig as text ([MultisigText]), to paste in any chat or note. */
@Composable
internal fun MultisigCopyButton(title: String, text: String, modifier: Modifier = Modifier, filled: Boolean = false) {
    val context = LocalContext.current
    val haptic = rememberHaptics()
    var copied by remember { mutableStateOf<String?>(null) }
    val isCopied = copied == text
    MultisigWideButton(
        if (isCopied) stringResource(R.string.ab_copied) else title,
        if (isCopied) Icons.Filled.Check else Icons.Filled.ContentCopy,
        modifier,
        filled = filled,
    ) {
        com.kachat.app.util.copyPrivateKeyWithAutoWipe(context, text, label = "multisig", wipeAfterMs = COPIED_FOR_MS)
        haptic(IosHaptic.SUCCESS)
        copied = text
    }
}

/** "1 … 2 … 3 …": what to do, in order (iOS `MultisigSteps`). */
@Composable
internal fun MultisigSteps(vararg steps: String) {
    Column(
        modifier = Modifier.fillMaxWidth().sendKaspaGlass(18.dp).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        steps.forEachIndexed { index, step ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.semantics(mergeDescendants = true) {},
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(26.dp).clip(CircleShape).background(KaspaTeal)) {
                    Text("${index + 1}", color = Color.Black, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
                Text(step, color = LocalAppColors.current.textPrimary, fontSize = 15.sp, modifier = Modifier.weight(1f).padding(top = 3.dp))
            }
        }
    }
}

/** A line of small print with its icon. */
@Composable
internal fun MultisigNote(
    text: String,
    icon: ImageVector = Icons.Filled.Info,
    modifier: Modifier = Modifier,
    iconColor: Color = LocalAppColors.current.textSecondary,
    textColor: Color = LocalAppColors.current.textSecondary,
    fontWeight: FontWeight = FontWeight.Normal,
) {
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, contentDescription = null, tint = iconColor, modifier = Modifier.padding(top = 1.dp).size(16.dp))
        Text(text, color = textColor, fontSize = 13.sp, fontWeight = fontWeight, modifier = Modifier.weight(1f))
    }
}

/** One line of text with no frame of its own: [placeholder] while empty. */
@Composable
internal fun MultisigTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    fontSize: androidx.compose.ui.unit.TextUnit = 17.sp,
    fontWeight: FontWeight = FontWeight.Normal,
) {
    val colors = LocalAppColors.current
    val focusManager = LocalFocusManager.current
    val style = TextStyle(color = colors.textPrimary, fontSize = fontSize, fontWeight = fontWeight)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = style,
        cursorBrush = SolidColor(KaspaTeal),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        modifier = modifier,
        decorationBox = { inner ->
            Box {
                if (value.isEmpty()) {
                    Text(placeholder, color = colors.textSecondary, fontSize = fontSize, fontWeight = fontWeight, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                inner()
            }
        },
    )
}

/** "Couldn't Use That": a scan, a paste or a reply K won't take, with why. Nothing while [problem] is null. */
@Composable
internal fun MultisigProblemNotice(problem: String?, onDone: () -> Unit) =
    PanelNotice(stringResource(R.string.mview345_couldnt_use), problem, onDone)

// MARK: - Keys: the descriptor and who is who

/**
 * A wallet's keys (iOS `MultisigKeysView`): its descriptor as KasSigner's code and to copy, and what each
 * key is called here. Names are saved when the screen closes or before anything else changes the wallet.
 */
@Composable
fun MultisigKeysView(walletId: String, onDismiss: () -> Unit) {
    val viewModel = hiltViewModel<MultisigViewModel>()
    val manager = viewModel.manager
    val wallets by manager.wallets.collectAsState()
    val wallet = wallets.firstOrNull { it.id == walletId }
    val haptic = rememberHaptics()
    /** The names as typed; none until one is edited, so nothing is saved over a name changed elsewhere. */
    var names by remember(walletId) { mutableStateOf<Map<Int, String>?>(null) }
    val saveNames: () -> Unit = {
        names?.let { typed ->
            names = null
            manager.update(walletId, watchChanged = false) { held ->
                held.copy(names = (held.names + typed).mapValues { it.value.trim() }.filterValues { it.isNotEmpty() })
            }
        }
    }
    val latestSaveNames by rememberUpdatedState(saveNames)
    DisposableEffect(walletId) { onDispose { latestSaveNames() } }

    IosFullSheet(onDismissed = onDismiss, swipeToDismiss = true, qrScreen = true) { close ->
        BackHandler(onBack = close)
        MultisigGoneEffect(viewModel, walletId, wallet, close)
        Column(Modifier.fillMaxSize()) {
            SheetNavBar(
                title = stringResource(R.string.mview345_keys),
                trailing = { SheetBarButton(stringResource(R.string.done), onClick = close, emphasized = true) },
            )
            if (wallet != null) {
                val colors = LocalAppColors.current
                val descriptor = remember(wallet.group) { wallet.group.descriptor }
                val frames = remember(descriptor) {
                    QrFrameChunker.V11.display(descriptor.toByteArray(Charsets.UTF_8), QrFrameChunker.V11.FORMAT_DESCRIPTOR)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .imePadding()
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    MultisigPolicyTag(wallet.group)
                    AnimatedQrDisplay(frames = frames, frameDelayMs = QrFrameChunker.V11.FRAME_MS, displaySize = 250.dp)
                    Text(
                        stringResource(R.string.mview345_whole_wallet_code),
                        color = colors.textSecondary,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                    )
                    MultisigCopyButton(stringResource(R.string.msigbb_copy_wallet), MultisigText.wallet(wallet.group), filled = true)
                    MultisigNote(stringResource(R.string.mview345_keep_with_words), Icons.Filled.Warning, iconColor = colors.warning)
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.mview345_signers), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.msigbb_signers_note), color = colors.textSecondary, fontSize = 13.sp)
                        Row(
                            modifier = Modifier.fillMaxWidth().sendKaspaGlass(16.dp).padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                stringResource(R.string.msigbb_all_keys_mine),
                                color = colors.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            IosSwitch(checked = wallet.isAllMine, onCheckedChange = { on ->
                                saveNames()
                                manager.update(walletId) { held -> (if (on) held.withOwn(null) else held).copy(isAllMine = on) }
                            })
                        }
                        wallet.group.kpubs.forEachIndexed { position, kpub ->
                            SignerRow(
                                wallet = wallet,
                                position = position,
                                kpub = kpub,
                                // what it's called with no name typed
                                shownName = wallet.copy(names = wallet.names - position).cosignerName(position),
                                typedName = names?.get(position) ?: wallet.names[position].orEmpty(),
                                onNameChange = { names = names.orEmpty() + (position to it) },
                                onSetOwn = {
                                    haptic(IosHaptic.SELECTION)
                                    saveNames()
                                    manager.update(walletId) { it.withOwn(if (it.ownPosition == position) null else position) }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SignerRow(
    wallet: MultisigWallet,
    position: Int,
    kpub: String,
    shownName: String,
    typedName: String,
    onNameChange: (String) -> Unit,
    onSetOwn: () -> Unit,
) {
    val colors = LocalAppColors.current
    val isOwn = wallet.ownPosition == position
    Row(
        modifier = Modifier.fillMaxWidth().sendKaspaGlass(16.dp).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            MultisigTextField(
                value = typedName,
                onValueChange = onNameChange,
                placeholder = shownName,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(MultisigText.shortKey(kpub), color = colors.textSecondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
        }
        if (!wallet.isAllMine) Text(
            stringResource(if (isOwn) R.string.kn_yours else R.string.mview345_set_as_yours),
            color = if (isOwn) Color.Black else KaspaTeal,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier
                .clip(CircleShape)
                .background(if (isOwn) KaspaTeal else KaspaTeal.copy(alpha = 0.18f))
                .clickable(role = Role.Button, onClick = onSetOwn)
                .padding(horizontal = 12.dp, vertical = 7.dp),
        )
    }
}

/** Calls [onGone] once the signed-in account's wallets are read and [wallet] isn't one of them: removed, or
 *  another account signed in. */
@Composable
internal fun MultisigGoneEffect(viewModel: MultisigViewModel, walletId: String, wallet: MultisigWallet?, onGone: () -> Unit) {
    val latestGone by rememberUpdatedState(onGone)
    LaunchedEffect(walletId, wallet == null) {
        if (wallet != null) return@LaunchedEffect
        val isGone = withContext(Dispatchers.Default) { MultisigManager.isAvailable.not() || viewModel.manager.wallet(walletId) == null }
        if (isGone) latestGone()
    }
}
