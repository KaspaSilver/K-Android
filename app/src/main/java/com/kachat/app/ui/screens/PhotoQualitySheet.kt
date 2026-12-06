package com.kachat.app.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.kachat.app.R
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.components.PanelMenu
import com.kachat.app.ui.components.PanelQuestion
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.PhotoTier
import java.text.NumberFormat

/**
 * Send-time quality for an on-chain photo, 1:1 and groups (iOS 7c5c22e3 `PhotoQualitySheet`):
 * High (up to 1 KAS), Medium (up to 0.5 KAS), Low (up to 0.1 KAS) - [PhotoTier], MESSAGING.md
 * "Photos: quality tiers and multi-part photos". Each row shows its budget until the photo has
 * been compressed for it, then the fee that photo will cost ([fees]). The Nextcloud route never
 * shows this.
 *
 * [isGif]: "GIF Quality" for an animated GIF, whose tiers are GIFs (iOS d7c56280 `title`).
 * The app's panel, not a half sheet, Cancel last (iOS 5d533a44 `PhotoQualitySheet.choices`, owner 2026-12-05).
 */
@Composable
fun PhotoQualitySheet(
    fees: Map<PhotoTier, Long>,
    isGif: Boolean = false,
    onChoose: (PhotoTier) -> Unit,
    onDismiss: () -> Unit,
) {
    val choices = PhotoTier.values().map { tier ->
        FloatingActionItem(
            title = stringResource(
                when (tier) {
                    PhotoTier.HIGH -> R.string.photo_quality_high
                    PhotoTier.MEDIUM -> R.string.photo_quality_medium
                    PhotoTier.LOW -> R.string.photo_quality_low
                }
            ),
            icon = when (tier) {
                PhotoTier.HIGH -> Icons.Filled.Photo
                PhotoTier.MEDIUM -> Icons.Outlined.Photo
                PhotoTier.LOW -> Icons.Filled.Image
            },
            hint = photoTierFeeLabel(fees[tier] ?: tier.budgetSompi),
            showsHint = true,
        ) { onChoose(tier) }
    } + FloatingActionItem(stringResource(R.string.cancel), Icons.Filled.Close, startsGroup = true)
    PanelQuestion(
        question = PanelMenu.Question(stringResource(if (isGif) R.string.gif_quality else R.string.photo_quality), ""),
        choices = choices,
        onDone = onDismiss,
    )
}

/**
 * "(~1 KAS)": two decimals (0.9912 -> 0.99, 0.4975 -> 0.5, 0.0977 -> 0.1); below 0.01, two
 * significant digits, so a tiny fee never reads as 0. Language-neutral, as on iOS.
 */
fun photoTierFeeLabel(sompi: Long): String {
    val kas = sompi / 100_000_000.0
    val formatter = NumberFormat.getNumberInstance()
    val text = if (kas > 0 && kas < 0.01) {
        val rounded = java.math.BigDecimal(kas).round(java.math.MathContext(2))
        formatter.maximumFractionDigits = maxOf(0, rounded.scale())
        formatter.format(rounded.toDouble())
    } else {
        formatter.minimumFractionDigits = 0
        formatter.maximumFractionDigits = 2
        formatter.format(kas)
    }
    return KaspaUnit.label("(~$text KAS)")
}
