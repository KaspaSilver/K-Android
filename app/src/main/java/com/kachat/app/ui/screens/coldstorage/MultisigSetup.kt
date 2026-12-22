package com.kachat.app.ui.screens.coldstorage

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowCircleRight
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MoveToInbox
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.kachat.app.R
import com.kachat.app.services.MultisigDraft
import com.kachat.app.services.MultisigWallet
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.components.PanelMenu
import com.kachat.app.ui.components.PanelQuestion
import com.kachat.app.ui.screens.ActionSheetRow
import com.kachat.app.ui.screens.IosFullSheet
import com.kachat.app.ui.screens.SendContinueButton
import com.kachat.app.ui.screens.SendReviewFullAddress
import com.kachat.app.ui.screens.SendStepHeader
import com.kachat.app.ui.screens.SendStepQuestion
import com.kachat.app.ui.screens.SendStepScreen
import com.kachat.app.ui.screens.SendStepTransition
import com.kachat.app.ui.screens.StepChoiceSheet
import com.kachat.app.ui.screens.rememberDismissSystemKeyboard
import com.kachat.app.ui.screens.sendKaspaGlass
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.MultisigGroup
import com.kachat.app.util.MultisigGroupException
import com.kachat.app.util.MultisigImport
import com.kachat.app.util.MultisigPlace
import com.kachat.app.util.MultisigText
import com.kachat.app.util.QrFrameChunker
import com.kachat.app.util.UserFacingError
import com.kachat.app.util.rememberHaptics
import com.kachat.app.util.tr
import com.kachat.app.viewmodels.MultisigViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private enum class SetupStep { START, POLICY, DEVICE, JOIN, HAVE, KEYS, YOURS, CHECK, DONE }

/** The way it's being set up: all seeds on one KasSigner, several KasSigners, someone else making it, or one
 *  already made. */
private enum class SetupRoute { DEVICE, SEVERAL, JOIN, HAVE }

/** What's scanned or pasted for: one key, or a whole wallet. */
private enum class SetupWanted { KEY, WALLET }

private class ReadKey(val kpub: String, val isPasted: Boolean)

/** The cosigners' keys of a wallet being made (iOS `MultisigSetupView`'s `mine` and `others`): this person's
 *  own has a place of its own, so taking it out never makes a cosigner's key "yours" (audit 2026-12-03 L5). */
internal data class MultisigSetupKeys(val mine: String? = null, val others: List<String> = emptyList()) {
    val all: List<String> get() = listOfNotNull(mine) + others

    /** The key shown in row [index]: the first is this person's. */
    fun at(index: Int): String? = if (index == 0) mine else others.getOrNull(index - 1)

    /** The first one scanned is this person's; a pasted one is someone else's unless K knows it ([isOwn]), or
     *  only theirs is missing (iOS e36493c5). */
    fun adding(kpub: String, total: Int, isPasted: Boolean, isOwn: Boolean): MultisigSetupKeys = when {
        mine == null && (!isPasted || isOwn || others.size >= total - 1) -> copy(mine = kpub)
        others.size < total - 1 -> copy(others = others + kpub)
        else -> this
    }

    fun removing(index: Int): MultisigSetupKeys =
        if (index == 0) copy(mine = null) else copy(others = others.filterIndexed { i, _ -> i != index - 1 })

    /** For a wallet of [total] keys: the last ones go. */
    fun limited(total: Int): MultisigSetupKeys = copy(others = others.take(total - 1))

    /** What's kept of it; none with no key yet: taking them all out starts over. */
    fun draft(required: Int, total: Int): MultisigDraft? = if (all.isEmpty()) null else MultisigDraft(required, total, mine, others)
}

/**
 * Sets up a multisig wallet (iOS e36493c5 `MultisigSetupView`), one path for each way it can be: all seeds on
 * one KasSigner, several KasSigners (other people's keys pasted from a chat), someone else making it, or one
 * already made. All end on the same check: its first address, read on the KasSigner before any Kaspa goes
 * there. [group]: a descriptor scanned or pasted on the Cold Storage screen.
 */
@Composable
fun MultisigSetupView(group: MultisigGroup? = null, onDismiss: () -> Unit, onAdded: (MultisigWallet) -> Unit) {
    val viewModel = hiltViewModel<MultisigViewModel>()
    val manager = viewModel.manager
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptics()
    val clipboard = LocalClipboardManager.current
    /** Set inside the sheet: the fields are in its own window. */
    val dismissKeyboard = remember { arrayOf<() -> Unit>({}) }
    val somethingWentWrong = stringResource(R.string.kp_something_went_wrong_kc)
    val draft by manager.draft.collectAsState()

    var ownKpub by remember { mutableStateOf(group?.let(manager::ownKey)) }
    var step by remember {
        mutableStateOf(if (group == null) SetupStep.START else if (ownKpub == null) SetupStep.YOURS else SetupStep.CHECK)
    }
    var route by remember { mutableStateOf(if (group == null) SetupRoute.SEVERAL else SetupRoute.HAVE) }
    var required by remember { mutableIntStateOf(2) }
    var total by remember { mutableIntStateOf(3) }
    var keys by remember { mutableStateOf(MultisigSetupKeys()) }
    /** A whole wallet read from its descriptor. */
    var imported by remember { mutableStateOf(group) }
    /** The one [keys] made, checked as the keys step ended. */
    var made by remember { mutableStateOf<MultisigGroup?>(null) }
    var isAllMine by remember { mutableStateOf(false) }
    /** The wallet someone else made hasn't got the key copied for it. */
    var lacksOwnKey by remember { mutableStateOf(false) }
    /** The key copied for whoever is making the wallet. */
    var sharedKey by remember { mutableStateOf<String?>(null) }
    var wanted by remember { mutableStateOf(SetupWanted.WALLET) }
    var scanning by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var asksStartOver by remember { mutableStateOf(false) }
    /** A bare kpub was read: KasSigner's two look the same, so which screen it came from is asked. */
    var unconfirmed by remember { mutableStateOf<ReadKey?>(null) }
    var name by remember { mutableStateOf("") }
    var isWorking by remember { mutableStateOf(false) }
    /** One key at a time, each checked against those already there. */
    val taking = remember { Mutex() }

    fun go(next: SetupStep) {
        dismissKeyboard[0]()
        step = next
    }

    /** What was read is left behind: the next wallet is the next one read, or made (iOS 7d1617b9, audit
     *  2026-12-04 H3). */
    fun start(next: SetupRoute, first: SetupStep) {
        route = next
        imported = null
        ownKpub = null
        lacksOwnKey = false
        isAllMine = next == SetupRoute.DEVICE
        go(first)
    }

    fun startSeveral() {
        manager.setDraft(null)
        required = 2
        total = 3
        keys = MultisigSetupKeys()
        start(SetupRoute.SEVERAL, SetupStep.POLICY)
    }

    fun backToFirst() = start(
        route,
        when (route) {
            SetupRoute.DEVICE -> SetupStep.DEVICE
            SetupRoute.SEVERAL -> SetupStep.KEYS
            SetupRoute.JOIN -> SetupStep.JOIN
            SetupRoute.HAVE -> SetupStep.HAVE
        },
    )

    fun saveDraft() = manager.setDraft(keys.draft(required, total))

    fun fail(message: String) {
        haptic(IosHaptic.ERROR)
        problem = message
    }

    /** Under [taking]. False when it's in the wallet already, by its public key. */
    suspend fun addNow(kpub: String, isPasted: Boolean): Boolean {
        if (step == SetupStep.JOIN) {
            withContext(Dispatchers.Default) { manager.rememberOwnKey(kpub) }
            sharedKey = kpub
            haptic(IosHaptic.SUCCESS)
            return true
        }
        val held = keys.all
        if (held.size >= total) return true
        // each against every one already there
        val repeats = withContext(Dispatchers.Default) { held.any { runCatching { MultisigGroup(1, listOf(it, kpub)) }.isFailure } }
        if (repeats) return false
        val isOwn = withContext(Dispatchers.Default) { manager.isOwnKey(kpub) }
        keys = keys.adding(kpub, total, isPasted, isOwn)
        saveDraft()
        haptic(IosHaptic.SUCCESS)
        return true
    }

    suspend fun add(kpub: String, isPasted: Boolean) = taking.withLock {
        if (!addNow(kpub, isPasted)) fail(MultisigGroupException(MultisigGroup.GroupError.REPEATED_KEY).message)
    }

    fun take(isPasted: Boolean, read: () -> Result<MultisigImport>) {
        scope.launch {
            val found = withContext(Dispatchers.Default) { read() }.getOrElse {
                fail(UserFacingError.message(it, somethingWentWrong))
                return@launch
            }
            when (found) {
                is MultisigImport.Group -> {
                    if (wanted != SetupWanted.WALLET) {
                        fail(tr(R.string.msigbb_whole_wallet_not_key))
                        return@launch
                    }
                    val own = withContext(Dispatchers.Default) { manager.ownKey(found.group) }
                    imported = found.group
                    isAllMine = route == SetupRoute.DEVICE
                    ownKpub = own
                    lacksOwnKey = route == SetupRoute.JOIN && sharedKey != null && own == null
                    haptic(IosHaptic.SUCCESS)
                    go(if (isAllMine || own != null) SetupStep.CHECK else SetupStep.YOURS)
                }
                is MultisigImport.Key -> when {
                    wanted != SetupWanted.KEY ->
                        fail(tr(if (route == SetupRoute.DEVICE) R.string.msigbb_one_seeds_key else R.string.msigbb_one_key_not_wallet))
                    // an account K already watches with this key is a single-key one: certainly the wrong kpub
                    viewModel.watchesKey(found.kpub) -> fail(MultisigGroupException(MultisigGroup.GroupError.NOT_A_COSIGNER_KEY).message)
                    found.marked -> add(found.kpub, isPasted)
                    else -> { unconfirmed = ReadKey(found.kpub, isPasted) }
                }
            }
        }
    }

    /** Several people's answers copied together; only keys that say what they are. */
    fun takeAll(found: List<String>) {
        scope.launch {
            taking.withLock {
                var isLeftOut = false
                for (text in found) {
                    val key = withContext(Dispatchers.Default) { MultisigImport.read(text).getOrNull() } as? MultisigImport.Key
                    when {
                        key == null || !key.marked || viewModel.watchesKey(key.kpub) -> isLeftOut = true
                        key.kpub in keys.all -> Unit
                        keys.all.size >= total || !addNow(key.kpub, isPasted = true) -> isLeftOut = true
                    }
                }
                if (isLeftOut) fail(tr(R.string.msigbb_not_every_key))
            }
        }
    }

    fun scan(what: SetupWanted) {
        wanted = what
        scanning = true
    }

    fun paste(what: SetupWanted) {
        wanted = what
        val text = clipboard.getText()?.text.orEmpty()
        val found = MultisigText.keys(text)
        if (what == SetupWanted.KEY && found.size > 1 && MultisigGroup.DESCRIPTOR_PREFIX !in text) takeAll(found)
        else take(isPasted = true) { MultisigImport.read(text) }
    }

    /** Puts the keys together, checking all of them, off the main thread. */
    fun makeGroup() {
        if (isWorking) return
        isWorking = true
        val now = keys
        scope.launch {
            try {
                made = withContext(Dispatchers.Default) { MultisigGroup(required, now.all) }
                // these keys, and no wallet read in between (iOS 7d1617b9, audit 2026-12-04 H3)
                imported = null
                isAllMine = false
                ownKpub = now.mine
                go(SetupStep.CHECK)
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                fail(UserFacingError.message(e, somethingWentWrong))
            } finally {
                isWorking = false
            }
        }
    }

    IosFullSheet(onDismissed = onDismiss, swipeToDismiss = true) { close ->
        dismissKeyboard[0] = rememberDismissSystemKeyboard()
        val back: (() -> Unit)? = when (step) {
            SetupStep.START, SetupStep.DONE -> null
            SetupStep.POLICY, SetupStep.DEVICE, SetupStep.JOIN, SetupStep.HAVE -> ({ go(SetupStep.START) })
            SetupStep.KEYS -> ({ go(SetupStep.POLICY) })
            SetupStep.YOURS -> if (group == null) ({ backToFirst() }) else null
            SetupStep.CHECK -> if (route == SetupRoute.DEVICE || route == SetupRoute.SEVERAL) ({ backToFirst() }) else ({ go(SetupStep.YOURS) })
        }
        BackHandler { (back ?: close)() }
        SendStepTransition(step, order = { it.ordinal }, modifier = Modifier.fillMaxSize()) { shown ->
            when (shown) {
                SetupStep.START -> StepChoiceSheet(
                    title = stringResource(R.string.mview345_multisig),
                    question = stringResource(R.string.msigbb_where_are_keys),
                    onCancel = close,
                ) {
                    draft?.let { kept ->
                        ActionSheetRow(
                            Icons.Filled.ArrowCircleRight,
                            stringResource(R.string.msigbb_continue_new_wallet),
                            stringResource(R.string.msigbb_continue_new_wallet_note, kept.required, kept.total, kept.count, kept.total),
                        ) {
                            required = kept.required
                            total = kept.total
                            keys = MultisigSetupKeys(kept.mine, kept.others)
                            start(SetupRoute.SEVERAL, SetupStep.KEYS)
                        }
                    }
                    ActionSheetRow(Icons.Filled.Layers, stringResource(R.string.msigbb_one_kassigner_several_seeds), stringResource(R.string.msigbb_one_kassigner_several_seeds_note)) {
                        start(SetupRoute.DEVICE, SetupStep.DEVICE)
                    }
                    ActionSheetRow(Icons.Filled.Groups, stringResource(R.string.msigbb_several_kassigners), stringResource(R.string.msigbb_several_kassigners_note)) {
                        // never over keys already collected (iOS 7d1617b9, audit 2026-12-04 L15)
                        if (draft != null) asksStartOver = true else startSeveral()
                    }
                    ActionSheetRow(Icons.Filled.MoveToInbox, stringResource(R.string.msigbb_someone_else), stringResource(R.string.msigbb_someone_else_note)) {
                        sharedKey = manager.newestOwnKey
                        start(SetupRoute.JOIN, SetupStep.JOIN)
                    }
                    ActionSheetRow(Icons.Filled.Replay, stringResource(R.string.msigbb_already_made), stringResource(R.string.msigbb_already_made_note)) {
                        start(SetupRoute.HAVE, SetupStep.HAVE)
                    }
                }

                SetupStep.DEVICE -> SendStepScreen(
                    title = stringResource(R.string.msigbb_one_kassigner),
                    onBack = back,
                    onCancel = close,
                    continueTitle = stringResource(R.string.msigbb_scan_descriptor),
                    canContinue = true,
                    onContinue = { scan(SetupWanted.WALLET) },
                    secondaryTitle = stringResource(R.string.msigbb_paste_descriptor),
                    secondaryIcon = Icons.Filled.ContentPaste,
                    onSecondary = { paste(SetupWanted.WALLET) },
                ) {
                    SetupScroll(16) {
                        SendStepQuestion(stringResource(R.string.msigbb_make_on_kassigner))
                        MultisigSteps(
                            stringResource(R.string.msigbb_device_step_1),
                            stringResource(R.string.msigbb_device_step_2),
                            stringResource(R.string.msigbb_device_step_3),
                            stringResource(R.string.msigbb_device_step_4),
                        )
                        MultisigNote(stringResource(R.string.msigbb_device_sign_note), Icons.Filled.Draw)
                        MultisigNote(stringResource(R.string.msigbb_device_words_note), Icons.Filled.Warning, iconColor = LocalAppColors.current.warning)
                        MultisigNote(stringResource(R.string.msigbb_needs_v11))
                    }
                }

                SetupStep.JOIN -> SendStepScreen(
                    title = stringResource(R.string.msigbb_someone_else),
                    onBack = back,
                    onCancel = close,
                    continueTitle = stringResource(R.string.msigbb_paste_wallet),
                    canContinue = true,
                    onContinue = { paste(SetupWanted.WALLET) },
                    secondaryTitle = stringResource(R.string.msigbb_scan_wallet),
                    secondaryIcon = Icons.Filled.QrCodeScanner,
                    onSecondary = { scan(SetupWanted.WALLET) },
                ) {
                    SetupScroll(16) {
                        SendStepQuestion(stringResource(R.string.msigbb_give_key_then_wallet))
                        MultisigSteps(
                            stringResource(R.string.msigbb_join_step_1),
                            stringResource(R.string.msigbb_join_step_2),
                            stringResource(R.string.msigbb_join_step_3),
                        )
                        val mine = sharedKey
                        if (mine != null) {
                            SetupKeyCard(stringResource(R.string.msigbb_your_key), mine, onRemove = null)
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                MultisigCopyButton(stringResource(R.string.msigbb_copy_my_key), MultisigText.key(mine), Modifier.weight(1f), filled = true)
                                MultisigWideButton(stringResource(R.string.msigbb_scan_another), Icons.Filled.QrCodeScanner, Modifier.weight(1f), filled = false) {
                                    scan(SetupWanted.KEY)
                                }
                            }
                        } else {
                            MultisigWideButton(stringResource(R.string.msigbb_scan_my_key), Icons.Filled.QrCodeScanner) { scan(SetupWanted.KEY) }
                        }
                        MultisigNote(stringResource(R.string.msigbb_public_key_note), Icons.Filled.Visibility)
                    }
                }

                SetupStep.HAVE -> SendStepScreen(
                    title = stringResource(R.string.msigbb_already_made),
                    onBack = back,
                    onCancel = close,
                    continueTitle = stringResource(R.string.msigbb_paste_descriptor),
                    canContinue = true,
                    onContinue = { paste(SetupWanted.WALLET) },
                    secondaryTitle = stringResource(R.string.msigbb_scan_descriptor),
                    secondaryIcon = Icons.Filled.QrCodeScanner,
                    onSecondary = { scan(SetupWanted.WALLET) },
                ) {
                    SetupScroll(16) {
                        SendStepQuestion(stringResource(R.string.msigbb_add_descriptor))
                        Text(stringResource(R.string.msigbb_descriptor_is), color = LocalAppColors.current.textSecondary, fontSize = 15.sp)
                        MultisigNote(stringResource(R.string.msigbb_descriptor_saved), Icons.Filled.Description)
                        MultisigNote(stringResource(R.string.msigbb_descriptor_in_k), Icons.Filled.PhoneAndroid)
                        MultisigNote(stringResource(R.string.msigbb_descriptor_on_kassigner), Icons.Filled.QrCode)
                    }
                }

                SetupStep.POLICY -> SendStepScreen(
                    title = stringResource(R.string.msigbb_several_kassigners),
                    onBack = back,
                    onCancel = close,
                    canContinue = true,
                    onContinue = {
                        // fewer keys than already added: the last ones go
                        keys = keys.limited(total)
                        if (keys.all.isNotEmpty()) saveDraft()
                        go(SetupStep.KEYS)
                    },
                ) {
                    SetupScroll(18) {
                        SendStepQuestion(stringResource(R.string.mview345_how_many_sign))
                        // in the order a KasSigner asks: signatures (M), then keys (N)
                        SetupCounter(stringResource(R.string.mview345_signatures_to_send), required, 1..total) { required = it }
                        SetupCounter(stringResource(R.string.msigbb_keys_in_wallet), total, 2..MultisigGroup.MAX_KEYS) {
                            total = it
                            required = minOf(required, it)
                        }
                        Text(policyExplanation(required, total), color = LocalAppColors.current.textSecondary, fontSize = 15.sp)
                        MultisigNote(stringResource(R.string.mview345_needs_v11))
                    }
                }

                SetupStep.KEYS -> SendStepScreen(
                    title = stringResource(R.string.msigbb_several_kassigners),
                    onBack = back,
                    onCancel = close,
                    canContinue = keys.mine != null && keys.all.size == total && !isWorking,
                    onContinue = { makeGroup() },
                ) {
                    SetupScroll(14) {
                        SendStepQuestion(stringResource(R.string.msigbb_add_every_key))
                        Text(
                            stringResource(R.string.msigbb_keys_added, keys.all.size, total),
                            color = LocalAppColors.current.textSecondary,
                            fontSize = 15.sp,
                        )
                        for (index in 0 until total) {
                            SetupKeyCard(
                                if (index == 0) stringResource(R.string.msigbb_your_key) else stringResource(R.string.msigbb_key_n, index + 1),
                                keys.at(index),
                                enabled = !isWorking,
                                onRemove = {
                                    haptic(IosHaptic.IMPACT_LIGHT)
                                    // yours gone leaves its own place empty: the next one scanned is yours again
                                    keys = keys.removing(index)
                                    saveDraft()
                                },
                            )
                        }
                        if (keys.all.size < total) {
                            val isFirst = keys.mine == null
                            SetupPart(
                                stringResource(R.string.msigbb_kassigner_here),
                                stringResource(if (isFirst) R.string.msigbb_kassigner_here_first else R.string.msigbb_kassigner_here_next),
                            ) {
                                MultisigWideButton(
                                    stringResource(if (isFirst) R.string.msigbb_scan_my_key else R.string.mview345_scan_key),
                                    Icons.Filled.QrCodeScanner,
                                ) { scan(SetupWanted.KEY) }
                            }
                            SetupPart(stringResource(R.string.msigbb_someone_elses), stringResource(R.string.msigbb_someone_elses_note)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    MultisigCopyButton(stringResource(R.string.msigbb_copy_instructions), MultisigText.invite(required, total), Modifier.weight(1f))
                                    MultisigWideButton(stringResource(R.string.mview345_paste_key), Icons.Filled.ContentPaste, Modifier.weight(1f)) {
                                        paste(SetupWanted.KEY)
                                    }
                                }
                            }
                            MultisigNote(stringResource(R.string.msigbb_keys_are_kept), Icons.Filled.Schedule)
                        }
                    }
                }

                SetupStep.YOURS -> SendStepScreen(
                    title = stringResource(R.string.mview345_add_multisig),
                    onBack = back,
                    onCancel = close,
                    canContinue = imported != null,
                    onContinue = { go(SetupStep.CHECK) },
                ) {
                    SetupScroll(14) {
                        SendStepQuestion(stringResource(R.string.mview345_which_is_yours))
                        if (lacksOwnKey) {
                            MultisigNote(stringResource(R.string.msigbb_lacks_own_key), Icons.Filled.Warning, iconColor = LocalAppColors.current.warning)
                        }
                        Text(stringResource(R.string.msigbb_which_is_yours_note), color = LocalAppColors.current.textSecondary, fontSize = 15.sp)
                        imported?.let { wallet ->
                            MultisigPolicyTag(wallet)
                            SetupPick(stringResource(R.string.msigbb_all_of_them), null, isPicked = isAllMine) {
                                isAllMine = !isAllMine
                                ownKpub = null
                            }
                            wallet.kpubs.forEachIndexed { position, kpub ->
                                SetupPick(stringResource(R.string.msig345_cosigner_n, position), kpub, isPicked = ownKpub == kpub) {
                                    ownKpub = if (ownKpub == kpub) null else kpub
                                    isAllMine = false
                                }
                            }
                        }
                    }
                }

                SetupStep.CHECK -> {
                    val checked = imported ?: made
                    val position = if (isAllMine) null else ownKpub?.let { checked?.position(it) }
                    val place = MultisigPlace(position ?: 0, MultisigPlace.RECEIVE, 0)
                    // with the group and place it was worked out for, so another one's address never shows
                    val worked by produceState<Triple<MultisigGroup, MultisigPlace, String>?>(null, checked, place) {
                        value = checked?.let { wallet ->
                            withContext(Dispatchers.Default) { runCatching { wallet.address(place) }.getOrNull() }?.let { Triple(wallet, place, it) }
                        }
                    }
                    val address = worked?.takeIf { it.first == checked && it.second == place }?.third
                    SendStepScreen(
                        title = stringResource(R.string.mview345_check_address),
                        onBack = back,
                        onCancel = close,
                        continueTitle = stringResource(R.string.mview345_addresses_match),
                        canContinue = address != null,
                        onContinue = {
                            // once: the step slides away with its button still there
                            if (checked != null && step == SetupStep.CHECK) {
                                haptic(IosHaptic.SUCCESS)
                                val wallet = manager.add(checked, label = name, ownPosition = position, isAllMine = isAllMine)
                                ownKpub?.let { manager.rememberOwnKey(it) }
                                // only the wallet made from them: the keys collected outlast one added in between
                                if (route == SetupRoute.SEVERAL && imported == null) manager.setDraft(null)
                                onAdded(wallet)
                                go(SetupStep.DONE)
                            }
                        },
                    ) {
                        SetupCheck(checked, place, address, isOnDevice = route == SetupRoute.DEVICE, name, onNameChange = { name = it }, nextLabel = manager.nextLabel)
                    }
                }

                SetupStep.DONE -> SetupDone(imported ?: made, isShared = route == SetupRoute.SEVERAL, isAllMine = isAllMine, onDone = close)
            }
        }
    }

    if (scanning) {
        var scanned by remember { mutableStateOf<ByteArray?>(null) }
        MultiFrameQrScannerSheet(
            isComplete = { MultisigImport.read(it).isSuccess },
            onComplete = { scanned = it },
            // once the scanner is down
            onDismiss = {
                scanning = false
                scanned?.let { data -> take(isPasted = false) { MultisigImport.read(data) } }
            },
            formats = listOf(QrFrameChunker.V11.FORMAT_KPUB, QrFrameChunker.V11.FORMAT_DESCRIPTOR),
        )
    }
    MultisigProblemNotice(problem) { problem = null }
    PanelQuestion(
        if (asksStartOver) PanelMenu.Question(stringResource(R.string.msigbb_start_over_title), stringResource(R.string.msigbb_start_over_note)) else null,
        listOf(
            FloatingActionItem(stringResource(R.string.msigbb_start_over), Icons.Filled.DeleteOutline, isDestructive = true) { startSeveral() },
            FloatingActionItem(stringResource(R.string.msigbb_keep_them), Icons.Filled.Close),
        ),
        onDone = { asksStartOver = false },
    )
    // which of KasSigner's two screens it came from decides whether the wallet can ever be spent
    val asked = unconfirmed
    PanelQuestion(
        if (asked != null) PanelMenu.Question(stringResource(R.string.mview345_is_multisig_key), stringResource(R.string.mview345_is_multisig_key_message)) else null,
        listOf(
            FloatingActionItem(stringResource(R.string.mview345_yes_multisig_key), Icons.Filled.Check) {
                if (asked != null) scope.launch { add(asked.kpub, asked.isPasted) }
            },
            FloatingActionItem(stringResource(R.string.cancel), Icons.Filled.Close),
        ),
        onDone = { unconfirmed = null },
    )
}

@Composable
private fun SetupScroll(spacing: Int, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(spacing.dp),
        content = content,
    )
}

/** A heading, what to do, and the buttons for it. */
@Composable
private fun SetupPart(title: String, text: String, buttons: @Composable () -> Unit) {
    val colors = LocalAppColors.current
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Text(text, color = colors.textSecondary, fontSize = 13.sp)
        buttons()
    }
}

@Composable
private fun policyExplanation(required: Int, total: Int): String {
    val spare = total - required
    return when {
        required == 1 -> stringResource(R.string.msigbb_any_one)
        spare == 0 -> stringResource(R.string.msigbb_every_one)
        else -> stringResource(R.string.msigbb_some_of, required, total, spare)
    }
}

@Composable
private fun SetupCounter(title: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    val colors = LocalAppColors.current
    Row(
        modifier = Modifier.fillMaxWidth().sendKaspaGlass(18.dp).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(title, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        SetupStepButton(Icons.Filled.Remove, stringResource(R.string.mview345_less), enabled = value > range.first) { onChange(value - 1) }
        Text(
            "$value",
            color = colors.textPrimary,
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            style = TextStyle(fontFeatureSettings = "tnum"),
            modifier = Modifier.widthIn(min = 34.dp),
        )
        SetupStepButton(Icons.Filled.Add, stringResource(R.string.kpui_more), enabled = value < range.last) { onChange(value + 1) }
    }
}

@Composable
private fun SetupStepButton(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    val haptic = rememberHaptics()
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(42.dp)
            .alpha(if (enabled) 1f else 0.35f)
            .clip(CircleShape)
            .background(KaspaTeal.copy(alpha = 0.18f))
            .clickable(enabled = enabled, role = Role.Button) {
                haptic(IosHaptic.SELECTION)
                onClick()
            },
    ) {
        Icon(icon, contentDescription = description, tint = KaspaTeal, modifier = Modifier.size(22.dp))
    }
}

/** One key's place: filled with [key], or waiting for it. */
@Composable
private fun SetupKeyCard(title: String, key: String?, enabled: Boolean = true, onRemove: (() -> Unit)?) {
    val colors = LocalAppColors.current
    Row(
        modifier = Modifier.fillMaxWidth().sendKaspaGlass(16.dp).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            if (key != null) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (key != null) KaspaTeal else colors.textSecondary,
            modifier = Modifier.size(22.dp),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            if (key != null) KeyText(key)
        }
        if (key != null && onRemove != null) {
            Icon(
                Icons.Filled.Cancel,
                contentDescription = stringResource(R.string.remove),
                tint = colors.textSecondary,
                modifier = Modifier.size(26.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onRemove),
            )
        }
    }
}

/** A choice of whose key is whose: [kpub] null for all of them. */
@Composable
private fun SetupPick(title: String, kpub: String?, isPicked: Boolean, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .sendKaspaGlass(16.dp)
            .clickable(role = Role.Button) {
                haptic(IosHaptic.SELECTION)
                onClick()
            }
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            if (isPicked) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (isPicked) KaspaTeal else colors.textSecondary,
            modifier = Modifier.size(22.dp),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            if (kpub != null) KeyText(kpub)
        }
    }
}

@Composable
private fun KeyText(kpub: String) {
    Text(MultisigText.shortKey(kpub), color = LocalAppColors.current.textSecondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
}

/** The check every way ends on: the first address, to compare with what the KasSigner shows, and the name. */
@Composable
private fun SetupCheck(
    group: MultisigGroup?,
    place: MultisigPlace,
    address: String?,
    /** Made on the KasSigner, which has it loaded already. */
    isOnDevice: Boolean,
    name: String,
    onNameChange: (String) -> Unit,
    nextLabel: String,
) {
    val colors = LocalAppColors.current
    SetupScroll(16) {
        SendStepQuestion(stringResource(R.string.msigbb_kassigner_shows_address))
        if (group != null && address != null) {
            Column(
                modifier = Modifier.fillMaxWidth().sendKaspaGlass(18.dp).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MultisigPolicyTag(group)
                    Text(stringResource(R.string.mview345_cosigner_receive_0, place.cosigner), color = colors.textSecondary, fontSize = 12.sp)
                }
                SendReviewFullAddress(address)
            }
            if (isOnDevice) {
                MultisigSteps(
                    stringResource(R.string.msigbb_check_device_1),
                    stringResource(R.string.msigbb_check_device_2, place.cosigner),
                )
            } else {
                MultisigSteps(
                    stringResource(R.string.msigbb_check_step_1),
                    stringResource(R.string.msigbb_check_step_2, place.cosigner),
                    stringResource(R.string.msigbb_check_step_3),
                )
                val frames = remember(group) {
                    QrFrameChunker.V11.display(group.descriptor.toByteArray(Charsets.UTF_8), QrFrameChunker.V11.FORMAT_DESCRIPTOR)
                }
                AnimatedQrDisplay(frames = frames, frameDelayMs = QrFrameChunker.V11.FRAME_MS, displaySize = 230.dp, modifier = Modifier.fillMaxWidth())
            }
        } else {
            Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                com.kachat.app.ui.theme.IosActivityIndicator(color = colors.textSecondary)
            }
        }
        MultisigNote(stringResource(R.string.msigbb_dont_send_if_other), Icons.Filled.Warning, iconColor = colors.warning)
        Text(stringResource(R.string.name), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        MultisigTextField(
            value = name,
            onValueChange = onNameChange,
            placeholder = nextLabel,
            modifier = Modifier.fillMaxWidth().sendKaspaGlass(16.dp).padding(14.dp),
        )
    }
}

/** Ready: what to copy, and how to send. [isShared]: the others still need the wallet. */
@Composable
private fun SetupDone(group: MultisigGroup?, isShared: Boolean, isAllMine: Boolean, onDone: () -> Unit) {
    Column(Modifier.fillMaxSize().background(LocalAppColors.current.background)) {
        SendStepHeader(stringResource(R.string.mview345_multisig))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            SetupScroll(16) {
                SendStepQuestion(stringResource(R.string.msigbb_wallet_ready))
                if (group != null) {
                    MultisigPolicyTag(group)
                    if (isShared) SetupPart(stringResource(R.string.msigbb_give_to_others), stringResource(R.string.msigbb_give_to_others_note)) {}
                    SetupPart(stringResource(R.string.msigbb_back_it_up), stringResource(R.string.msigbb_back_it_up_note)) {
                        MultisigCopyButton(stringResource(R.string.msigbb_copy_wallet), MultisigText.wallet(group), filled = true)
                    }
                    SetupPart(stringResource(R.string.msigbb_how_to_send), stringResource(R.string.msigbb_how_to_send_note)) {
                        MultisigSteps(
                            stringResource(R.string.msigbb_send_step_1),
                            stringResource(if (isAllMine) R.string.msigbb_send_step_2_mine else R.string.msigbb_send_step_2),
                            stringResource(if (isAllMine) R.string.msigbb_send_step_3_mine else R.string.msigbb_send_step_3),
                        )
                    }
                }
            }
        }
        SendContinueButton(title = stringResource(R.string.done), isEnabled = true, action = onDone)
    }
}
