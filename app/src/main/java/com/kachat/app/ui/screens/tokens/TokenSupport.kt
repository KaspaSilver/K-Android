package com.kachat.app.ui.screens.tokens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Small shared pieces (iOS `Views/Tokens/TokenSupport.swift`), ported with kUSDT, which left K with
// Trestly (iOS cf8b57dd); these stayed.

/**
 * A bare `kaspa:` / `kaspatest:` address in upper case ("KASPA:QR...", what a compact QR code
 * carries) in lower case: bech32 is case-insensitive, but only in one case, so mixed case stays
 * as typed and fails the check. Anything else (a name, a link with a query) is returned as is
 * (iOS `lowercasedKaspaAddress`).
 */
fun lowercasedKaspaAddress(text: String): String {
    val lower = text.lowercase()
    if (!(lower.startsWith("kaspa:") || lower.startsWith("kaspatest:")) || text.contains('?')) return text
    val colon = text.indexOf(':')
    if (colon < 0) return text
    val payload = text.substring(colon + 1)
    return if (payload == payload.uppercase() || payload == payload.lowercase()) lower else text
}

/** The tokens a payment bubble saved before kUSDT left K may name (iOS cf8b57dd
 *  `PaymentCardParts.legacyTokenSymbols`). */
val LEGACY_TOKEN_SYMBOLS: List<String> = listOf("kUSDT")

/**
 * The token a payment bubble's text names ("Sent 12.50 kUSDT", Send Dollars until Trestly closed;
 * iOS cf8b57dd `PaymentCardParts.tokenSymbol`): its symbol stands in for Kaspa's. Null for a Kaspa
 * payment. A token row is stored with no `amountSompi`, so only its text says what it is - never KAS.
 */
fun paymentCardTokenSymbol(content: String?): String? {
    if (content == null || content.length > 512) return null
    val words = content.split(" — ").first().split(Regex("\\s+"))
    return LEGACY_TOKEN_SYMBOLS.firstOrNull { it in words }
}

/** USDT green, the old token mark's colour. */
private val LegacyTokenGreen = Color(0xFF26A17B)

/**
 * A dollar token payment's mark on a bubble saved before kUSDT left (iOS cf8b57dd
 * `LegacyTokenPaymentIcon`): a white dollar sign on a green circle.
 */
@Composable
fun LegacyTokenPaymentIcon(size: Dp = 40.dp, modifier: Modifier = Modifier) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(LegacyTokenGreen)
            .clearAndSetSemantics { },
    ) {
        Icon(Icons.Filled.AttachMoney, contentDescription = null, tint = Color.White, modifier = Modifier.size(size * 0.6f))
    }
}
