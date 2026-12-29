package com.kachat.app.ui.screens

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.models.KaspaExplorer
import com.kachat.app.services.SlowSendPending
import com.kachat.app.services.SlowSendQuote
import com.kachat.app.services.SlowSendRules
import com.kachat.app.services.SlowSends
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.MessageFeeLimit
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Reaches what Raise the Fee needs from a screen. */
@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
interface SlowSendsDeps {
    fun slowSends(): SlowSends
    fun settings(): com.kachat.app.repository.AppSettingsRepository
    fun walletManager(): com.kachat.app.services.WalletManager
}

@Composable
internal fun rememberSlowSends(): SlowSends {
    val app = LocalContext.current.applicationContext
    return remember { SlowSends.shared ?: dagger.hilt.android.EntryPointAccessors.fromApplication(app, SlowSendsDeps::class.java).slowSends() }
}

/** Why a slow payment is waiting, with about how long when the network says (iOS 47463893 `SlowSends.waitingText`): one
 *  unit, in the app's language, as a full word ("about 3 minutes"). */
object SlowSendText {
    fun waiting(context: Context, seconds: Double?): String {
        val text = runCatching { com.kachat.app.util.AppText.context() }.getOrDefault(context)
        val busy = text.getString(R.string.slow_send_busy)
        val (unit, count) = SlowSendRules.waitParts(seconds) ?: return busy
        val time = runCatching {
            val locale = text.resources.configuration.locales[0]
            val measure = android.icu.util.Measure(
                count,
                when (unit) {
                    SlowSendRules.WaitUnit.DAY -> android.icu.util.MeasureUnit.DAY
                    SlowSendRules.WaitUnit.HOUR -> android.icu.util.MeasureUnit.HOUR
                    SlowSendRules.WaitUnit.MINUTE -> android.icu.util.MeasureUnit.MINUTE
                },
            )
            android.icu.text.MeasureFormat.getInstance(locale, android.icu.text.MeasureFormat.FormatWidth.WIDE).format(measure)
        }.getOrNull() ?: return busy
        return busy + " " + text.getString(R.string.slow_send_could_take, time)
    }
}

/**
 * Opens a waiting payment's Raise the Fee over whatever is up (iOS 47463893 `SlowSends.open`, `openTapped`): from its
 * banner, its row in the bell, a chat's payment details or a gift's QR code. A tapped "didn't go through" banner opens the
 * bell, as nothing is left to raise (audit 2026-12-17-2).
 */
object SlowSendRoute {
    val pending = MutableStateFlow<String?>(null)

    fun open(id: String) {
        pending.value = id
    }

    fun openTapped(tapped: String) {
        if (tapped.endsWith("-dropped")) {
            com.kachat.app.ui.screens.NotificationsRoute.pending.value = true
            return
        }
        pending.value = tapped.removePrefix("slow-")
    }
}

/** The shell's presenter for [SlowSendRoute]: the tapped payment, once the account is loaded (a cold start opens before
 *  it is), as its own sheet. */
@Composable
fun SlowSendsHost() {
    val requested by SlowSendRoute.pending.collectAsState()
    var shown by remember { mutableStateOf<String?>(null) }
    val app = LocalContext.current.applicationContext
    val sends = rememberSlowSends()
    LaunchedEffect(requested) {
        val id = requested ?: return@LaunchedEffect
        val walletManager = dagger.hilt.android.EntryPointAccessors.fromApplication(app, SlowSendsDeps::class.java).walletManager()
        var tries = 0
        while (tries < 60) {
            val signedIn = runCatching { !walletManager.isLoggedOut && walletManager.getAddress().isNotBlank() }.getOrDefault(false)
            if (signedIn && (sends.pending(id) != null || tries >= 6)) break
            tries++
            delay(500)
        }
        // the tabs are up first
        delay(500)
        SlowSendRoute.pending.value = null
        shown = sends.pending(id)?.id
    }
    val id = shown ?: return
    androidx.compose.runtime.key(id) {
        IosFullSheet(onDismissed = { shown = null }, swipeToDismiss = false) { close ->
            RaiseFeeScreen(id = id, onDone = close)
        }
    }
}

/** A row that opens Raise the Fee for a payment still waiting (iOS `ActionSheetRow` "Raise the Fee", the gift's QR
 *  screen's button): an hourglass in orange, the title, what it does, a chevron. */
@Composable
fun RaiseFeeRow(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalAppColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .sendKaspaGlass(16.dp)
            .clickable(onClick = onClick)
            .padding(14.dp),
    ) {
        Icon(com.kachat.app.ui.theme.IosSymbols.Hourglass, contentDescription = null, tint = SlowSendOrange, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.slow_send_raise_the_fee), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.slow_send_row_subtitle), color = colors.textSecondary, fontSize = 12.sp)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(18.dp))
    }
}

/**
 * A payment still waiting, on its Review again with the fee controls of any send (iOS 47463893 `RaiseFeeView`, owner
 * 2026-12-17): only the fee can change. Swiped, the same payment goes out again with the same coins, and the network takes
 * whichever pays more: never both ([SlowSends.raise]). [id] is the first try's, which stays its name; [onReplaced] gets
 * each new try's id once a node took it.
 */
@Composable
fun RaiseFeeScreen(id: String, onDone: () -> Unit, onReplaced: ((String) -> Unit)? = null) {
    val context = LocalContext.current
    val sends = rememberSlowSends()
    val scope = rememberCoroutineScope()
    val app = context.applicationContext
    val explorer by remember {
        dagger.hilt.android.EntryPointAccessors.fromApplication(app, SlowSendsDeps::class.java).settings().kaspaExplorer
    }.collectAsState(initial = KaspaExplorer.default)

    /** As it was when this opened: it may land, and go from the list, while the screen is up. */
    var item by remember { mutableStateOf<SlowSendPending?>(null) }
    var quote by remember { mutableStateOf<SlowSendQuote?>(null) }
    var tier by remember { mutableStateOf(FeeTier.NORMAL) }
    /** A fee of one's own, or the one suggested to start with. */
    var typedFee by remember { mutableStateOf<Long?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var isEditing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var isSending by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var sent by remember { mutableStateOf<SentTransaction?>(null) }
    var waiting by remember { mutableStateOf<SwipeUpWaiting?>(null) }
    /** The Still Waiting look that's current: an older one waking on the beat stops (iOS 953af3a1, audit 2026-12-21 B3). */
    var waitingRound by remember { mutableStateOf(0) }
    var pendingHighFee by remember { mutableStateOf<Long?>(null) }
    /** "Use a High Fee?" was answered yes for this fee. */
    var acceptedHighFee by remember { mutableStateOf<Long?>(null) }
    var asksHighFee by remember { mutableStateOf(false) }
    var recipientName by remember { mutableStateOf<String?>(null) }
    var recipientKnownName by remember { mutableStateOf<String?>(null) }
    var fromNames by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var reloads by remember { mutableStateOf(0) }

    // A speed scales what the network asks now (the suggestion), never the stuck fee (audit 2026-12-17-2).
    val fee = SlowSendRules.offeredFee(typedFee, quote, item, tier.multiplier)
    val takesFromAmount = (item?.outputs?.size ?: 2) < 2
    val amount = item?.let { SlowSendRules.shownAmount(it, fee) } ?: 0L
    val problem: String? = run {
        val shown = item ?: return@run null
        val at = fee ?: return@run null
        if (isLoading) return@run null
        when (val p = SlowSendRules.problem(shown, at, hasQuote = quote != null)) {
            null -> null
            SlowSendRules.Problem.DependedOn -> sends.failureText(SlowSends.Failure.DEPENDED_ON)
            SlowSendRules.Problem.NotEnough -> sends.failureText(if (shown.amountIsFixed) SlowSends.Failure.AMOUNT_FIXED else SlowSends.Failure.NOT_ENOUGH)
            is SlowSendRules.Problem.TooLow -> stringResource(R.string.slow_send_pays_now, "${KaspaUnit.plain(p.paysNow)} ${KaspaUnit.symbol}")
        }
    }

    fun use(typed: Long) {
        typedFee = maxOf(typed, quote?.least ?: 0L)
        isEditing = false
    }

    DisposableEffect(id) {
        sends.hold(id)
        onDispose {
            waiting = null
            sends.leave(id)
        }
    }
    LaunchedEffect(id, reloads) {
        val found = item ?: sends.pending(id)
        if (found == null) {
            isLoading = false
            errorMessage = sends.failureText(SlowSends.Failure.GONE)
            return@LaunchedEffect
        }
        item = found
        isLoading = true
        // an own address's name derives keys: off the main thread
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            recipientKnownName = sends.knownName(found.recipient)
            recipientName = sends.name(found.recipient)
            fromNames = found.coins.map { it.address }.distinct().associateWith { sends.name(it) }
        }
        quote = sends.quote(found)
        if (typedFee == null) typedFee = quote?.suggested
        isLoading = false
    }

    suspend fun finish(txId: String, name: String?, sompi: Long) {
        val now = sends.landing(txId)
        if (now == SlowSendRules.Landing.Waiting) {
            waiting = SwipeUpWaiting(
                text = SlowSendText.waiting(context, null),
                onRaise = {
                    waiting = null
                    isSending = false
                    typedFee = null
                    item = sends.pending(id) ?: item
                    reloads++
                },
                onLeave = onDone,
            )
            // it may still get there while this is read
            waitingRound++
            val round = waitingRound
            var quickLooks = 4
            while (waiting != null) {
                // after its first ten seconds, four looks five seconds apart (a payment just landing turns to Sent soon),
                // then one on the shared beat, only while K is active (iOS 953af3a1, audit 2026-12-21 B3)
                if (quickLooks > 0) {
                    quickLooks--
                    delay(5_000)
                } else {
                    com.kachat.app.services.ForegroundBeat.sleepUntilNextBeat(4_000)
                }
                com.kachat.app.util.AppActiveGate.awaitActive()
                if (waiting == null || waitingRound != round) break
                val again = sends.landing(txId, withinMs = 500)
                if (waiting == null || waitingRound != round) break
                if (again is SlowSendRules.Landing.Landed) {
                    waiting = null
                    sent = SentTransaction(txId = again.txId, amountSompi = sends.landedSompi(again.txId) ?: sompi, recipient = name)
                    isSending = false
                }
            }
            return
        }
        val final = (now as? SlowSendRules.Landing.Landed)?.txId ?: txId
        sent = SentTransaction(txId = final, amountSompi = sends.landedSompi(final) ?: sompi, recipient = name)
        isSending = false
    }

    fun send() {
        val shown = item ?: return
        val at = fee ?: return
        if (isSending) return
        // past 1 KAS it's asked, whichever way the fee was set (audit 2026-12-17-2)
        if (at > MessageFeeLimit.MAX_SOMPI && acceptedHighFee != at) {
            asksHighFee = true
            return
        }
        isSending = true
        errorMessage = null
        val name = recipientName
        val sompi = amount
        scope.launch {
            try {
                val txId = sends.raise(shown.id, at)
                // only once a node took it: with its answer lost, whatever names the payment stays on the try before
                if (sends.pending(shown.id)?.follows == null) onReplaced?.invoke(txId)
                finish(txId, name, sompi)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // the first one got there by itself
                if (e is SlowSends.RaiseException && e.failure == SlowSends.Failure.LANDED) {
                    val landed = sends.landedTry(shown.id)
                    sent = SentTransaction(
                        txId = landed?.first ?: shown.txIds.lastOrNull() ?: shown.id, amountSompi = landed?.second ?: shown.sompi, recipient = name,
                    )
                } else {
                    errorMessage = com.kachat.app.util.UserFacingError.message(e, e.message ?: context.getString(R.string.withdrawal_failed))
                    reloads++
                }
                isSending = false
            }
        }
    }

    if (isEditing) {
        SendFeeEditorScreen(
            draft = draft,
            onDraftChange = { draft = it },
            onCancel = { isEditing = false },
            onConfirm = { typed -> if (typed > MessageFeeLimit.MAX_SOMPI) pendingHighFee = typed else use(typed) },
            minimumSompi = quote?.least ?: item?.fee,
        )
        pendingHighFee.let { high ->
            com.kachat.app.ui.components.HighFeeQuestion(
                isPresented = high != null,
                note = stringResource(R.string.send_fee_much_more),
                onDone = { pendingHighFee = null },
                onUse = { if (high != null) { use(high); acceptedHighFee = typedFee } },
            )
        }
        return
    }
    com.kachat.app.ui.components.HighFeeQuestion(
        isPresented = asksHighFee,
        note = stringResource(R.string.send_fee_much_more),
        onDone = { asksHighFee = false },
        onUse = { acceptedHighFee = fee; send() },
    )
    val colors = LocalAppColors.current
    SwipeUpToSendScreen(
        screenTitle = stringResource(R.string.review),
        onCancel = onDone,
        title = stringResource(R.string.swipe_up_to_send),
        isBusy = isSending,
        isEnabled = item != null && fee != null && problem == null && !isLoading && !isSending,
        amountSompi = amount,
        recipient = recipientName,
        sent = sent,
        failureMessage = errorMessage,
        explorer = explorer,
        onDone = onDone,
        action = { send() },
        waiting = waiting,
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.padding(horizontal = 20.dp).padding(top = 12.dp, bottom = 24.dp),
        ) {
            val shown = item
            if (shown != null) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text(stringResource(R.string.send_youre_sending), color = colors.textSecondary, fontSize = 15.sp)
                    Text("${KaspaUnit.plain(amount)} ${KaspaUnit.symbol}", color = colors.textPrimary, fontSize = 34.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                RaiseFeeNote(SlowSendText.waiting(context, quote?.seconds), com.kachat.app.ui.theme.IosSymbols.Hourglass)
                Column(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.fillMaxWidth().sendKaspaGlass(20.dp).padding(14.dp),
                ) {
                    SendReviewParty(label = stringResource(R.string.to), address = shown.recipient, fallbackName = recipientKnownName, isRecipient = true)
                    HorizontalDivider(color = colors.textSecondary.copy(alpha = 0.2f))
                    shown.coins.map { it.address }.distinct().sorted().forEach { address ->
                        SendReviewParty(label = stringResource(R.string.from), address = address, fallbackName = fromNames[address])
                    }
                    HorizontalDivider(color = colors.textSecondary.copy(alpha = 0.2f))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.total), color = colors.textSecondary, fontSize = 15.sp)
                        Spacer(Modifier.weight(1f))
                        Text(
                            fee?.let { "${KaspaUnit.plain(amount + it)} ${KaspaUnit.symbol}" } ?: "—",
                            color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                SendFeeControls(
                    feeTier = tier,
                    onFeeTierChange = { tier = it; typedFee = null },
                    isEditingFee = false,
                    customFeeText = "",
                    onCustomFeeTextChange = {},
                    isEstimatingFee = isLoading,
                    feeText = fee?.let { "${KaspaUnit.plain(it)} ${KaspaUnit.symbol}" },
                    onStartEditing = {},
                    onCommit = {},
                    showsCoinControl = false,
                    onEditFee = {
                        draft = fee?.let { KaspaUnit.plain(it) } ?: ""
                        isEditing = true
                    },
                    isCustomFee = typedFee != null,
                    alwaysFull = true, // iOS f4e704f4
                )
                if (takesFromAmount) RaiseFeeNote(stringResource(R.string.slow_send_from_amount), Icons.Outlined.Info)
            }
            (problem ?: errorMessage)?.let { message ->
                Text(message, color = colors.danger, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun RaiseFeeNote(text: String, icon: ImageVector) {
    val colors = LocalAppColors.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
        Icon(icon, contentDescription = null, tint = SlowSendOrange, modifier = Modifier.size(16.dp))
        Text(text, color = colors.textSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
    }
}
