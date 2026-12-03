package com.kachat.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.MiscellaneousServices
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.kachat.app.R
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.viewmodels.WalletViewModel

/**
 * "App Settings" reached from the accounts screen's top-right gear (no active account) — Android
 * port of iOS's `AppSettingsView` (OnboardingView's gearshape sheet). Contains ONLY the app-wide
 * settings tier: Appearance (theme/language/currency), Security (the biometric toggles,
 * device-global) and Advanced (connection, explorer, Diagnostics, Testnet). Everything account-specific (chats,
 * contacts, storage, chat history, notifications, danger zone) is deliberately absent.
 *
 * Every leaf page is the SAME composable the in-account Settings navigates to
 * ([LanguageSettingsScreen], [CurrencySettingsScreen], [ConnectionSettingsScreen]) or a shared
 * item-row composable extracted from the in-account
 * screen ([SecuritySettingsItems], [DiagnosticsSettingsSections]) — one source of truth. The
 * category pages here only add the hub chrome around them.
 */
@Composable
fun AppSettingsHubScreen(
    onBack: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenSecurity: () -> Unit,
    onOpenAdvanced: () -> Unit,
) {
    AppSettingsPageScaffold(title = stringResource(R.string.app_settings), onBack = onBack) {
        Surface(
            color = LocalAppColors.current.surface,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                SettingsNavigationItem(stringResource(R.string.appearance), Icons.Outlined.Brush, onClick = onOpenAppearance)
                SettingsDivider(inset = IosRowTextInset)
                SettingsNavigationItem(stringResource(R.string.security), com.kachat.app.ui.theme.IosSymbols.LockShield, onClick = onOpenSecurity)
                SettingsDivider(inset = IosRowTextInset)
                SettingsNavigationItem(stringResource(R.string.a51settings_advanced), Icons.Outlined.MiscellaneousServices, onClick = onOpenAdvanced)
            }
        }
        Spacer(Modifier.height(IosFormSectionGap))
    }
}

/**
 * App-wide Appearance page (iOS AppSettingsView's appCustomizationPage): the Theme /
 * Language / Currency pickers alone - the in-account page's account-tier rows (Show Fee
 * Estimate, Show Profile Badge, Kaspa Hub) are not here. Language and Currency are menus in the row now, as on iOS, so
 * the two navigation callbacks are no longer used; they stay for the callers' sake.
 */
@Composable
fun AppAppearanceScreen(
    onBack: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onNavigateToLanguage: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onNavigateToCurrency: () -> Unit,
    walletViewModel: WalletViewModel = hiltViewModel(),
) {
    AppSettingsPageScaffold(title = stringResource(R.string.appearance), onBack = onBack) {
        SettingsFormSection(title = null, first = true) {
            AppWideCustomizationPickers(walletViewModel)
        }
    }
}

/** App-wide Security page — same rows as in-account Settings > Account via [SecuritySettingsItems]. */
@Composable
fun AppSecurityScreen(
    onBack: () -> Unit,
    walletViewModel: WalletViewModel = hiltViewModel(),
) {
    AppSettingsPageScaffold(title = stringResource(R.string.security), onBack = onBack) {
        SettingsFormSection(title = stringResource(R.string.security)) {
            SecuritySettingsItems(walletViewModel = walletViewModel)
        }
    }
}

/** App-wide Advanced page - same sections as in-account Settings > Advanced (iOS a512e744). */
@Composable
fun AppAdvancedScreen(
    onBack: () -> Unit,
    onOpenConnectionSettings: () -> Unit,
    onOpenExplorer: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    chatViewModel: com.kachat.app.viewmodels.ChatViewModel = hiltViewModel(),
) {
    val explorer by chatViewModel.kaspaExplorer.collectAsState()
    AppSettingsPageScaffold(title = stringResource(R.string.a51settings_advanced), onBack = onBack) {
        AdvancedSettingsSections(
            explorerName = explorer.displayName,
            onOpenConnectionSettings = onOpenConnectionSettings,
            onOpenExplorer = onOpenExplorer,
            onOpenDiagnostics = onOpenDiagnostics,
        )
    }
}

/** App-wide Diagnostics page — the same sections as in-account Settings > Advanced > Diagnostics via [DiagnosticsSettingsSections]. */
@Composable
fun AppDiagnosticsScreen(onBack: () -> Unit) {
    AppSettingsPageScaffold(title = stringResource(R.string.diagnostics), onBack = onBack) {
        DiagnosticsSettingsSections()
    }
}

/** Shared chrome for the App Settings hub and its category pages — the same iOS Form page the
 *  in-account Settings pages use ([SettingsFormPage]: inline bar with the back chevron on the
 *  left, the title centred, sections spaced as iOS spaces them). */
@Composable
private fun AppSettingsPageScaffold(
    title: String,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    SettingsFormPage(title = title, onBack = onBack) {
        content()
    }
}
