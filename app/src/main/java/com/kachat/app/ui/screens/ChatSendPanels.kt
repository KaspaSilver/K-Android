package com.kachat.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.kachat.app.ui.components.KeyboardHeightMemory
import com.kachat.app.ui.theme.LocalAppColors

/**
 * A 1:1 chat's open Kaspa Gift panel, for the chat (iOS 7d3fc478 `GiftSendGuard`, audit 2026-12-08-5 H1, M3, M4): whether
 * its send (the address check included) runs. While it does, the panel stays: the message field, another Send panel and a
 * second gift wait for it ([SpendingAddressSendFlow] sets it; a send that ends with the panel gone says so itself).
 */
@Stable
class GiftSendGuard {
    /** A send, its address check included, runs. */
    var isSending by mutableStateOf(false)
}

/**
 * A 1:1 chat's Send panel where the keyboard would be (owner, 2026-12-08, iOS 7d3fc478 `paymentPanel`, `tokenSendPanel`,
 * `giftPanel`): a little over the keyboard's height (`KeyboardHeightMemory.panelHeight + 48`), the app's background, a divider
 * on top, sliding up from the bottom on a spring while the messages stay in view above. Very large text is held at the
 * size the slim steps fit (iOS `.dynamicTypeSize(...xxLarge)`, as [MessageFeePanel]).
 */
@Composable
fun ChatSendPanel(visible: Boolean, content: @Composable () -> Unit) {
    // iOS .spring(response: 0.35, dampingFraction: 0.9)
    val slide = spring<IntOffset>(dampingRatio = 0.9f, stiffness = 320f)
    val fade = spring<Float>(dampingRatio = 0.9f, stiffness = 320f)
    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(slide) { it } + fadeIn(fade),
        exit = slideOutVertically(slide) { it } + fadeOut(fade),
    ) {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.3f))) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(KeyboardHeightMemory.panelHeight() + 48.dp)
                    .clipToBounds()
                    .background(LocalAppColors.current.background),
            ) {
                content()
                HorizontalDivider(modifier = Modifier.align(Alignment.TopCenter), color = LocalAppColors.current.textSecondary.copy(alpha = 0.2f))
            }
        }
    }
}
