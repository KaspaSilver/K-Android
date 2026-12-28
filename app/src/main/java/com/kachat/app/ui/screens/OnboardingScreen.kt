package com.kachat.app.ui.screens

import android.app.Activity
import android.view.WindowManager
import androidx.compose.foundation.Image
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.kachat.app.R
import com.kachat.app.models.ImportAccountCandidate
import com.kachat.app.models.ImportAccountChoice
import com.kachat.app.services.WalletManager
import com.kachat.app.ui.components.panelMenuPress
import com.kachat.app.ui.theme.KaspaSubtext
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.CreateAccountSteps
import com.kachat.app.util.authenticateWithDeviceCredential
import com.kachat.app.viewmodels.WalletViewModel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * Main entry point for the onboarding flow.
 */
@Composable
fun OnboardingScreen(viewModel: WalletViewModel) {
    // A switch from Profile's account chip (iOS 8cb4c88e `switchToSavedAccount`) logged out to
    // here: the old account's tabs are gone, so its sign-in goes ahead and the new one gets new tabs.
    val pendingAccountSwitch by viewModel.pendingAccountSwitch.collectAsState()
    LaunchedEffect(pendingAccountSwitch) {
        if (pendingAccountSwitch != null) viewModel.finishPendingAccountSwitch()
    }
    val navController = rememberNavController()
    /** What the words being imported become (iOS 5.6 `ImportKindStep`), carried through the import's steps. */
    var importKind by rememberSaveable { mutableStateOf(com.kachat.app.services.AccountKind.SOCIAL.name) }
    NavHost(navController = navController, startDestination = "welcome") {
        composable("welcome") {
            WelcomeScreen(
                viewModel,
                onCreateWithPassphrase = {
                    viewModel.beginCreateWithPassphrase()
                    navController.navigate("passphrase_create")
                },
                onOpenAppSettings = { navController.navigate("app_settings") },
                onOpenSavedAccounts = { navController.navigate("saved_accounts") { launchSingleTop = true } },
                onNavigateToImport = {
                    // A stale SUCCESS/FAILED status left over from a previous import would
                    // otherwise fire ImportWalletScreen's success LaunchedEffect immediately on
                    // entry (this state lives in the singleton WalletViewModel, not the screen),
                    // silently logging into whatever account is currently active instead of
                    // letting the user type a new phrase.
                    viewModel.resetImportWalletState()
                    // What kind of account first (iOS 5.6, owner 2026-12-16), then the name: the wallet the words belong
                    // to is found on the passphrase step, so there is no source-wallet list (iOS da467165).
                    navController.navigate("import_kind")
                }
            )
        }
        // The accounts saved on this phone, on their own screen (iOS 5.6 `SavedAccountsView`, owner 2026-12-16).
        composable("saved_accounts") {
            SavedAccountsScreen(viewModel, onBack = { navController.popBackStack("welcome", inclusive = false) })
        }
        // Import Account's first question (iOS 5.6 `ImportKindStep`): everything, or the wallet alone.
        composable("import_kind") {
            ImportKindScreen(
                onBack = { navController.popBackStack() },
                onNext = { kind ->
                    importKind = kind.name
                    navController.navigate("import_name")
                },
            )
        }
        // Import Account (iOS dd0aab1, da467165): the name (the same screen as Create Account's
        // first step), the seed length, the words, then the passphrase, which finds the wallet.
        composable("import_name") {
            ImportNameScreen(
                onBack = { navController.popBackStack() },
                onNext = { name -> navController.navigate("import_length?name=${android.net.Uri.encode(name)}") }
            )
        }
        composable(
            "import_length?name={name}",
            arguments = listOf(androidx.navigation.navArgument("name") { defaultValue = "" })
        ) { backStackEntry ->
            val name = backStackEntry.arguments?.getString("name").orEmpty()
            ImportLengthScreen(
                onBack = { navController.popBackStack() },
                onNext = { count -> navController.navigate("import_wallet?name=${android.net.Uri.encode(name)}&count=$count") }
            )
        }
        composable(
            "import_wallet?name={name}&count={count}",
            arguments = listOf(
                androidx.navigation.navArgument("name") { defaultValue = "Imported Account" },
                androidx.navigation.navArgument("count") { type = androidx.navigation.NavType.IntType; defaultValue = 24 }
            )
        ) { backStackEntry ->
            ImportWalletScreen(
                viewModel,
                accountName = backStackEntry.arguments?.getString("name") ?: "Imported Account",
                initialWordCount = backStackEntry.arguments?.getInt("count") ?: 24,
                onBack = { navController.popBackStack() },
                // Seed validated + stashed by prepareImport(); the actual import happens on the
                // passphrase screen (which arms the Welcome Guide + logs in on success).
                onProceed = { navController.navigate("passphrase_import") },
                accountKind = runCatching { com.kachat.app.services.AccountKind.valueOf(importKind) }.getOrDefault(com.kachat.app.services.AccountKind.SOCIAL),
            )
        }
        composable("passphrase_create") {
            val createError by viewModel.createWalletError.collectAsState()
            // Nothing is shown or saved before the passphrase: leaving forgets the words, and a
            // step restored after the process was recreated starts from new ones.
            LaunchedEffect(Unit) { viewModel.ensureCreateWithPassphrase() }
            val abandon: () -> Unit = {
                navController.popBackStack()
                viewModel.abandonCreatedWallet()
            }
            BackHandler(onBack = abandon)
            PassphraseSetupScreen(
                mode = PassphraseMode.CREATE,
                errorMessage = createError,
                onDismissError = { viewModel.clearCreateWalletError() },
                onBack = abandon,
                previewAddress = { viewModel.previewChattingAddress(it) },
                previewBalance = { viewModel.previewAddressBalanceSompi(it) },
                // commitCreatedWallet() derives + saves with the passphrase, arms the guide, and
                // logs in (which swaps onboarding for the main shell).
                onProceed = { passphrase -> viewModel.commitCreatedWallet(passphrase) }
            )
        }
        composable("passphrase_import") {
            val importState by viewModel.importWalletState.collectAsState()
            CompositionLocalProvider(LocalOtherWalletSearch provides { viewModel.findPendingOtherFunds(it) }) {
            PassphraseSetupScreen(
                mode = PassphraseMode.IMPORT,
                isBusy = importState.status == WalletViewModel.ImportWalletStatus.IMPORTING,
                errorMessage = importState.errorMessage.takeIf {
                    importState.status == WalletViewModel.ImportWalletStatus.FAILED
                },
                onDismissError = { viewModel.resetImportWalletState() },
                onBack = { navController.popBackStack() },
                previewAddress = { viewModel.previewChattingAddress(it) },
                previewBalance = { viewModel.previewAddressBalanceSompi(it) },
                findAccounts = { viewModel.findPendingImportAccounts(it) },
                addressesAtZero = { viewModel.pendingImportAddressesAtZero(it) },
                onImportChoiceChange = { viewModel.setPendingImportChoice(it) },
                // commitImport() imports with the passphrase, arms the guide, and logs in on success.
                onProceed = { passphrase -> viewModel.commitImport(passphrase) },
                // coming in as a wallet-only account, which has no Chatting Address (iOS 5.6)
                isWalletOnly = importKind == com.kachat.app.services.AccountKind.WALLET_ONLY.name,
            )
            }
        }

        // App Settings (the gear on the accounts screen, matching iOS's gearshape sheet on
        // OnboardingView): ONLY the app-wide settings tier - Appearance/Security/Advanced -
        // every leaf reusing the exact screens the in-account Settings uses.
        composable("app_settings") {
            AppSettingsHubScreen(
                onBack = { navController.popBackStack() },
                onOpenAppearance = { navController.navigate("app_settings_appearance") },
                onOpenSecurity = { navController.navigate("app_settings_security") },
                onOpenAdvanced = { navController.navigate("app_settings_advanced") },
            )
        }
        composable("app_settings_appearance") {
            AppAppearanceScreen(
                onBack = { navController.popBackStack() },
                onNavigateToLanguage = { navController.navigate("app_settings_language") },
                onNavigateToCurrency = { navController.navigate("app_settings_currency") },
                walletViewModel = viewModel
            )
        }
        composable("app_settings_language") {
            LanguageSettingsScreen(onBack = { navController.popBackStack() })
        }
        composable("app_settings_currency") {
            CurrencySettingsScreen(onBack = { navController.popBackStack() }, walletViewModel = viewModel)
        }
        composable("app_settings_security") {
            AppSecurityScreen(
                onBack = { navController.popBackStack() },
                walletViewModel = viewModel
            )
        }
        // The same Advanced page as in-account Settings (iOS AdvancedSettingsPage): Connection
        // Settings, Kaspa Explorer, Diagnostics, the Testnet switch.
        composable("app_settings_advanced") {
            AppAdvancedScreen(
                onBack = { navController.popBackStack() },
                onOpenConnectionSettings = { navController.navigate("app_settings_connection_settings") },
                onOpenExplorer = { navController.navigate("app_settings_explorer") },
                onOpenDiagnostics = { navController.navigate("app_settings_diagnostics") },
            )
        }
        composable("app_settings_connection_settings") {
            ConnectionSettingsScreen(onBack = { navController.popBackStack() })
        }
        composable("app_settings_explorer") {
            KaspaExplorerSettingsScreen(onBack = { navController.popBackStack() })
        }
        composable("app_settings_diagnostics") {
            AppDiagnosticsScreen(onBack = { navController.popBackStack() })
        }
    }
}

@Composable
fun WelcomeScreen(
    viewModel: WalletViewModel,
    onCreateWithPassphrase: () -> Unit,
    onNavigateToImport: () -> Unit,
    onOpenAppSettings: () -> Unit = {},
    /** The saved accounts, on their own screen (iOS 5.6 `SavedAccountsView`, owner 2026-12-16). */
    onOpenSavedAccounts: () -> Unit = {},
) {
    // A little smaller logo with the fourth button (iOS 5.6).
    val hasSavedAccounts = viewModel.accounts.collectAsState().value.isNotEmpty()
    /** Advanced's two: with a passphrase, or the wallet alone (iOS 5.6). */
    var showAdvanced by remember { mutableStateOf(false) }
    Surface(
        color = KaChatSignInBackground,
        modifier = Modifier.fillMaxSize()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                // the K icon's soft glow, centered on the logo's part of the page (iOS 58cfbf6f)
                .drawBehind {
                    drawRect(
                        androidx.compose.ui.graphics.Brush.radialGradient(
                            colors = listOf(KSignInLogoGlow.copy(alpha = 0.16f), Color.Transparent),
                            center = androidx.compose.ui.geometry.Offset(size.width * 0.5f, size.height * 0.3f),
                            radius = size.width * 0.75f,
                        )
                    )
                }
        ) {
        // Top-right gear (matches iOS OnboardingView's gearshape toolbar button): app-wide
        // settings that make sense with no account active - see AppSettingsHubScreen.
        SheetBarIconButton(
            Icons.Outlined.Settings,
            stringResource(R.string.app_settings),
            onClick = onOpenAppSettings,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 8.dp, end = 20.dp),
            tint = LocalAppColors.current.textPrimary,
            iconSize = 22.dp,
        )
        // iOS keeps Create and Import 40 above the safe area: the navigation bar (gesture handle
        // or 3-button bar) is cleared first, then the 40 - a fixed chain, nothing swapped in.
        // At least the screen tall, its spacers taking what's spare; at the largest text sizes, where even two account
        // rows don't fit beside Create and Import, the page scrolls so nothing is out of reach (iOS 1c54aa68, audit
        // 2026-12-10-3 M19).
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 32.dp, end = 32.dp, top = 48.dp, bottom = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Someone new who came from a gift link: it's still there, and what to do for it (iOS
            // bbb15042). Under the gear's bar.
            val giftWaiting by com.kachat.app.services.covenants.KaspaGiftLinkRouter.pending.collectAsState()
            giftWaiting?.let { waiting ->
                // a solid card in the Create New Account button's color (iOS b5b43d9f: the tinted line could be missed)
                LinkWaitingCard(
                    link = waiting,
                    modifier = Modifier.statusBarsPadding().padding(top = 12.dp, bottom = 8.dp),
                )
            }
            // Top spacer to help center the middle content
            Spacer(modifier = Modifier.weight(1f))

            val hasWallet by viewModel.hasWallet.collectAsState()
            val accounts by viewModel.accounts.collectAsState()

            // The K globe (the app icon's mark), glowing like the icon, over the motto (iOS
            // 58cfbf6f). Smaller when saved accounts share the page, so Create and Import keep
            // their room. The motto stays either way: it is what the screen is.
            // a little smaller with a fourth button, so a short phone shows it all (iOS 5.6)
            val logoSize = if (hasSavedAccounts) 112.dp else 132.dp
            val glowRadius = 28.dp
            Box(contentAlignment = Alignment.Center) {
                // iOS draws a shadow from the globe's own shape; the globe is round, so a soft
                // circle behind it is the same glow on every Android version.
                Box(
                    Modifier
                        .size(logoSize + glowRadius * 2)
                        .drawBehind {
                            val r = size.minDimension / 2f
                            drawCircle(
                                androidx.compose.ui.graphics.Brush.radialGradient(
                                    0f to KSignInLogoGlow.copy(alpha = 0.45f),
                                    (logoSize.toPx() / 2f) / r to KSignInLogoGlow.copy(alpha = 0.45f),
                                    1f to Color.Transparent,
                                    center = center,
                                    radius = r,
                                ),
                                radius = r,
                            )
                        }
                )
                Image(
                    painter = painterResource(id = R.drawable.k_logo),
                    contentDescription = "K",
                    modifier = Modifier.size(logoSize)
                )
            }

            Spacer(modifier = Modifier.height(20.dp))
            Text(
                text = stringResource(R.string.k_motto),
                style = MaterialTheme.typography.bodyLarge,
                color = KaspaSubtext,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.weight(1f))

            val isCreatingAccount by viewModel.isCreatingAccount.collectAsState()
            val createAccountError by viewModel.createAccountError.collectAsState()

            // The page's buttons, all in one dark teal with white text (iOS 5.6, owner 2026-12-16). The saved accounts
            // are on their own screen behind the first (they filled this one before).
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                // first for someone who has been here: signing back in is what they came for
                if (hasWallet && accounts.isNotEmpty()) {
                    SignInPageButton(
                        title = stringResource(R.string.saved_accounts),
                        icon = Icons.Default.People,
                        count = accounts.size,
                        enabled = !isCreatingAccount,
                        onClick = onOpenSavedAccounts,
                    )
                }
                // Create new wallet button: one tap, straight into the new account (iOS d063b897).
                SignInPageButton(
                    title = stringResource(R.string.create_new_account),
                    icon = Icons.Default.AddCircle,
                    busy = isCreatingAccount,
                    enabled = !isCreatingAccount,
                    onClick = { viewModel.createAccountInOneTap() },
                )
                SignInPageButton(
                    title = stringResource(R.string.import_existing_account),
                    icon = Icons.Outlined.SaveAlt,
                    enabled = !isCreatingAccount,
                    onClick = onNavigateToImport,
                )
                // asks which (iOS 5.6, owner 2026-12-16; a small link straight to the passphrase before)
                val advancedHaptic = com.kachat.app.util.rememberHaptics()
                SignInPageButton(
                    title = stringResource(R.string.wo56_advanced_sign_in),
                    icon = com.kachat.app.ui.theme.IosSymbols.SliderHorizontal3,
                    enabled = !isCreatingAccount,
                    onClick = {
                        advancedHaptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                        showAdvanced = true
                    },
                )
            }

            // Advanced's two: with a passphrase, or the wallet alone (iOS 5.6 `panelQuestion("Advanced (sign-in)")`)
            com.kachat.app.ui.components.PanelQuestion(
                question = if (showAdvanced) com.kachat.app.ui.components.PanelMenu.Question(stringResource(R.string.wo56_advanced_sign_in), "") else null,
                choices = listOf(
                    com.kachat.app.ui.components.FloatingActionItem(
                        stringResource(R.string.wo56_create_with_passphrase), com.kachat.app.ui.theme.IosSymbols.KeyOutline, // iOS "key"
                        hint = stringResource(R.string.wo56_create_with_passphrase_hint), showsHint = true,
                    ) { onCreateWithPassphrase() },
                    com.kachat.app.ui.components.FloatingActionItem(
                        stringResource(R.string.wo56_create_wallet_only), com.kachat.app.ui.theme.IosSymbols.WalletPass,
                        hint = stringResource(R.string.wo56_wallet_only_hint), showsHint = true,
                    ) { viewModel.createAccountInOneTap(com.kachat.app.services.AccountKind.WALLET_ONLY) },
                    com.kachat.app.ui.components.FloatingActionItem(
                        stringResource(R.string.cancel), Icons.Default.Close, startsGroup = true,
                    ) {},
                ),
                onDone = { showAdvanced = false },
            )

            // the app's panel, never a system alert (iOS 1c54aa68, audit 2026-12-10-6 UI4)
            com.kachat.app.ui.components.PanelNotice(stringResource(R.string.couldnt_create_account), createAccountError) {
                viewModel.clearCreateAccountError()
            }
        }
        // Which build this phone runs, right where sign-in problems get reported from (iOS
        // e8f4617). Drawn inside the column's 40dp bottom padding, 10 above the navigation bar
        // (iOS: 10pt above the safe area), so the height budget that keeps Create and Import on
        // screen is untouched and a 3-button bar never covers it.
        Text(
            text = "K ${com.kachat.app.util.AppVersion.display}",
            fontSize = 11.sp,
            color = LocalAppColors.current.textSecondary,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 10.dp)
        )
        }
    }
}

@Composable
fun SavedAccountCard(
    account: WalletManager.Account,
    /** The screen's panel the pencil opens (iOS 4b37172c), drawn over the whole screen there. */
    accountMenu: com.kachat.app.ui.components.PanelMenu,
    requireBiometricLogin: Boolean = false,
    /** This account hasn't finished the backup steps: the Delete warning says so. */
    notBackedUp: Boolean = false,
    /** False while another account action runs: sign-in and Rename/Delete wait for it (iOS
     *  3942a5b7 `isAccountActionRunning`). */
    enabled: Boolean = true,
    onLogin: () -> Unit,
    onRename: (String) -> Unit,
    /** Removes the account and its local data. */
    onDelete: () -> Unit,
) {
    // Renamed in its row (iOS 1c54aa68, audit 2026-12-10-6 UI4: in place, never a pop-up)
    var renaming by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var nameInput by remember { mutableStateOf(account.name) }
    var signInErrorMessage by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    // Read when the lock prompt returns: it may have let another account action start meanwhile
    // (iOS performSignIn and removeSavedAccount re-check).
    val isEnabled by rememberUpdatedState(enabled)
    // iOS displayAlias and shortPublicAddress (the first 10 and last 6 characters).
    val displayAlias = account.name.trim().ifEmpty { stringResource(R.string.saved_account) }
    val shortAddress = account.address.let { if (it.length > 16) "${it.take(10)}...${it.takeLast(6)}" else it }
    val latestOnRename by rememberUpdatedState(onRename)
    val latestName by rememberUpdatedState(account.name)
    // Saved once, when the rename ends (Done, return, the keyboard going away); an empty name keeps the old one.
    val finishRename: () -> Unit = {
        if (renaming) {
            renaming = false
            InlineRenameRules.accountNameToSave(nameInput, latestName)?.let { latestOnRename(it) }
        }
    }
    val renameFocus = androidx.compose.ui.platform.LocalFocusManager.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            // at least 64, taller with larger text (iOS 1c54aa68, audit 2026-12-10-3 M19)
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(KaChatSignInCard)
            // an edge, so a white row shows on the pale page in Light (iOS 63daa3ed)
            .border(0.8.dp, com.kachat.app.ui.theme.KPalette.hairline, RoundedCornerShape(12.dp))
            // renamed in place: no sign-in around the field
            .clickable(enabled = enabled && !renaming) {
                if (requireBiometricLogin) {
                    context.authenticateWithDeviceCredential(
                        title = context.getString(R.string.unlock_to_sign_in_to, displayAlias),
                        onSuccess = { if (isEnabled) onLogin() },
                        onFailure = { signInErrorMessage = context.getString(R.string.authentication_failed) },
                        // cancelling is not a failure (iOS 1c54aa68, audit 2026-12-10-3 L14)
                        onCancel = {},
                        // no screen lock: a dialog worded for signing in (L14)
                        screenLockMessage = context.getString(R.string.a1c54b_misc_sign_in_screen_lock_message),
                    )
                } else {
                    onLogin()
                }
            }
            .padding(start = 12.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // the account's own picture, saved while it was signed in (iOS 8cb4c88e `SavedAccountAvatar`)
        SavedAccountAvatar(address = account.address, name = displayAlias, size = 40.dp)

        Spacer(modifier = Modifier.width(10.dp))

        if (renaming) {
            InlineRenameField(
                placeholder = displayAlias,
                draft = nameInput,
                onDraftChange = { nameInput = it },
                onEnd = finishRename,
                fontSize = 15.sp,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(32.dp)
                    .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = stringResource(R.string.done)) {
                        renameFocus.clearFocus()
                        finishRename()
                    },
            ) {
                Icon(Icons.Default.Check, contentDescription = stringResource(R.string.done), tint = KaspaTeal, modifier = Modifier.size(17.dp))
            }
            return@Row
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = account.name,
                color = LocalAppColors.current.textPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            // Truncated in the middle, as on iOS: both ends of an address are what tell two apart.
            MiddleEllipsisText(
                account.address,
                color = LocalAppColors.current.textSecondary,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
            )
        }

        // a saved account that's the wallet alone (iOS 5.6 `WalletOnlyTag`)
        if (remember(account.address) { com.kachat.app.services.WalletOnly.contains(account.address) }) {
            Spacer(modifier = Modifier.width(8.dp))
            WalletOnlyTag()
        }

        Spacer(modifier = Modifier.width(12.dp))

        // The app's panel, growing out of the pencil (tap, or hold and slide; iOS 4b37172c, a half
        // sheet before); Delete keeps a line saying what it takes with it.
        val renameTitle = stringResource(R.string.rename)
        val renameHint = stringResource(R.string.gives_this_account_a_name_of_your)
        val deleteTitle = stringResource(R.string.delete)
        val deleteHint = stringResource(R.string.removes_this_account_and_its_local_data)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(32.dp)
                .then(
                    if (enabled) Modifier.panelMenuPress(
                        accountMenu, com.kachat.app.ui.components.PanelMenu.Placement.CARD,
                        label = stringResource(R.string.edit_account),
                        // the saved accounts scroll past four
                        inList = true,
                    ) {
                        listOf(
                            com.kachat.app.ui.components.FloatingActionItem(
                                renameTitle, Icons.Default.Edit, hint = renameHint, showsHint = true,
                            ) {
                                nameInput = account.name
                                renaming = true
                            },
                            com.kachat.app.ui.components.FloatingActionItem(
                                deleteTitle, Icons.Default.Delete, hint = deleteHint, isDestructive = true, showsHint = true,
                            ) { showDeleteConfirm = true },
                        )
                    } else Modifier.alpha(0.4f)
                ),
        ) {
            Icon(
                imageVector = Icons.Default.Edit,
                contentDescription = stringResource(R.string.edit_account),
                tint = KaspaTeal,
                modifier = Modifier.size(17.dp)
            )
        }
    }

    // the app's panel, never a system alert (iOS 1c54aa68, audit 2026-12-10-6 UI4)
    com.kachat.app.ui.components.PanelNotice(stringResource(R.string.sign_in_failed), signInErrorMessage) { signInErrorMessage = null }

    if (showDeleteConfirm) {
        // The warning Settings' Delete Account shows, without its seed phrase and backup rows: this
        // account is signed out (iOS d063b897). The row names the account and its short address.
        DeleteAccountSheet(
            confirmSubtitle = stringResource(R.string.deletes_and_its_local_data_from_this, displayAlias, shortAddress),
            notBackedUp = notBackedUp,
            accountAddress = account.address,
            // Deleting asks the device's lock first (iOS d1844582).
            onConfirm = {
                context.authenticateWithDeviceCredential(
                    title = context.getString(R.string.confirm_deleting_account),
                    onSuccess = { if (isEnabled) onDelete() },
                )
            },
            onDismiss = { showDeleteConfirm = false },
        )
    }
}

/**
 * Import Account's first screen (iOS dd0aab1 `ImportNameStep`): the account's name, local to this
 * device - the same screen as Create Account's first step. Then the seed length
 * ([ImportLengthScreen]), the words ([ImportWalletScreen]), and the passphrase step, which finds
 * the wallet those words belong to. Restore from NFC Card left with NFC (iOS 5d764661, owner
 * 2026-12-15, App Review 2.1).
 */
@Composable
fun ImportNameScreen(onBack: () -> Unit, onNext: (String) -> Unit) {
    AccountNameForm(
        title = stringResource(R.string.import_account),
        onBack = onBack,
        onNext = onNext,
    )
}

/**
 * Import Account's first question (iOS 5.6 `ImportKindStep`, owner 2026-12-16): what these words become on this phone,
 * everything or the wallet alone. Nothing is picked until the user taps one; Next goes to the name.
 */
@Composable
fun ImportKindScreen(onBack: () -> Unit, onNext: (com.kachat.app.services.AccountKind) -> Unit) {
    val colors = LocalAppColors.current
    var kindName by rememberSaveable { mutableStateOf<String?>(null) }
    val kind = kindName?.let { runCatching { com.kachat.app.services.AccountKind.valueOf(it) }.getOrNull() }
    val haptic = com.kachat.app.util.rememberHaptics()

    @Composable
    fun choice(value: com.kachat.app.services.AccountKind, icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, detail: String) {
        val chosen = kind == value
        val shape = RoundedCornerShape(12.dp)
        val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        val pressed by interaction.collectIsPressedAsState()
        Row(
            verticalAlignment = Alignment.Top,
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { alpha = if (pressed) IOS_PLAIN_PRESSED_ALPHA else 1f }
                .clip(shape)
                .background(KaspaTeal.copy(alpha = if (chosen) 0.14f else 0f))
                .border(1.5.dp, KaspaTeal.copy(alpha = if (chosen) 1f else 0.4f), shape)
                .selectable(
                    selected = chosen,
                    interactionSource = interaction,
                    indication = null,
                    role = Role.RadioButton,
                ) {
                    haptic(com.kachat.app.util.IosHaptic.SELECTION)
                    kindName = value.name
                }
                .padding(16.dp),
        ) {
            Box(Modifier.width(30.dp), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(detail, color = colors.textSecondary, fontSize = 15.sp)
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                if (chosen) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(22.dp),
            )
        }
    }

    CreateAccountStepScaffold(title = stringResource(R.string.import_account), onBack = onBack) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = stringResource(R.string.wo56_what_kind),
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary
            )
            Text(
                text = stringResource(R.string.wo56_what_kind_detail),
                fontSize = 15.sp,
                color = colors.textSecondary
            )
            choice(
                com.kachat.app.services.AccountKind.SOCIAL, com.kachat.app.ui.theme.IosSymbols.BubbleLeftAndBubbleRightFill,
                stringResource(R.string.wo56_social_account), stringResource(R.string.wo56_social_account_detail),
            )
            choice(
                com.kachat.app.services.AccountKind.WALLET_ONLY, com.kachat.app.ui.theme.IosSymbols.WalletPassFill,
                stringResource(R.string.wo56_wallet_only_account), stringResource(R.string.wo56_wallet_only_hint),
            )
        }
        CreateWalletNextButton(title = stringResource(R.string.next), enabled = kind != null) {
            kind?.let(onNext)
        }
    }
}

/**
 * The account name step of Create Account and Import Account (iOS dd0aab1 `AccountNameForm`): a
 * name local to this device. Next stays off until there is a name; [onNext] gets it trimmed.
 */
@Composable
private fun AccountNameForm(
    title: String,
    onBack: () -> Unit,
    onNext: (String) -> Unit,
    /** Pinned under the form, outside its scroll ([CreateAccountStepScaffold]). */
    bottomBar: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val colors = LocalAppColors.current
    // Starts empty on purpose: the name is the user's choice. Kept across the trip to the next
    // step and back, as iOS keeps it.
    var accountName by rememberSaveable { mutableStateOf("") }
    val canContinue = CreateAccountSteps.canContinue(accountName)
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val next = {
        if (canContinue) {
            focusManager.clearFocus()
            onNext(CreateAccountSteps.accountName(accountName))
        }
    }

    // A fixed page, never a scroll (iOS 6087b94e, owner 2026-12-21): the keyboard covers the empty space below and moves nothing.
    CreateAccountStepScaffold(title = title, onBack = onBack, bottomBar = bottomBar, fixed = true) {
        // at the largest text sizes on a small phone these pushed the field under the keyboard: they stop growing at iOS's
        // largest standard size (about 1.35x), the field and Next don't (iOS 953af3a1, audit 2026-12-21 L-UI)
        val density = androidx.compose.ui.platform.LocalDensity.current
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, density.fontScale.coerceAtMost(1.35f)),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.create_wallet_name_title),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Text(
                    text = stringResource(R.string.create_wallet_name_detail),
                    fontSize = 15.sp,
                    color = colors.textSecondary
                )
            }
        }

        // iOS `.roundedBorder`: a short field with a hairline, not a filled block.
        androidx.compose.foundation.text.BasicTextField(
            value = accountName,
            onValueChange = { accountName = it },
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .border(0.5.dp, colors.textSecondary.copy(alpha = 0.35f), RoundedCornerShape(5.dp))
                .padding(horizontal = 7.dp)
                .focusRequester(focus),
            textStyle = androidx.compose.ui.text.TextStyle(color = colors.textPrimary, fontSize = 17.sp),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(KaspaTeal),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            keyboardActions = KeyboardActions(onNext = { next() }),
            singleLine = true,
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterStart, modifier = Modifier.fillMaxSize()) {
                    if (accountName.isEmpty()) {
                        Text(stringResource(R.string.enter_account_name), color = colors.textTertiary, fontSize = 17.sp)
                    }
                    field()
                }
            },
        )

        CreateWalletNextButton(title = stringResource(R.string.next), enabled = canContinue, onClick = next)
    }
}

/**
 * Import Account: how many words the seed phrase being imported has (iOS dd0aab1
 * `ImportLengthStep`) - the same 12 / 24 buttons as Create Account, nothing chosen until the
 * user taps one. Next goes to the words ([ImportWalletScreen]).
 */
@Composable
fun ImportLengthScreen(onBack: () -> Unit, onNext: (Int) -> Unit) {
    val colors = LocalAppColors.current
    var wordCount by rememberSaveable { mutableStateOf<Int?>(null) }

    CreateAccountStepScaffold(title = stringResource(R.string.import_account), onBack = onBack) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = stringResource(R.string.choose_seed_phrase_length),
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary
            )
            Text(
                text = stringResource(R.string.import_seed_length_detail),
                fontSize = 15.sp,
                color = colors.textSecondary
            )
            CreateAccountSteps.WORD_COUNTS.forEach { count ->
                SeedLengthButton(
                    title = stringResource(if (count == 12) R.string.n_12_words else R.string.n_24_words),
                    chosen = wordCount == count,
                    enabled = true,
                    onClick = { wordCount = count },
                )
            }
        }

        CreateWalletNextButton(
            title = stringResource(R.string.next),
            enabled = CreateAccountSteps.canChooseImportLength(wordCount),
        ) {
            val count = wordCount
            if (count != null && CreateAccountSteps.canChooseImportLength(count)) onNext(count)
        }
    }
}

/**
 * What a seed phrase is, in plain words (iOS 712bb4d `SeedPhraseExplainerPage`): the page behind
 * "What is this?" on the seed length step. A full page on the plain background, pushed like
 * "What is a passphrase?" and in the same headline-and-text sections, so it reads easily.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SeedPhraseExplainerPage(onBack: () -> Unit) {
    val colors = LocalAppColors.current
    Scaffold(
        containerColor = colors.background,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.what_is_a_seed_phrase), color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp) },
                navigationIcon = { SheetBarBackButton(onBack, Modifier.padding(start = 12.dp)) },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = colors.background)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            PassphraseExplainerSection(
                stringResource(R.string.seed_phrase_explainer_short_version),
                com.kachat.app.services.accountString(R.string.seed_phrase_explainer_master_key)
            )
            PassphraseExplainerSection(
                stringResource(R.string.seed_phrase_explainer_anyone_title),
                stringResource(R.string.seed_phrase_explainer_anyone)
            )
            PassphraseExplainerSection(
                stringResource(R.string.seed_phrase_explainer_safe_title),
                stringResource(R.string.seed_phrase_explainer_paper)
            )
        }
    }
}

/** The Create Account and Import Account steps' frame: Back, the large title ("Create Account"
 *  or "Import Account"), then the step's content 24dp apart, scrolling above the keyboard. */
@Composable
private fun CreateAccountStepScaffold(
    title: String = stringResource(R.string.create_account),
    onBack: () -> Unit,
    /** Pinned at the foot, outside the scroll and above the keyboard (iOS `safeAreaInset(edge:
     *  .bottom)`, da467165's Restore from NFC Card). */
    bottomBar: (@Composable ColumnScope.() -> Unit)? = null,
    /** A fixed page, never scrolled (iOS 6087b94e, Import Account's name): the keyboard covers the empty space below and
     *  moves nothing; its own Next key goes on where it hides the button. */
    fixed: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalAppColors.current
    val scroll = rememberScrollState()
    Surface(color = colors.background, modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                // Edge-to-edge: Compose reacts to the keyboard inset itself, so the field and the
                // button stay above it.
                .then(if (fixed) Modifier else Modifier.imePadding())
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .then(if (fixed) Modifier else Modifier.verticalScroll(scroll))
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)
            ) {
                // iOS 26: the back chevron on a glass disc.
                SheetBarIconButton(Icons.Filled.ArrowBackIosNew, stringResource(R.string.back), onClick = onBack, modifier = Modifier.padding(start = 4.dp), tint = LocalAppColors.current.textPrimary)
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = title,
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(start = 4.dp)
                )
                Spacer(modifier = Modifier.height(20.dp))
                Column(verticalArrangement = Arrangement.spacedBy(24.dp), content = content)
                Spacer(modifier = Modifier.height(24.dp))
            }
            bottomBar?.invoke(this)
        }
    }
}

/** The accent-filled continue button of the Import Account and backup steps, dimmed while disabled
 *  (iOS `CreateWalletNextButton`). */
@Composable
internal fun CreateWalletNextButton(title: String, enabled: Boolean, busy: Boolean = false, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = KaspaTeal,
            // Not dimmed while busy, as on iOS.
            disabledContainerColor = if (busy) KaspaTeal else KaspaTeal.copy(alpha = 0.4f)
        ),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (busy) {
                com.kachat.app.ui.theme.IosActivityIndicator(color = Color.Black, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            // black on the accent, dimmed along with the button: it reads in Light and Dark (iOS 1c54aa68, audit
            // 2026-12-10-3 L15)
            Text(
                text = title,
                fontSize = 17.sp,
                color = if (enabled || busy) Color.Black else Color.Black.copy(alpha = 0.4f)
            )
        }
    }
}

/** One of the two seed length choices (12 or 24 words): full width, filled with the accent when
 *  chosen, outlined otherwise (iOS dd0aab1 `SeedLengthButton`, shared by Create Account and
 *  Import Account). */
@Composable
private fun SeedLengthButton(title: String, chosen: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    // The whole card is the button, its padding and outline included (iOS ceca9fa), and it dims
    // while held instead of rippling (iOS `.buttonStyle(.plain)`).
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = if (pressed) IOS_PLAIN_PRESSED_ALPHA else 1f }
            .clip(shape)
            .background(if (chosen) KaspaTeal else Color.Transparent)
            .border(1.5.dp, KaspaTeal, shape)
            .selectable(
                selected = chosen,
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(16.dp)
    ) {
        Icon(
            imageVector = if (chosen) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
            contentDescription = null,
            // text on the accent is black (iOS 953af3a1, audit 2026-12-21 R)
            tint = if (chosen) Color.Black else KaspaTeal,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = title,
            color = if (chosen) Color.Black else KaspaTeal,
            fontWeight = FontWeight.SemiBold,
            fontSize = 17.sp
        )
    }
}

/**
 * Import Account: the seed phrase's words (in-app keyboard, or Paste), then the passphrase step
 * (iOS `ImportWalletView`). The name ([ImportNameScreen]) and the length ([ImportLengthScreen])
 * come before it (iOS dd0aab1); a pasted phrase of the other length switches the length.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportWalletScreen(
    viewModel: WalletViewModel,
    accountName: String,
    initialWordCount: Int,
    onBack: () -> Unit,
    onProceed: () -> Unit,
    /** From [ImportKindScreen] (iOS 5.6). */
    accountKind: com.kachat.app.services.AccountKind = com.kachat.app.services.AccountKind.SOCIAL,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var wordCount by remember { mutableIntStateOf(CreateAccountSteps.importWordCount(initialWordCount)) }
    /** Scan a SeedQR from KasSigner (iOS 5.6, owner 2026-12-15). */
    var showSeedQrScanner by remember { mutableStateOf(false) }
    // Fixed-capacity backing store; only the first [wordCount] entries are used.
    var words by remember { mutableStateOf(List(24) { "" }) }
    var activeSlot by remember { mutableIntStateOf(0) }
    val importState by viewModel.importWalletState.collectAsState()
    val wordList = remember { viewModel.bip39Words }

    val slots = words.take(wordCount)
    val filled = slots.count { it.isNotEmpty() && wordList.contains(it.lowercase()) }
    val allValid = slots.size == wordCount && slots.all { it.isNotEmpty() && wordList.contains(it.lowercase()) }
    val canImport = allValid && accountName.isNotBlank()

    // The typed-in phrase is fully visible in the slot grid — exactly as sensitive as the reveal
    // screens, so it gets the same screenshot/recording block. The custom keyboard already keeps
    // it away from the OS keyboard and clipboard; this closes the screen-capture side. Cleared
    // on dispose like CreateAccountSeedScreen/SeedPhraseScreen's identical guards.
    SecureWindowWhileShown()

    // iOS ImportWalletView: "Import Account" as an inline title with Back, then the label, Paste
    // and the count on one line, the keyboard, and Continue - 12 apart, 16 from the edges.
    Scaffold(
        containerColor = LocalAppColors.current.background,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.import_account), color = LocalAppColors.current.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp) },
                navigationIcon = { SheetBarBackButton(onBack, Modifier.padding(start = 12.dp)) },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = LocalAppColors.current.background)
            )
        }
    ) { scaffoldPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(scaffoldPadding)
                .padding(16.dp)
                .imePadding()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.import_words_enter_recovery_phrase),
                    color = LocalAppColors.current.textSecondary,
                    fontSize = 15.sp,
                    modifier = Modifier.weight(1f)
                )
                // A phrase on the clipboard fills the slots in one tap, and the word count
                // follows whichever length was pasted (iOS f9beba1).
                val pasteContext = LocalContext.current
                val pasteHaptic = com.kachat.app.util.rememberHaptics()
                var pasteError by remember { mutableStateOf<String?>(null) }
                // the app's panel, never a system alert (iOS 1c54aa68, audit 2026-12-10-6 UI4)
                com.kachat.app.ui.components.PanelNotice(stringResource(R.string.error), pasteError) { pasteError = null }
                val pasteClipboard = pasteContext.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                // iOS `.bordered`, small: a filled capsule in the accent's text, not an outline.
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = LocalAppColors.current.incomingBubble),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(50),
                    onClick = {
                        // iOS's pasteSeedPhrase: a refusal goes up in the "Error" alert, a
                        // success is a haptic and the filled slots.
                        val raw = pasteClipboard?.primaryClip?.getItemAt(0)?.coerceToText(pasteContext)?.toString()
                        if (raw == null) {
                            pasteError = context.getString(R.string.nothing_to_paste)
                            return@Button
                        }
                        // Cleared as soon as it is read, whether or not the words are accepted:
                        // secret words don't belong on the clipboard either way (iOS 3942a5b7).
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                            pasteClipboard?.clearPrimaryClip()
                        } else {
                            pasteClipboard?.setPrimaryClip(android.content.ClipData.newPlainText("", ""))
                        }
                        val pasted = raw.lowercase()
                            .split(Regex("[\\s,]+"))
                            .map { it.trim('.', ')') }
                            .filter { it.isNotEmpty() && !it.all { c -> c.isDigit() } }
                        when {
                            pasted.size != 12 && pasted.size != 24 ->
                                pasteError = context.getString(R.string.you_need_12_or_24_words_the, pasted.size)
                            else -> {
                                val unknown = pasted.filterNot { wordList.contains(it) }
                                if (unknown.isNotEmpty()) {
                                    // only a count: the message must never repeat what was pasted
                                    pasteError = context.resources.getQuantityString(R.plurals.pasted_words_invalid, unknown.size, unknown.size)
                                } else {
                                    wordCount = pasted.size
                                    words = List(24) { index -> pasted.getOrElse(index) { "" } }
                                    activeSlot = (pasted.size - 1).coerceAtLeast(0)
                                    pasteHaptic(com.kachat.app.util.IosHaptic.SUCCESS)
                                }
                            }
                        }
                    },
                ) {
                    Icon(Icons.Default.ContentPaste, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.paste), color = KaspaTeal, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.width(6.dp))
                // KasSigner's SeedQR (Standard, Compact or Plain Text), the same way (iOS 5.6)
                val scanLabel = stringResource(R.string.wo56_scan_seedqr)
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = LocalAppColors.current.incomingBubble),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.semantics { contentDescription = scanLabel },
                    onClick = { showSeedQrScanner = true },
                ) {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.scan), color = KaspaTeal, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "$filled/$wordCount",
                    color = if (allValid) LocalAppColors.current.success else LocalAppColors.current.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Custom in-app keyboard + numbered slot grid + autocomplete (no OS keyboard, no paste)
            SeedPhraseKeyboard(
                wordCount = wordCount,
                words = words,
                activeSlot = activeSlot,
                wordList = wordList,
                modifier = Modifier.weight(1f),
                onWordsChange = { words = it },
                onActiveSlotChange = { activeSlot = it }
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Continue to the passphrase step: the arrow and "Continue", gray until every word is
            // in (iOS ImportWalletView).
            Button(
                onClick = { if (viewModel.prepareImport(accountName, slots, accountKind)) onProceed() },
                enabled = canImport,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                colors = ButtonDefaults.buttonColors(containerColor = KaspaTeal, disabledContainerColor = IosGray),
                shape = RoundedCornerShape(12.dp)
            ) {
                // black on the accent, white on the grey (iOS 1c54aa68, audit 2026-12-10-3 L15)
                val contentColor = if (canImport) Color.Black else Color.White
                Icon(Icons.Default.ArrowCircleRight, contentDescription = null, tint = contentColor, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.import_words_continue),
                    color = contentColor,
                    fontSize = 17.sp
                )
            }
        }
    }

    // the app's panel, never a system alert (iOS 1c54aa68, audit 2026-12-10-6 UI4)
    com.kachat.app.ui.components.PanelNotice(
        stringResource(R.string.error),
        if (importState.status == WalletViewModel.ImportWalletStatus.FAILED) importState.errorMessage ?: stringResource(R.string.something_went_wrong) else null,
    ) { viewModel.resetImportWalletState() }

    if (showSeedQrScanner) {
        // the slots from a scanned SeedQR: the word count follows the code's (iOS 5.6 `fill(with:)`)
        SeedQrScannerScreen(
            wordList = wordList,
            onWords = { scanned ->
                wordCount = scanned.size
                words = List(24) { index -> scanned.getOrElse(index) { "" } }
                activeSlot = (scanned.size - 1).coerceAtLeast(0)
                viewModel.resetImportWalletState()
            },
            onDismiss = { showSeedQrScanner = false },
        )
    }
}

/** The passphrase step's preview is for a wallet-only account: its first address is the Main Address (iOS 5.6). */
private val LocalPreviewIsWalletOnly = staticCompositionLocalOf { false }

/** How far a control in iOS's plain button style fades while it is held. */
private const val IOS_PLAIN_PRESSED_ALPHA = 0.4f

/** iOS `Color.gray`, a disabled button's fill. */
private val IosGray = Color(0xFF8E8E93)

/**
 * The whole reason the passphrase screen shows an address: a passphrase does not protect one
 * account, it opens a different one. Watching it change with every character is what makes that
 * concrete, and on import it is how someone confirms they typed the right thing before committing
 * to an account that would otherwise look simply empty (iOS 6746b5fb `PassphraseAddressPreview`).
 *
 * [findAccounts] is set when the account isn't known yet: the preview searches every wallet type
 * for the words, picks the likeliest account, and lets the user pick another; [addressesAtZero]
 * gives "See Every Wallet Type" its rows for words the search can't place (iOS da467165).
 * [onSearchingChange] says while that search runs, so the caller can hold its Import until the
 * pick is made (iOS 3942a5b7 `isSearching`).
 */
@Composable
internal fun PassphraseAddressPreview(
    passphrase: String,
    previewAddress: (String) -> String?,
    previewBalance: suspend (String) -> Long?,
    showsFundsHint: Boolean,
    findAccounts: (suspend (String) -> List<ImportAccountCandidate>?)? = null,
    addressesAtZero: (String) -> List<ImportAccountCandidate> = { emptyList() },
    onSelectionChange: (ImportAccountChoice) -> Unit = {},
    onSearchingChange: (Boolean) -> Unit = {},
    /** False while the account is being made: the pick can't change under it. */
    enabled: Boolean = true,
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    // Debounced: the derivation is PBKDF2 over 2048 rounds, quick but not free, and running it on
    // every keystroke would be felt.
    var shownAddress by remember { mutableStateOf<String?>(null) }
    // What [shownAddress] holds: null while looking it up, or when the lookup failed.
    var balanceSompi by remember { mutableStateOf<Long?>(null) }
    var balanceFailed by remember { mutableStateOf(false) }
    var hasHistory by remember { mutableStateOf(false) }
    // What the search found, likeliest first.
    var found by remember { mutableStateOf(emptyList<ImportAccountCandidate>()) }
    // Address #0 of every wallet type, for words the search can't place (iOS da467165).
    var everyWalletType by remember { mutableStateOf(emptyList<ImportAccountCandidate>()) }
    var showsEveryWalletType by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf(ImportAccountChoice()) }
    var searching by remember { mutableStateOf(false) }
    // The funds search failed or ran out of time: Import goes to #0, and the screen says so
    // (iOS d23e6f7a `searchIncomplete`).
    var searchIncomplete by remember { mutableStateOf(false) }
    // What the words hold on every address another wallet could have used (iOS 79dc29e8).
    var otherFunds by remember { mutableStateOf<com.kachat.app.services.OtherWalletFunds?>(null) }
    val searchOtherFunds = LocalOtherWalletSearch.current
    // Bumped by Search Again, which runs the lookup over for the same passphrase.
    var searchAttempt by remember { mutableStateOf(0) }

    fun setSearching(value: Boolean) {
        searching = value
        onSearchingChange(value)
    }

    fun select(candidate: ImportAccountCandidate) {
        selection = candidate.choice
        onSelectionChange(candidate.choice)
        shownAddress = candidate.address
        balanceSompi = candidate.balanceSompi
        hasHistory = candidate.hasHistory
    }

    // A search cut off by leaving the screen must not leave the caller's Import held.
    DisposableEffect(Unit) { onDispose { onSearchingChange(false) } }

    LaunchedEffect(passphrase, searchAttempt) {
        val effect = this
        balanceSompi = null
        balanceFailed = false
        hasHistory = false
        searchIncomplete = false
        found = emptyList()
        otherFunds = null
        everyWalletType = emptyList()
        showsEveryWalletType = false
        selection = ImportAccountChoice()
        onSelectionChange(ImportAccountChoice())
        // Held from the first keystroke, not only once the lookup starts: an Import tapped in the
        // pause would otherwise go to #0.
        setSearching(findAccounts != null)
        kotlinx.coroutines.delay(250)
        val address = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { previewAddress(passphrase) }
        shownAddress = address
        if (address == null) {
            balanceFailed = true
            setSearching(false)
            return@LaunchedEffect
        }
        // a further pause, so only the passphrase someone stopped typing is looked up
        kotlinx.coroutines.delay(450)
        if (findAccounts != null) {
            everyWalletType = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { addressesAtZero(passphrase) }
            // A slow or unreachable node lets Import go after the timeout, onto #0, and says so;
            // an answer that comes later is ignored (iOS d23e6f7a).
            var timedOut = false
            val timeout = launch {
                kotlinx.coroutines.delay(PASSPHRASE_SEARCH_TIMEOUT_MS)
                timedOut = true
                searchIncomplete = true
                balanceFailed = true
                setSearching(false)
                // a search without the batch endpoint falls back to one REST call per address:
                // stop those (iOS da467165)
                effect.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            }
            val accounts = findAccounts(passphrase)
            timeout.cancel()
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (timedOut) return@LaunchedEffect
            setSearching(false)
            if (accounts == null) {
                searchIncomplete = true
                balanceFailed = true
            } else {
                found = accounts
                // Nothing found anywhere: Standard #0 stays the pick, and it holds nothing.
                val first = accounts.firstOrNull()
                if (first != null) {
                    select(first)
                } else {
                    balanceSompi = 0L
                }
                // Import doesn't wait for this one: it runs again once the account is in, which then offers to move it
                otherFunds = searchOtherFunds?.invoke(passphrase)
            }
            return@LaunchedEffect
        }
        val sompi = previewBalance(address)
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        balanceSompi = sompi
        balanceFailed = sompi == null
    }

    fun amountText(sompi: Long) = "${com.kachat.app.util.formatKasAmount(sompi / 100_000_000.0)} ${com.kachat.app.util.KaspaUnit.symbol}"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface)
            .padding(16.dp),
    ) {
        Text(
            stringResource(if (LocalPreviewIsWalletOnly.current) R.string.wo56_your_main_address else R.string.your_chatting_address),
            color = colors.textSecondary, fontSize = 12.sp,
        )
        Spacer(Modifier.height(4.dp))
        // Every character, wrapped over as many lines as it takes. This is the one place the
        // address has to be readable in full: truncating it would hide exactly the part that
        // changes when the passphrase does, which is why it is on screen.
        Text(
            shownAddress ?: stringResource(R.string.checking),
            color = if (shownAddress == null) colors.textSecondary else colors.textPrimary,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            fontSize = 13.sp,
            softWrap = true,
            overflow = TextOverflow.Visible,
        )
        // Only the chatting address's: funds can also sit on the account's other addresses, so an
        // empty one suggests a wrong passphrase rather than proving it.
        Spacer(Modifier.height(8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(stringResource(R.string.balance), color = colors.textSecondary, fontSize = 12.sp)
            val sompi = balanceSompi
            when {
                sompi != null -> Text(
                    amountText(sompi),
                    color = if (sompi > 0) colors.success else colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                balanceFailed -> Text(stringResource(R.string.couldnt_check), color = colors.textSecondary, fontSize = 13.sp)
                else -> com.kachat.app.ui.theme.IosActivityIndicator(color = colors.textSecondary, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
            }
        }
        val checkedSompi = balanceSompi
        if (showsFundsHint && checkedSompi != null) {
            Spacer(Modifier.height(4.dp))
            // History counts as much as funds: a chat identity or an emptied wallet holds no coins
            // (iOS da467165 `fundsHint`).
            val (hint, hintColor) = when {
                checkedSompi > 0 -> stringResource(R.string.this_address_holds_funds_so_this_looks) to colors.success
                hasHistory -> stringResource(R.string.this_address_has_history_so_this_looks) to colors.success
                passphrase.isEmpty() -> stringResource(R.string.no_funds_or_history_on_this_address) to colors.textSecondary
                else -> stringResource(R.string.no_funds_on_this_address_if_you) to colors.warning
            }
            Text(hint, color = hintColor, fontSize = 12.sp)
        }
        if (found.size > 1 || showsEveryWalletType) {
            // Every wallet type's #0 after what the search found, without repeating one.
            val rows = if (!showsEveryWalletType) found else {
                val foundIds = found.map { it.id }.toSet()
                found + everyWalletType.filter { it.id !in foundIds }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.we_picked_the_most_likely_account),
                color = colors.textSecondary,
                fontSize = 12.sp,
            )
            for (candidate in rows) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = enabled) { select(candidate) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        if (selection == candidate.choice) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                        contentDescription = null,
                        tint = KaspaTeal,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(candidate.family.displayName(context), color = colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.address_number, candidate.index), color = colors.textSecondary, fontSize = 11.sp)
                        Text(
                            "${candidate.address.take(14)}...${candidate.address.takeLast(6)}",
                            color = colors.textSecondary,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            fontSize = 11.sp,
                        )
                    }
                    if (candidate.balanceSompi > 0) {
                        Text(
                            amountText(candidate.balanceSompi),
                            color = colors.success,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    } else if (candidate.hasHistory) {
                        Text(stringResource(R.string.has_history), color = colors.textSecondary, fontSize = 12.sp)
                    }
                }
            }
        }
        // A manual pick, for words the search placed wrongly or not at all (iOS da467165).
        if (findAccounts != null && !searching && everyWalletType.isNotEmpty() && !showsEveryWalletType) {
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.see_every_wallet_type),
                color = if (enabled) KaspaTeal else KaspaTeal.copy(alpha = 0.4f),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable(enabled = enabled) { showsEveryWalletType = true },
            )
        }
        // all but the address being opened: its own balance is above
        otherFunds?.without(shownAddress)?.takeIf { !it.isNothing }?.let { OtherWalletImportNote(it) }
        if (searchIncomplete) {
            Spacer(Modifier.height(10.dp))
            Text(
                stringResource(R.string.passphrase_search_unfinished),
                color = colors.warning,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.search_again),
                color = if (enabled) KaspaTeal else KaspaTeal.copy(alpha = 0.4f),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable(enabled = enabled) { searchAttempt++ },
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            if (passphrase.isEmpty())
                stringResource(R.string.this_is_the_account_your_12_or)
            else
                stringResource(R.string.a_different_passphrase_gives_a_different_address),
            color = colors.textSecondary,
            fontSize = 12.sp,
        )
    }
}

enum class PassphraseMode { CREATE, IMPORT }

/** How long Import waits for the funds search before letting go and importing onto #0 (iOS
 *  d23e6f7a `searchTimeoutNanoseconds`). */
private const val PASSPHRASE_SEARCH_TIMEOUT_MS = 12_000L

/**
 * Optional BIP39 passphrase ("25th word") step, shown after seed backup (create) or seed entry
 * (import) and before the Welcome Guide. Explains what a passphrase does, how it helps, and the
 * risk of forgetting it, then lets the user proceed with a passphrase or skip. The caller performs
 * the actual create/import commit via [onProceed], which receives the chosen passphrase ("" when
 * skipped). Copy is English-only for now — a follow-up can move these literals into strings.xml.
 * Import with no passphrase goes to [PassphraseStep.FOUND]: the wallet these words were found in
 * (iOS da467165).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PassphraseSetupScreen(
    mode: PassphraseMode,
    isBusy: Boolean = false,
    errorMessage: String? = null,
    onDismissError: () -> Unit = {},
    onBack: () -> Unit,
    /** Address #0 for a candidate passphrase, for the live preview on the entry step. Null when
     *  the caller has no words to derive from. */
    previewAddress: (String) -> String? = { null },
    /** What an address holds, for the balance under the live preview; null when it couldn't be
     *  checked. */
    previewBalance: suspend (String) -> Long? = { null },
    /** Set on import: the preview searches every wallet type for the words (iOS da467165). */
    findAccounts: (suspend (String) -> List<ImportAccountCandidate>?)? = null,
    /** Address #0 of every wallet type, for "See Every Wallet Type". */
    addressesAtZero: (String) -> List<ImportAccountCandidate> = { emptyList() },
    /** The wallet type and address the search found or the user picked. */
    onImportChoiceChange: (ImportAccountChoice) -> Unit = {},
    onProceed: (String) -> Unit,
    /** Coming in as a wallet-only account, which has no Chatting Address (iOS 5.6 `isWalletOnly`). */
    isWalletOnly: Boolean = false,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    // Creating only reaches here through "Advanced: Create with a Passphrase", which has already
    // answered the question (iOS d1844582).
    var step by remember { mutableStateOf(if (mode == PassphraseMode.CREATE) PassphraseStep.ENTRY else PassphraseStep.QUESTION) }
    var passphrase by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var reveal by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }
    // The import's search for the address holding funds is running: Import waits for it, or it
    // would import onto #0 while the funds sit on another address (iOS 3942a5b7).
    var isSearching by remember { mutableStateOf(false) }
    // Where the explainer's Back returns: the question (import) or the entry step, which links it
    // too since creating opens past the question.
    var explainerReturnStep by remember { mutableStateOf(PassphraseStep.QUESTION) }
    val colors = LocalAppColors.current

    /** [skippingSearch]: Import on address #0 without waiting for the funds search (iOS d23e6f7a). */
    fun submitFromEntry(skippingSearch: Boolean = false) {
        if (isBusy || (isSearching && !skippingSearch)) return
        when {
            passphrase.isEmpty() ->
                localError = context.getString(R.string.enter_a_passphrase_or_go_back_and)
            mode == PassphraseMode.CREATE && passphrase != confirm ->
                localError = context.getString(R.string.the_passphrases_do_not_match_please_re)
            else -> {
                if (skippingSearch) onImportChoiceChange(ImportAccountChoice())
                onProceed(passphrase)
            }
        }
    }

    // Back always lands one step nearer the question, and only leaves the flow from the question
    // itself - reading the explainer must return to the choice, never skip past it. Creating has
    // no question, so Back from its entry step leaves.
    fun backFromEntry() {
        passphrase = ""
        confirm = ""
        if (mode == PassphraseMode.CREATE) onBack() else step = PassphraseStep.QUESTION
    }
    BackHandler(enabled = step != PassphraseStep.QUESTION) {
        when (step) {
            PassphraseStep.EXPLAINER -> step = explainerReturnStep
            PassphraseStep.FOUND -> if (!isBusy) step = PassphraseStep.QUESTION
            else -> backFromEntry()
        }
    }

    Surface(color = colors.background, modifier = Modifier.fillMaxSize()) {
      CompositionLocalProvider(LocalPreviewIsWalletOnly provides isWalletOnly) {
        when (step) {
            PassphraseStep.QUESTION -> PassphraseQuestionStep(
                mode = mode,
                isBusy = isBusy,
                onYes = { step = PassphraseStep.ENTRY },
                onNo = {
                    if (!isBusy) {
                        // Held from here, not only once the search starts: Import must not be
                        // tappable before the search has run (iOS da467165).
                        isSearching = true
                        step = PassphraseStep.FOUND
                    }
                },
                onExplain = {
                    explainerReturnStep = PassphraseStep.QUESTION
                    step = PassphraseStep.EXPLAINER
                },
                onBack = onBack,
            )
            PassphraseStep.ENTRY -> PassphraseEntryStep(
                mode = mode,
                isBusy = isBusy,
                passphrase = passphrase,
                onPassphraseChange = { passphrase = it },
                confirm = confirm,
                onConfirmChange = { confirm = it },
                reveal = reveal,
                onToggleReveal = { reveal = !reveal },
                previewAddress = previewAddress,
                previewBalance = previewBalance,
                findAccounts = findAccounts,
                addressesAtZero = addressesAtZero,
                onImportChoiceChange = onImportChoiceChange,
                isSearching = isSearching,
                onSearchingChange = { isSearching = it },
                onSubmit = { submitFromEntry() },
                onSkipSearch = { submitFromEntry(skippingSearch = true) },
                onExplain = {
                    explainerReturnStep = PassphraseStep.ENTRY
                    step = PassphraseStep.EXPLAINER
                },
                onBack = { backFromEntry() },
            )
            PassphraseStep.FOUND -> PassphraseFoundStep(
                isBusy = isBusy,
                previewAddress = previewAddress,
                previewBalance = previewBalance,
                findAccounts = findAccounts,
                addressesAtZero = addressesAtZero,
                onImportChoiceChange = onImportChoiceChange,
                isSearching = isSearching,
                onSearchingChange = { isSearching = it },
                onImport = { if (!isBusy && !isSearching) onProceed("") },
                onSkipSearch = {
                    if (!isBusy) {
                        onImportChoiceChange(ImportAccountChoice())
                        onProceed("")
                    }
                },
                onBack = { step = PassphraseStep.QUESTION },
            )
            PassphraseStep.EXPLAINER -> PassphraseExplainerStep(
                mode = mode,
                onBack = { step = explainerReturnStep },
            )
        }
      }
    }

    val shownError = localError ?: errorMessage
    // the app's panel, never a system alert, titled Error as on iPhone (iOS 1c54aa68, audit 2026-12-10-6 UI4)
    com.kachat.app.ui.components.PanelNotice(stringResource(R.string.error), shownError) { localError = null; onDismissError() }
}

private enum class PassphraseStep { QUESTION, ENTRY, FOUND, EXPLAINER }

/** The question, alone on its own screen, with a way to go and read about it first. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PassphraseQuestionStep(
    mode: PassphraseMode,
    isBusy: Boolean,
    onYes: () -> Unit,
    onNo: () -> Unit,
    onExplain: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = LocalAppColors.current
    Scaffold(
        containerColor = colors.background,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.seed_phrase_passphrase_label), color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp) },
                navigationIcon = {
                    SheetBarIconButton(Icons.Filled.ArrowBackIosNew, stringResource(R.string.back), onClick = onBack, modifier = Modifier.padding(start = 12.dp), enabled = !isBusy, tint = LocalAppColors.current.textPrimary)
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = colors.background)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(1f))
            // iOS lock.shield.fill.
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Shield, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(64.dp))
                Icon(Icons.Default.Lock, contentDescription = null, tint = colors.background, modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.height(24.dp))
            Text(
                stringResource(R.string.did_you_create_these_words_with_a),
                color = colors.textPrimary,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            // Import keeps a line of steer, because someone who has never heard of a passphrase
            // still has to answer a question about their own past. Create needs none: the choice
            // is theirs to make, and "What is a passphrase?" is right there if they want it.
            if (mode == PassphraseMode.IMPORT) {
                Spacer(Modifier.height(24.dp))
                Text(
                    stringResource(R.string.if_you_are_not_sure_the_answer),
                    color = colors.textSecondary,
                    fontSize = 15.sp,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.weight(1f))

            Button(
                onClick = onYes,
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                // black reads on the accent in Light and Dark (iOS 1c54aa68, audit 2026-12-10-3 L15)
                colors = ButtonDefaults.buttonColors(containerColor = KaspaTeal, contentColor = Color.Black),
                shape = RoundedCornerShape(14.dp),
            ) { Text(stringResource(R.string.yes), fontWeight = FontWeight.SemiBold, fontSize = 17.sp) }

            Spacer(Modifier.height(12.dp))

            Button(
                onClick = onNo,
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = KaspaTeal.copy(alpha = 0.15f),
                    contentColor = KaspaTeal,
                ),
                shape = RoundedCornerShape(14.dp),
            ) {
                // No spinner: No goes on to the found step, which imports (iOS da467165).
                Text(stringResource(R.string.no), fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            }

            Spacer(Modifier.height(12.dp))

            TextButton(onClick = onExplain, enabled = !isBusy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.what_is_a_passphrase), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/**
 * The field, with the chatting address it produces underneath.
 *
 * That live address is the whole point of this screen: a passphrase does not protect one account,
 * it opens a different one. Watching #0 change with every character is what makes that concrete,
 * and on import it is how someone confirms they typed the right thing before committing to an
 * account that would otherwise just look empty.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PassphraseEntryStep(
    mode: PassphraseMode,
    isBusy: Boolean,
    passphrase: String,
    onPassphraseChange: (String) -> Unit,
    confirm: String,
    onConfirmChange: (String) -> Unit,
    reveal: Boolean,
    onToggleReveal: () -> Unit,
    previewAddress: (String) -> String?,
    previewBalance: suspend (String) -> Long?,
    findAccounts: (suspend (String) -> List<ImportAccountCandidate>?)?,
    addressesAtZero: (String) -> List<ImportAccountCandidate>,
    onImportChoiceChange: (ImportAccountChoice) -> Unit,
    isSearching: Boolean,
    onSearchingChange: (Boolean) -> Unit,
    onSubmit: () -> Unit,
    /** Imports on address #0 without waiting for the funds search. */
    onSkipSearch: () -> Unit,
    onExplain: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = LocalAppColors.current
    // The passphrase is as secret as the seed words, and "Show" puts it on screen in plain text:
    // no screenshots, screen recording or Recents thumbnail while this step is up, like the seed
    // screens (audit AND-030).
    SecureWindowWhileShown()
    Scaffold(
        containerColor = colors.background,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.seed_phrase_passphrase_label), color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp) },
                navigationIcon = {
                    SheetBarButton(stringResource(R.string.back), onClick = onBack, modifier = Modifier.padding(start = 12.dp), enabled = !isBusy, color = colors.textPrimary)
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = colors.background)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
        ) {
            Text(
                if (mode == PassphraseMode.CREATE) stringResource(R.string.choose_your_passphrase) else stringResource(R.string.enter_your_passphrase),
                color = colors.textPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(20.dp))
            Text(
                if (mode == PassphraseMode.CREATE)
                    stringResource(R.string.write_it_down_somewhere_safe_without_it)
                else
                    stringResource(R.string.it_has_to_be_exactly_what_you),
                color = colors.textSecondary,
                fontSize = 15.sp,
            )
            Spacer(Modifier.height(20.dp))

            // Nothing changes the account once it is being made (iOS 3942a5b7).
            PassphraseInputField(
                value = passphrase,
                onValueChange = onPassphraseChange,
                reveal = reveal,
                onToggleReveal = onToggleReveal,
                placeholder = stringResource(R.string.seed_phrase_passphrase_label),
                enabled = !isBusy,
            )

            if (mode == PassphraseMode.CREATE) {
                Spacer(Modifier.height(12.dp))
                PassphraseInputField(
                    value = confirm,
                    onValueChange = onConfirmChange,
                    reveal = reveal,
                    onToggleReveal = null,
                    placeholder = stringResource(R.string.re_enter_passphrase),
                    enabled = !isBusy,
                )
            }

            Spacer(Modifier.height(20.dp))

            PassphraseAddressPreview(
                passphrase = passphrase,
                previewAddress = previewAddress,
                previewBalance = previewBalance,
                showsFundsHint = mode == PassphraseMode.IMPORT,
                findAccounts = findAccounts,
                addressesAtZero = addressesAtZero,
                onSelectionChange = onImportChoiceChange,
                onSearchingChange = onSearchingChange,
                enabled = !isBusy,
            )

            Spacer(Modifier.height(20.dp))

            Button(
                onClick = onSubmit,
                enabled = passphrase.isNotEmpty() && !isSearching && !isBusy,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                // iOS: Color.gray while empty, at the half opacity of a disabled plain button.
                // black on the accent, white on the grey (iOS 1c54aa68, audit 2026-12-10-3 L15)
                colors = ButtonDefaults.buttonColors(
                    containerColor = KaspaTeal,
                    contentColor = Color.Black,
                    disabledContainerColor = Color(0xFF8E8E93).copy(alpha = 0.5f),
                    disabledContentColor = Color.White.copy(alpha = 0.5f),
                ),
                shape = RoundedCornerShape(14.dp),
            ) {
                if (isBusy) {
                    // disabled while busy: the grey takes white
                    com.kachat.app.ui.theme.IosActivityIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                } else if (isSearching && passphrase.isNotEmpty()) {
                    // Import waits for the search to pick the address holding funds.
                    com.kachat.app.ui.theme.IosActivityIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.finding_your_address), fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                } else {
                    Text(
                        if (mode == PassphraseMode.CREATE) stringResource(R.string.import_words_continue) else stringResource(R.string.import_label),
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 17.sp,
                    )
                }
            }

            // The search is a network round trip: never the only way forward (iOS d23e6f7a).
            if (mode == PassphraseMode.IMPORT && isSearching && passphrase.isNotEmpty() && !isBusy) {
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onSkipSearch, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.skip_search_import_address_0),
                        color = KaspaTeal,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            Spacer(Modifier.height(20.dp))

            // Creating opens here, past the question, so this is its only way to the explainer.
            TextButton(onClick = onExplain, enabled = !isBusy, modifier = Modifier.fillMaxWidth()) {
                Text(
                    stringResource(R.string.what_is_a_passphrase),
                    color = if (isBusy) KaspaTeal.copy(alpha = 0.4f) else KaspaTeal,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

/**
 * Import with no passphrase: the wallet these words were found in (iOS da467165 `foundScreen`).
 * The search runs every wallet type at once, so nobody has to know which one the words came
 * from; Import waits for it, and Skip imports onto the standard wallet's #0 without it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PassphraseFoundStep(
    isBusy: Boolean,
    previewAddress: (String) -> String?,
    previewBalance: suspend (String) -> Long?,
    findAccounts: (suspend (String) -> List<ImportAccountCandidate>?)?,
    addressesAtZero: (String) -> List<ImportAccountCandidate>,
    onImportChoiceChange: (ImportAccountChoice) -> Unit,
    isSearching: Boolean,
    onSearchingChange: (Boolean) -> Unit,
    onImport: () -> Unit,
    /** Imports on the standard wallet's address #0 without waiting for the search. */
    onSkipSearch: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = LocalAppColors.current
    Scaffold(
        containerColor = colors.background,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.import_account), color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp) },
                navigationIcon = {
                    SheetBarButton(stringResource(R.string.back), onClick = onBack, modifier = Modifier.padding(start = 12.dp), enabled = !isBusy, color = colors.textPrimary)
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = colors.background)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
        ) {
            Text(
                stringResource(R.string.your_account),
                color = colors.textPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(20.dp))
            Text(
                stringResource(R.string.kachat_checks_your_words_against_every),
                color = colors.textSecondary,
                fontSize = 15.sp,
            )
            Spacer(Modifier.height(20.dp))

            PassphraseAddressPreview(
                passphrase = "",
                previewAddress = previewAddress,
                previewBalance = previewBalance,
                showsFundsHint = true,
                findAccounts = findAccounts,
                addressesAtZero = addressesAtZero,
                onSelectionChange = onImportChoiceChange,
                onSearchingChange = onSearchingChange,
                enabled = !isBusy,
            )

            Spacer(Modifier.height(20.dp))

            Button(
                onClick = onImport,
                enabled = !isSearching && !isBusy,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                // iOS: Color.gray while searching, at the half opacity of a disabled plain button.
                // black on the accent, white on the grey (iOS 1c54aa68, audit 2026-12-10-3 L15)
                colors = ButtonDefaults.buttonColors(
                    containerColor = KaspaTeal,
                    contentColor = Color.Black,
                    disabledContainerColor = Color(0xFF8E8E93).copy(alpha = 0.5f),
                    disabledContentColor = Color.White.copy(alpha = 0.5f),
                ),
                shape = RoundedCornerShape(14.dp),
            ) {
                if (isBusy) {
                    // disabled while busy: the grey takes white
                    com.kachat.app.ui.theme.IosActivityIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                } else if (isSearching) {
                    // Import waits for the search to pick the account.
                    com.kachat.app.ui.theme.IosActivityIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.finding_your_address), fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                } else {
                    Text(stringResource(R.string.import_label), fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                }
            }

            // The search is a network round trip: never the only way forward.
            if (isSearching && !isBusy) {
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onSkipSearch, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.skip_search_import_address_0),
                        color = KaspaTeal,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** Plain-language explainer. Back only, so reading about it always returns to the step it was
 *  opened from: the question, or the entry step, which links it too. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PassphraseExplainerStep(mode: PassphraseMode, onBack: () -> Unit) {
    val colors = LocalAppColors.current
    Scaffold(
        containerColor = colors.background,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.what_is_a_passphrase), color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp) },
                navigationIcon = { SheetBarButton(stringResource(R.string.back), onClick = onBack, modifier = Modifier.padding(start = 12.dp), color = colors.textPrimary) },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = colors.background)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            PassphraseExplainerSection(
                stringResource(R.string.seed_phrase_explainer_short_version),
                stringResource(R.string.a_passphrase_is_an_extra_word_or)
            )
            PassphraseExplainerSection(
                stringResource(R.string.it_does_not_lock_your_account),
                stringResource(R.string.this_is_the_part_people_get_wrong)
            )
            PassphraseExplainerSection(
                stringResource(R.string.why_anyone_bothers),
                stringResource(R.string.if_someone_finds_your_written_12_or)
            )
            PassphraseExplainerSection(
                stringResource(R.string.the_catch),
                stringResource(R.string.there_is_no_reset_and_no_recovery)
            )
            PassphraseExplainerSection(
                stringResource(R.string.one_more_thing_to_know),
                stringResource(R.string.if_you_type_the_wrong_passphrase_nothing)
            )
            PassphraseExplainerSection(
                stringResource(R.string.so_do_you_need_one),
                if (mode == PassphraseMode.CREATE)
                    stringResource(R.string.if_you_are_not_sure_choose_no)
                else
                    stringResource(R.string.if_you_never_set_one_up_choose)
            )
        }
    }
}

@Composable
private fun PassphraseExplainerSection(title: String, body: String) {
    val colors = LocalAppColors.current
    Column {
        Text(title, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        Spacer(Modifier.height(6.dp))
        Text(body, color = colors.textSecondary, fontSize = 15.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PassphraseInputField(
    value: String,
    onValueChange: (String) -> Unit,
    reveal: Boolean,
    /** Null on the second field: iOS has one eye, on the first. */
    onToggleReveal: (() -> Unit)?,
    placeholder: String,
    enabled: Boolean = true,
) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp)),
        placeholder = { Text(placeholder, color = LocalAppColors.current.textTertiary, fontSize = 17.sp) },
        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 17.sp),
        singleLine = true,
        visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
        // Password keyboard even while revealed: a visual transformation doesn't change what the
        // IME is told, and only the Password type keeps keyboards from learning, suggesting or
        // syncing what is typed (audit AND-030).
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            capitalization = KeyboardCapitalization.None,
            autoCorrect = false
        ),
        trailingIcon = onToggleReveal?.let { toggle ->
            {
                IconButton(onClick = toggle, enabled = enabled) {
                    Icon(
                        if (reveal) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = if (reveal) stringResource(R.string.hide) else stringResource(R.string.show),
                        tint = LocalAppColors.current.textSecondary,
                    )
                }
            }
        },
        colors = TextFieldDefaults.colors(
            focusedContainerColor = LocalAppColors.current.surface,
            unfocusedContainerColor = LocalAppColors.current.surface,
            focusedTextColor = LocalAppColors.current.textPrimary,
            unfocusedTextColor = LocalAppColors.current.textPrimary,
            // Disabled only while the account is being made: same field, its text dimmed.
            disabledContainerColor = LocalAppColors.current.surface,
            disabledTextColor = LocalAppColors.current.textSecondary,
            cursorColor = KaspaTeal,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent
        )
    )
}

/**
 * Dark: the near-black of the K app icon's dark version, with its green cast, rather than the app's
 * usual true black (iOS 58cfbf6f). Light (iOS 63daa3ed `pageBackground`, owner 2026-12-10): a white
 * with the same faint green cast. Scoped to the sign-in screen on purpose - it is the one place
 * the product introduces itself.
 */
internal val KaChatSignInBackground: Color
    @Composable @androidx.compose.runtime.ReadOnlyComposable
    get() = if (LocalAppColors.current.isDark) Color(0xFF070D0E) else Color(0xFFF6FBFA)

/** The globe's teal (its nodes), for the glow behind the sign-in logo (iOS 58cfbf6f). */
internal val KSignInLogoGlow = Color(0xFF6BEDCC)

/** One step up from [KaChatSignInBackground], same cast, for the saved-account rows (white in
 *  Light, iOS 63daa3ed `rowBackground`). */
internal val KaChatSignInCard: Color
    @Composable @androidx.compose.runtime.ReadOnlyComposable
    get() = if (LocalAppColors.current.isDark) Color(0xFF1A2624) else Color.White

/**
 * FLAG_SECURE (no screenshots, screen recording or Recents thumbnail) for as long as the calling
 * screen is composed. Counted per window, because the onboarding steps that use it follow one
 * another: on seed step -> passphrase step the next screen adds the flag before the previous one
 * is disposed, and a plain clear on dispose would lift it while the passphrase is on screen
 * (audit AND-030). The flag is cleared only when the last secure screen goes.
 */
@Composable
internal fun SecureWindowWhileShown() {
    SecureWindowWhileShown((LocalContext.current as? Activity)?.window)
}

/**
 * The same, on a given [window] (a dialog's own, say): the seed and key screens go through this
 * count too rather than setting and clearing the flag themselves, so one of them leaving can't
 * lift it from another secure screen on the same window (audit 2026-12-07 L26).
 */
@Composable
internal fun SecureWindowWhileShown(window: android.view.Window?) {
    DisposableEffect(window) {
        if (window != null) SecureWindowCount.acquire(window)
        onDispose {
            if (window != null) SecureWindowCount.release(window)
        }
    }
}

private object SecureWindowCount {
    private val counts = java.util.WeakHashMap<android.view.Window, Int>()

    fun acquire(window: android.view.Window) {
        val n = counts[window] ?: 0
        counts[window] = n + 1
        if (n == 0) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    fun release(window: android.view.Window) {
        val n = (counts[window] ?: 1) - 1
        if (n <= 0) {
            counts.remove(window)
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            counts[window] = n
        }
    }
}

/**
 * The sign-in screen's notice for someone who came from a gift, invite or gift request link (iOS b5b43d9f `LinkWaitingCard`):
 * a solid card in the Create New Account button's color, with a title and what to do.
 */
@Composable
private fun LinkWaitingCard(
    link: com.kachat.app.services.covenants.KaspaGiftLinkRouter.Link,
    modifier: Modifier = Modifier,
) {
    val ask = link as? com.kachat.app.services.covenants.KaspaGiftLinkRouter.Link.Ask
    var askName by remember(link) { mutableStateOf<String?>(null) }
    if (ask != null) {
        val names = androidx.hilt.navigation.compose.hiltViewModel<com.kachat.app.viewmodels.GiftRequestViewModel>().names
        LaunchedEffect(ask.link.address) {
            if (!com.kachat.app.services.kachatnames.KachatNamesService.isEnabled) return@LaunchedEffect
            // asked again a few times: null is both "no username" and "couldn't check" (K opening from the link, the
            // network not up yet), so one miss doesn't leave the card nameless (iOS e15d1503)
            for (attempt in 0 until 6) {
                val name = try {
                    names.verifiedUsername(ask.link.address)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (name != null) {
                    askName = name
                    return@LaunchedEffect
                }
                kotlinx.coroutines.delay((5L + attempt * 5L) * 1_000L)
            }
        }
    }
    val icon = when (link) {
        is com.kachat.app.services.covenants.KaspaGiftLinkRouter.Link.Gift -> com.kachat.app.ui.theme.IosSymbols.GiftFill
        is com.kachat.app.services.covenants.KaspaGiftLinkRouter.Link.Invite -> Icons.Default.Email
        is com.kachat.app.services.covenants.KaspaGiftLinkRouter.Link.Ask -> Icons.Default.PanTool
    }
    val title = when (link) {
        is com.kachat.app.services.covenants.KaspaGiftLinkRouter.Link.Gift -> stringResource(R.string.lwb5_gift_title)
        is com.kachat.app.services.covenants.KaspaGiftLinkRouter.Link.Invite -> stringResource(R.string.lwb5_invite_title)
        is com.kachat.app.services.covenants.KaspaGiftLinkRouter.Link.Ask ->
            askName?.let { stringResource(R.string.lwb5_ask_name_title, "@$it") } ?: stringResource(R.string.grui_b4_ask_for_gift)
    }
    val detail = stringResource(
        when (link) {
            is com.kachat.app.services.covenants.KaspaGiftLinkRouter.Link.Gift -> R.string.linksbb_gift_is_waiting
            is com.kachat.app.services.covenants.KaspaGiftLinkRouter.Link.Invite -> R.string.invui7e_onboarding_banner
            is com.kachat.app.services.covenants.KaspaGiftLinkRouter.Link.Ask -> R.string.grui_b4_onboarding_ask
        }
    )
    val pulse by androidx.compose.animation.core.rememberInfiniteTransition(label = "linkWaiting").animateFloat(
        initialValue = 1f, targetValue = 1.08f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(1100, easing = androidx.compose.animation.core.FastOutSlowInEasing),
            androidx.compose.animation.core.RepeatMode.Reverse,
        ),
        label = "pulse",
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .shadow(18.dp, RoundedCornerShape(20.dp), ambientColor = KaspaTeal.copy(alpha = 0.45f), spotColor = KaspaTeal.copy(alpha = 0.45f))
            .background(KaspaTeal, RoundedCornerShape(20.dp))
            .padding(16.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier
                .graphicsLayer { scaleX = pulse; scaleY = pulse }
                .size(48.dp)
                .background(Color.Black.copy(alpha = 0.85f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(24.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = Color.Black, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail, color = Color.Black.copy(alpha = 0.8f), fontSize = 15.sp)
        }
    }
}
