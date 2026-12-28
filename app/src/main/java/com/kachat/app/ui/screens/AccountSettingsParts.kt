package com.kachat.app.ui.screens

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.services.accountString
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.components.PanelMenu
import com.kachat.app.ui.components.PanelQuestion
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.authenticateWithDeviceCredential
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface AccountSettingsDeps {
    fun walletManager(): com.kachat.app.services.WalletManager
}

/**
 * Settings > Account > Extended Public Key (iOS 5.6, owner 2026-12-15): the account's kpub as a QR, behind the seed's
 * biometric gate, the prompt naming the extended public key ([AccountKpubSheet]).
 */
@Composable
internal fun ExtendedPublicKeySection(biometricSeedPhraseEnabled: Boolean) {
    val context = LocalContext.current
    var showKpub by remember { mutableStateOf(false) }
    val walletManager = remember(context) {
        EntryPointAccessors.fromApplication(context.applicationContext, AccountSettingsDeps::class.java).walletManager()
    }
    SettingsFormSection(title = null) {
        SettingsActionItem(
            stringResource(R.string.wo56_kpub_title),
            com.kachat.app.ui.theme.IosSymbols.Eye,
            KaspaTeal,
            labelColor = LocalAppColors.current.textPrimary,
        ) {
            if (biometricSeedPhraseEnabled) {
                context.authenticateWithDeviceCredential(
                    title = context.getString(R.string.wo56_kpub_unlock),
                    onSuccess = { showKpub = true },
                )
            } else {
                showKpub = true
            }
        }
    }
    if (showKpub) AccountKpubSheet(walletManager = walletManager, onDismiss = { showKpub = false })
}

/**
 * Under Settings' rows (iOS 5.6): a wallet-only account's Log Out, Profile's on a social account, asked in the app's
 * panel; then the app's version, under everything (owner, 2026-12-14).
 */
@Composable
internal fun SettingsHubFooter(walletOnly: Boolean, onLogOut: () -> Unit) {
    val colors = LocalAppColors.current
    if (walletOnly) {
        var askLogOut by remember { mutableStateOf(false) }
        val haptic = com.kachat.app.util.rememberHaptics()
        androidx.compose.material3.Surface(
            color = colors.surface,
            shape = androidx.compose.foundation.shape.RoundedCornerShape(26.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            SettingsActionItem(stringResource(R.string.log_out), Icons.AutoMirrored.Outlined.Logout, colors.danger) {
                haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                askLogOut = true
            }
        }
        PanelQuestion(
            question = if (askLogOut) PanelMenu.Question(
                stringResource(R.string.log_out),
                accountString(R.string.signs_out_of_this_account_wallet_and),
            ) else null,
            choices = listOf(
                FloatingActionItem(stringResource(R.string.log_out), Icons.AutoMirrored.Outlined.Logout, isDestructive = true, action = onLogOut),
                FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close, hint = stringResource(R.string.leave_everything_as_it_is)),
            ),
            onDone = { askLogOut = false },
        )
    }
    Text(
        text = "K ${com.kachat.app.util.AppVersion.display}",
        color = colors.textSecondary,
        fontSize = 13.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    )
}

/**
 * Every notification, as a tab of a wallet-only account's dock (iOS 5.6 `AllNotificationsView(inDock: true)`):
 * Profile's bell otherwise. What comes in while it's on screen is seen.
 */
@Composable
fun WalletOnlyNotificationsTab(navController: androidx.navigation.NavController) {
    AllNotificationsSheet(navController = navController, onDismiss = {}, inDock = true)
}
