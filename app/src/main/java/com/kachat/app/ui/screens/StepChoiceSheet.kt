package com.kachat.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors

/**
 * A first step that slides up as a full-height sheet, as Send's "What are you sending?" (iOS
 * 5d9bb760 `StepChoiceSheet`, owner 2026-12-01: Receive, Swap and Buy open the same way): the
 * [title] in the step header, the big [question], the choices ([content]), and Cancel pinned at
 * the bottom. Drawn inside an [IosFullSheet]; [onCancel] is that sheet's close.
 */
@Composable
fun StepChoiceSheet(
    title: String,
    question: String,
    onCancel: () -> Unit,
    /** A choice after another choice (Receive > Kaspa's address, iOS 1b1327c7): Back to the one before. */
    onBack: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().background(LocalAppColors.current.background)) {
        SendStepHeader(title, onBack = onBack)
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 12.dp, bottom = 24.dp),
        ) {
            SendStepQuestion(question)
            content()
        }
        SheetPinnedCapsuleButton(stringResource(R.string.cancel), onClick = onCancel)
    }
}

/**
 * The capsule pinned at a sheet's bottom on the bar (iOS `.safeAreaInset(edge: .bottom)` with a
 * 56-high `.regularMaterial` capsule and an accent hairline): [StepChoiceSheet]'s Cancel, Wallet's
 * Receive sheet's Done (iOS 5d9bb760), which has no bar of its own: [onQrScreen] (iOS 709ab132).
 */
@Composable
fun SheetPinnedCapsuleButton(title: String, onClick: () -> Unit, onQrScreen: Boolean = false) {
    val colors = LocalAppColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            // iOS's .bar: a shade apart from the sheet behind it
            .background(if (onQrScreen) Color.Transparent else if (colors.isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.03f))
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .clip(CircleShape)
                .background(colors.surface)
                .border(1.dp, KaspaTeal.copy(alpha = 0.35f), CircleShape)
                .clickable(role = Role.Button, onClick = onClick),
        ) {
            Text(title, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
