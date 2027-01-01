package com.kachat.app.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.kachat.app.R
import com.kachat.app.util.KaspaUnit

/**
 * "Use a High Fee?" as the app's panel, never a system alert (iOS 7d3fc478 `highFeeQuestion`, audit 2026-12-08-4 L28).
 * Shown while [isPresented]; [onDone] clears what it was about, and runs for every way it goes: Use It, Cancel, a tap
 * outside, and a refused presentation (another panel up, a hidden Kaspa Hub section), which is a Cancel, so the question
 * never stays pending unseen (audit 2026-12-08-5 L15). [onUse] runs after it for Use It only.
 */
@Composable
fun HighFeeQuestion(isPresented: Boolean, note: String, onDone: () -> Unit, onUse: () -> Unit) {
    PanelQuestion(
        question = if (isPresented) PanelMenu.Question(stringResource(R.string.use_a_high_fee), note) else null,
        choices = listOf(
            FloatingActionItem(stringResource(R.string.use_it), Icons.Default.Check, action = onUse),
            FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close),
        ),
        onDone = onDone,
    )
}

/** "Fee Too High" as the app's panel (iOS 7d3fc478 `feeTooHighNotice`, audit 2026-12-08-4 L28). */
@Composable
fun FeeTooHighNotice(isPresented: Boolean, onDone: () -> Unit) {
    PanelNotice(
        stringResource(R.string.fee_too_high),
        if (isPresented) KaspaUnit.label(stringResource(R.string.a_message_fee_can_be_at_most_1_kas)) else null,
        onDone,
    )
}

/** "Edit Too Long": how long an edit may be, and how long this one ([text]) is; null shows nothing. The words stay in the
 *  composer (iOS 02665da9 `MessageEditCodec.fits`, audit 2027-01-01: past the limit the end was cut off without a word). */
@Composable
fun EditTooLongNotice(text: String?, onDone: () -> Unit) {
    val numbers = java.text.NumberFormat.getIntegerInstance(androidx.compose.ui.platform.LocalConfiguration.current.locales[0])
    PanelNotice(
        stringResource(R.string.s57_edit_too_long),
        text?.let {
            stringResource(
                R.string.s57_edit_too_long_body,
                numbers.format(com.kachat.app.util.MessageEdit.MAX_LENGTH), numbers.format(com.kachat.app.util.MessageEdit.length(it)),
            )
        },
        onDone,
    )
}
