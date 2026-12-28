package com.kachat.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.kachat.app.ui.theme.KaspaTeal
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.kachat.app.R
import com.kachat.app.ui.components.KeyboardHeightMemory
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.FeeSpeed
import com.kachat.app.util.KaspaUnit

/**
 * A composer's message speeds (owner, 2026-12-08, iOS 7d3fc478: Normal, Fast, Priority and Edit
 * in the Network Fee panel, for a text's, a voice note's and an on-chain photo's fee). One per
 * chat screen; plain state, so the rules below are unit tested.
 *
 * - A text's speed is a scale priced from the real message when it goes (audit 2026-12-08 M6): on
 *   Android the send's fee rate is the network's times it ([FeeSpeed.rate]). A typed text fee is
 *   the composer's fee rate override (kept by the view model, as before), and lights no speed.
 * - A voice note's or photo's speed (or a whole fee typed for it, spread over its parts) is its
 *   own scale, capped at Priority's (M4).
 * - A speed whose fee passes 0.01 KAS (a text) or 1 KAS (a voice note, a photo) asks "Use a High
 *   Fee?" first ([askOrSet], [pendingHigh]); Send asks again for a text whose fee grew past it,
 *   unless already said yes to ([askAtSend], -3 M1, -4 L30).
 * - Cancel puts back what the panel found ([open], [cancel], L3); the lit speed follows what's set
 *   ([syncTier]): a refused question or a typed fee never leaves the wrong one lit (-2 M1, -3 L6).
 */
@Stable
class MessageFeeSpeeds {
    /** What the panel is about: the composer's text, its voice note, or its on-chain photo. */
    enum class Subject { TEXT, VOICE, PHOTO }

    var textScale by mutableStateOf(1.0)
    var voiceScale by mutableStateOf(1.0)
    var photoScale by mutableStateOf(1.0)

    /** The speed lit in the panel. A tap applies one; setting it from code never does. */
    var tier by mutableStateOf(FeeTier.NORMAL)

    /** The Network Fee panel is up, in the keyboard's place. */
    var showPanel by mutableStateOf(false)

    /** A speed waiting for "Use a High Fee?", and what it's for. */
    var pendingHigh by mutableStateOf<Pair<Subject, Double>?>(null)
        private set

    /** The text speed already said yes to: Send doesn't ask about it again (audit 2026-12-08-3 M1). */
    var acceptedTextScale: Double? = null
        private set

    /** The question came from Send: "Use It" sends. */
    var highFeeFromSend = false
        private set

    private class Snapshot(val tier: FeeTier, val typedRate: Long?, val text: Double, val voice: Double, val photo: Double)

    private var snapshot: Snapshot? = null

    /** The scale [subject] goes at; 0 for a typed text fee (no speed names it). */
    fun scaleOf(subject: Subject, typed: Boolean): Double = when (subject) {
        Subject.PHOTO -> photoScale
        Subject.VOICE -> voiceScale
        Subject.TEXT -> if (typed) 0.0 else textScale
    }

    /** No speed names what's set (a typed fee, Edit spread over a note's parts): none is lit (audit 2026-12-08-3 L6). */
    fun isCustom(subject: Subject, typed: Boolean): Boolean = FeeSpeed.multiplierOf(scaleOf(subject, typed)) == null

    /** The speed lit, from what's set (L3). */
    fun syncTier(subject: Subject, typed: Boolean) {
        val multiplier = FeeSpeed.multiplierOf(scaleOf(subject, typed)) ?: return
        val lit = FeeTier.entries.firstOrNull { it.multiplier == multiplier } ?: return
        if (lit != tier) tier = lit
    }

    /** The panel opens: what's set now is what Cancel puts back. [typedRate]: the typed text fee rate. */
    fun open(subject: Subject, typedRate: Long?) {
        // the lit speed follows what's set before it's kept, so Cancel puts back the one that names it
        syncTier(subject, typedRate != null)
        snapshot = Snapshot(tier, typedRate, textScale, voiceScale, photoScale)
        showPanel = true
    }

    /** Done. */
    fun close() {
        snapshot = null
        showPanel = false
    }

    /** Cancel: what was set before the panel opened; [restoreTyped] puts the typed text fee back. */
    fun cancel(restoreTyped: (Long?) -> Unit) {
        snapshot?.let { snap ->
            textScale = snap.text
            voiceScale = snap.voice
            photoScale = snap.photo
            tier = snap.tier
            restoreTyped(snap.typedRate)
        }
        close()
    }

    fun set(subject: Subject, scale: Double) {
        when (subject) {
            Subject.PHOTO -> photoScale = scale
            Subject.VOICE -> voiceScale = scale
            Subject.TEXT -> textScale = scale
        }
    }

    /**
     * A speed (or a whole media fee typed, as its scale), capped at Priority's; one costing more
     * than 1 KAS (0.01 KAS for a text) asks first (audit 2026-12-08 M4). [baseSompi]: what the
     * speed multiplies, the subject's own fee at the network's rate. True when it was set.
     */
    fun askOrSet(subject: Subject, scale: Double, baseSompi: Long?): Boolean {
        val clamped = FeeSpeed.clamp(scale)
        if (baseSompi != null && FeeSpeed.asksAbove(baseSompi, clamped, isMedia = subject != Subject.TEXT)) {
            pendingHigh = subject to clamped
            return false
        }
        set(subject, clamped)
        return true
    }

    /** A photo's quality picked after a speed: asked again when the new quality's fee passes 1 KAS
     *  (audit 2026-12-08-2 M3). True when it asked (the speed went back to Normal meanwhile). */
    fun askForPhotoQuality(baseSompi: Long?): Boolean {
        if (!FeeSpeed.isFaster(photoScale) || baseSompi == null || !FeeSpeed.needsConfirm(baseSompi, photoScale)) return false
        pendingHigh = Subject.PHOTO to photoScale
        photoScale = 1.0
        return true
    }

    /** "Use It" for [pending] (read when the question showed: [HighFeeQuestion]'s `onDone`, which
     *  [dismissHigh]s, runs first): the speed is set; a text's is said yes to, by its speed, so an
     *  estimate landing meanwhile doesn't ask again (audit 2026-12-08-3 M1, -4 L30). */
    fun accept(pending: Pair<Subject, Double>, typed: Boolean) {
        val (subject, scale) = pending
        set(subject, scale)
        if (subject == Subject.TEXT) acceptedTextScale = scale
        syncTier(subject, typed)
    }

    /** "Use a High Fee?" went without Use It: nothing changes, and the lit speed is what's set. */
    fun dismissHigh(subject: Subject, typed: Boolean) {
        highFeeFromSend = false
        pendingHigh = null
        syncTier(subject, typed)
    }

    /**
     * Send of a text: its speed's fee ([feeSompi], at that speed) grew past 0.01 KAS with the text,
     * and wasn't said yes to: asked before anything is cleared, so the text stays (audit
     * 2026-12-08-2 M3, -3 M2); true then, and nothing is sent. Otherwise what was said yes to is
     * spent with this send.
     */
    fun askAtSend(feeSompi: Long?): Boolean {
        if (FeeSpeed.sendAsks(feeSompi, textScale, acceptedTextScale)) {
            pendingHigh = Subject.TEXT to textScale
            highFeeFromSend = true
            textScale = 1.0
            return true
        }
        acceptedTextScale = null
        return false
    }

    /** The text's speed, taken by its send: the next one starts at Normal. */
    fun takeTextScale(): Double {
        val scale = textScale
        textScale = 1.0
        tier = FeeTier.NORMAL
        return scale
    }

    /** The voice note's speed, taken by its send. */
    fun takeVoiceScale(): Double {
        val scale = voiceScale
        voiceScale = 1.0
        tier = FeeTier.NORMAL
        return scale
    }

    /** The photo's speed, taken by its send. */
    fun takePhotoScale(): Double {
        val scale = photoScale
        photoScale = 1.0
        tier = FeeTier.NORMAL
        return scale
    }

    /** A typed text fee was accepted: it replaces the speed (only then, audit 2026-12-08-2 L2). */
    fun typedFeeAccepted() {
        textScale = 1.0
    }

    /** A voice note started or ended: the text's and the note's speeds start over. */
    fun voiceChanged() {
        voiceScale = 1.0
        textScale = 1.0
        tier = FeeTier.NORMAL
    }

    /** The photo was sent or taken away (audit 2026-12-08 L3). */
    fun photoCleared() {
        photoScale = 1.0
        tier = FeeTier.NORMAL
    }

    /** Another chat on the same screen: nothing of this one's speeds or questions goes with it
     *  (audit 2026-12-08 L8, -4 M5). */
    fun reset() {
        textScale = 1.0
        voiceScale = 1.0
        photoScale = 1.0
        tier = FeeTier.NORMAL
        pendingHigh = null
        acceptedTextScale = null
        highFeeFromSend = false
        close()
    }
}

/** An on-chain photo's quality over it, a tap to change it (owner, 2026-12-08, iOS 7d3fc478
 *  `photoQualityPill`); its fee pill sits beside it. */
@Composable
fun PhotoQualityPill(tier: com.kachat.app.util.PhotoTier?, modifier: Modifier = Modifier, onTap: () -> Unit) {
    val label = stringResource(
        when (tier ?: com.kachat.app.util.PhotoTier.LOW) {
            com.kachat.app.util.PhotoTier.HIGH -> R.string.photo_quality_high
            com.kachat.app.util.PhotoTier.MEDIUM -> R.string.photo_quality_medium
            com.kachat.app.util.PhotoTier.LOW -> R.string.photo_quality_low
        }
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier
            .sendKaspaGlass(14.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onTap)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(label, color = KaspaTeal, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(12.dp))
    }
}

/**
 * The Network Fee panel under a composer, the keyboard's size (owner, 2026-12-08, iOS 7d3fc478
 * `messageFeeStep` / `feePanel`): the speeds and the fee, its Edit opening the fee keypad, Cancel
 * putting back what was set and Done keeping it. [feeSompi] is the fee now (at the speed), null
 * while unknown; [minimumSompi] is what the speeds multiply, the keypad's minimum.
 */
@Composable
fun MessageFeePanel(
    feeTier: FeeTier,
    isCustomFee: Boolean,
    isEstimatingFee: Boolean,
    feeSompi: Long?,
    minimumSompi: Long?,
    onTierTapped: (FeeTier) -> Unit,
    onTyped: (Long) -> Unit,
    onCancel: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    val title = stringResource(R.string.network_fee)
    val density = LocalDensity.current
    // fixed heights: very large text would cut Done off (audit 2026-12-08-2 L30)
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.3f))) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(KeyboardHeightMemory.panelHeight())
                .clipToBounds()
                .background(LocalAppColors.current.background)
                // TalkBack hears the panel come up (L30)
                .semantics { paneTitle = title },
        ) {
            if (editing) {
                SendFeeEditorScreen(
                    draft = draft,
                    onDraftChange = { draft = it },
                    onCancel = { editing = false },
                    onConfirm = { typed ->
                        editing = false
                        onTyped(typed)
                    },
                    minimumSompi = minimumSompi,
                )
            } else {
                BackHandler(onBack = onCancel)
                SendStepScreen(
                    title = title,
                    onCancel = onCancel,
                    canContinue = true,
                    continueTitle = stringResource(R.string.done),
                    onContinue = onDone,
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp)
                            .padding(top = 6.dp),
                    ) {
                        SendFeeControls(
                            feeTier = feeTier,
                            onFeeTierChange = onTierTapped,
                            isEditingFee = false,
                            customFeeText = "",
                            onCustomFeeTextChange = {},
                            isEstimatingFee = isEstimatingFee,
                            feeText = feeSompi?.let { "${KaspaUnit.plain(it)} ${KaspaUnit.symbol}" },
                            onStartEditing = {},
                            onCommit = {},
                            showsCoinControl = false,
                            onEditFee = {
                                feeSompi?.let {
                                    draft = KaspaUnit.plain(it)
                                    editing = true
                                }
                            },
                            isCustomFee = isCustomFee,
                            alwaysFull = true, // opened to pick one (iOS f4e704f4)
                        )
                    }
                }
            }
            HorizontalDivider(modifier = Modifier.align(Alignment.TopCenter), color = LocalAppColors.current.textSecondary.copy(alpha = 0.2f))
        }
    }
}
