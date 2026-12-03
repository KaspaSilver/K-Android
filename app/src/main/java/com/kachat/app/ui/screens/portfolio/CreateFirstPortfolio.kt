package com.kachat.app.ui.screens.portfolio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.ui.screens.SheetBarButton
import com.kachat.app.ui.screens.SheetNavBar
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.tr

/**
 * The floating + with no portfolio (every one deleted, iOS 5213b7a2, owner 2026-12-01): name one
 * first, then the +'s choices open on it. iOS's `createFirstPortfolioSheet`: Cancel, "Create a
 * Portfolio", Create (semibold, off while the name is blank), the name field and its footer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateFirstPortfolioSheet(
    name: String,
    onNameChange: (String) -> Unit,
    onCancel: () -> Unit,
    onCreate: (String) -> Unit,
) {
    val trimmed = name.trim()
    com.kachat.app.ui.theme.IosSheetColors(grouped = true) {
        val colors = LocalAppColors.current
        ModalBottomSheet(
            scrimColor = com.kachat.app.ui.theme.IosSheetScrim,
            shape = com.kachat.app.ui.theme.IosSheetShape,
            tonalElevation = com.kachat.app.ui.theme.IosSheetTonalElevation,
            windowInsets = androidx.compose.foundation.layout.WindowInsets.statusBars,
            onDismissRequest = onCancel,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.background,
        ) {
            Column(Modifier.navigationBarsPadding().padding(bottom = 24.dp)) {
                SheetNavBar(
                    title = stringResource(R.string.portfolio46_create_a_portfolio),
                    leading = { SheetBarButton(tr(R.string.kp_cancel_77dfd), onClick = onCancel) },
                    trailing = {
                        SheetBarButton(
                            tr(R.string.kp_create_6e157),
                            onClick = { if (trimmed.isNotEmpty()) onCreate(trimmed) },
                            enabled = trimmed.isNotEmpty(),
                            emphasized = true,
                        )
                    },
                )
                CreateFirstPortfolioFields(name = name, onNameChange = onNameChange)
            }
        }
    }
}

/**
 * Add to Portfolio's first step with no portfolio (iOS 5213b7a2 `createFirstPortfolio`): name one,
 * and the details step opens on it.
 */
@Composable
fun CreateFirstPortfolioSection(
    name: String,
    onNameChange: (String) -> Unit,
    onCreate: (String) -> Unit,
) {
    val colors = LocalAppColors.current
    val trimmed = name.trim()
    Column {
        // iOS's section header
        Text(
            stringResource(R.string.portfolio46_create_a_portfolio),
            color = colors.textSecondary,
            fontSize = 13.sp,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        com.kachat.app.ui.theme.IosTextField(
            value = name,
            onValueChange = onNameChange,
            label = { Text(tr(R.string.kp_portfolio_name_6d123)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Box(
            modifier = Modifier
                .padding(top = 10.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(colors.surface)
                .clickable(enabled = trimmed.isNotEmpty()) { onCreate(trimmed) }
                .padding(14.dp),
        ) {
            Text(
                stringResource(R.string.portfolio46_create_portfolio),
                color = if (trimmed.isNotEmpty()) KaspaTeal else colors.textSecondary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        // iOS's section footer
        Text(
            stringResource(R.string.portfolio46_no_portfolio_yet),
            color = colors.textSecondary,
            fontSize = 13.sp,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/** The name field and its footer, as iOS's one-section Form. */
@Composable
private fun CreateFirstPortfolioFields(name: String, onNameChange: (String) -> Unit) {
    val colors = LocalAppColors.current
    Column(Modifier.padding(horizontal = 20.dp)) {
        com.kachat.app.ui.theme.IosTextField(
            value = name,
            onValueChange = onNameChange,
            label = { Text(tr(R.string.kp_portfolio_name_6d123)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            stringResource(R.string.portfolio46_no_portfolio_yet),
            color = colors.textSecondary,
            fontSize = 13.sp,
            modifier = Modifier.padding(top = 6.dp, start = 4.dp),
        )
    }
}
