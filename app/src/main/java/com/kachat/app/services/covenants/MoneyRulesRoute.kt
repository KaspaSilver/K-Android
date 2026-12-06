package com.kachat.app.services.covenants

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Covenants asked for by a tapped notification, maybe before Wallet was there to open it (iOS bbb15042
 * `MoneyRulesRoute`). The shell shows Wallet; Wallet opens Covenants and sets this back to false.
 */
object MoneyRulesRoute {
    val pending = MutableStateFlow(false)
}
