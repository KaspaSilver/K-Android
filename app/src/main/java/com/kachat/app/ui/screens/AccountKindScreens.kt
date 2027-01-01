package com.kachat.app.ui.screens

import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.viewmodels.WalletViewModel

/** The sign-in page's buttons, the same in Light and Dark: white reads on it (6 to 1) (iOS 5.6 `buttonColor`). */
internal val SignInButtonColor = Color(0xFF0F6E65)

/**
 * One of the sign-in page's full-width buttons, all in one dark teal with white text (iOS 5.6 `signInButton`, owner
 * 2026-12-16). [count]: the number beside Saved Accounts, in a capsule.
 */
@Composable
internal fun SignInPageButton(
    title: String,
    icon: ImageVector,
    enabled: Boolean = true,
    busy: Boolean = false,
    count: Int? = null,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = SignInButtonColor,
            contentColor = Color.White,
            disabledContainerColor = SignInButtonColor,
            disabledContentColor = Color.White,
        ),
        shape = RoundedCornerShape(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (busy) {
                com.kachat.app.ui.theme.IosActivityIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
            } else {
                Icon(icon, contentDescription = null, tint = Color.White)
            }
            Spacer(Modifier.width(8.dp))
            Text(title, fontSize = 17.sp, color = Color.White)
            if (count != null) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = java.text.NumberFormat.getIntegerInstance(com.kachat.app.util.AppText.locale).format(count),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.2f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
    }
}

/** A kind's icon, as its rows and switches show it (iOS 5.7 `AccountKind.icon`). */
internal val com.kachat.app.services.AccountKind.icon: ImageVector
    get() = when (this) {
        com.kachat.app.services.AccountKind.SOCIAL -> com.kachat.app.ui.theme.IosSymbols.SquareGrid2x2
        com.kachat.app.services.AccountKind.CHAT_ONLY -> com.kachat.app.ui.theme.IosSymbols.BubbleLeftAndBubbleRight
        com.kachat.app.services.AccountKind.WALLET_ONLY -> com.kachat.app.ui.theme.IosSymbols.WalletPass
    }

/**
 * "What kind of account?" (iOS 5.7 `kindChoices`, owner 2026-12-31): the three kinds, All Features first, then Cancel. Asked
 * by Create New Account, Import Existing Account and Create with a Passphrase. Drawn while [isUp].
 */
@Composable
internal fun AccountKindQuestion(
    isUp: Boolean,
    title: String,
    note: String,
    onDone: () -> Unit,
    onPick: (com.kachat.app.services.AccountKind) -> Unit,
) {
    com.kachat.app.ui.components.PanelQuestion(
        question = if (isUp) com.kachat.app.ui.components.PanelMenu.Question(title, note) else null,
        choices = com.kachat.app.services.AccountKind.entries.map { kind ->
            com.kachat.app.ui.components.FloatingActionItem(
                stringResource(kind.titleRes), kind.icon, hint = stringResource(kind.summaryRes), showsHint = true,
            ) { onPick(kind) }
        } + com.kachat.app.ui.components.FloatingActionItem(
            stringResource(R.string.cancel), androidx.compose.material.icons.Icons.Default.Close, startsGroup = true,
        ) {},
        onDone = onDone,
    )
}

/** On a saved account that isn't All Features: which kind it is (iOS 5.7 `AccountKindTag`). */
@Composable
fun AccountKindTag(kind: com.kachat.app.services.AccountKind, modifier: Modifier = Modifier) {
    Text(
        text = stringResource(kind.titleRes),
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        color = KaspaTeal,
        maxLines = 1,
        softWrap = false,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(KaspaTeal.copy(alpha = 0.15f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

/**
 * The accounts saved on this phone, behind the sign-in screen's Saved Accounts (iOS 5.6 `SavedAccountsView`, owner
 * 2026-12-16; they filled that screen before): tap one to sign in, the pencil renames or deletes it. The last one
 * deleted, there's nothing to pick here any more: back to the sign-in screen.
 */
@Composable
fun SavedAccountsScreen(viewModel: WalletViewModel, onBack: () -> Unit) {
    val colors = LocalAppColors.current
    val accounts by viewModel.accounts.collectAsState()
    val biometricAccountLoginEnabled by viewModel.biometricAccountLoginEnabled.collectAsState()
    val isAccountActionRunning by viewModel.isAccountActionRunning.collectAsState()
    val backupPending by viewModel.accountBackupStatus.pendingAddresses.collectAsState()
    // The pencil's panel: Rename or Delete for one saved account, over the whole screen (iOS 4b37172c).
    val accountMenu = remember { com.kachat.app.ui.components.PanelMenu() }
    val latestOnBack by rememberUpdatedState(onBack)
    LaunchedEffect(accounts.isEmpty()) { if (accounts.isEmpty()) latestOnBack() }
    androidx.activity.compose.BackHandler(onBack = onBack)

    Surface(color = KaChatSignInBackground, modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                SheetBarBackButton(onBack, Modifier.padding(start = 16.dp, top = 8.dp))
                Text(
                    text = stringResource(R.string.saved_accounts),
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 8.dp),
                )
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 5.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(accounts, key = { it.address }) { account ->
                        SavedAccountCard(
                            account = account,
                            accountMenu = accountMenu,
                            requireBiometricLogin = biometricAccountLoginEnabled,
                            notBackedUp = account.address in backupPending,
                            // one account action at a time: each replaces the active account
                            enabled = !isAccountActionRunning,
                            onLogin = { viewModel.login(account.address) },
                            onRename = { newName -> viewModel.renameAccount(account.address, newName) },
                            onDelete = { viewModel.deleteWallet(account.address) },
                        )
                    }
                    item { Spacer(Modifier.navigationBarsPadding()) }
                }
            }
            com.kachat.app.ui.components.PanelMenuOverlay(accountMenu)
        }
    }
}

/**
 * The Kaspa logo and everything the account holds (iOS 5.6 `TotalKaspaLabel`): a wallet-only account's top bar, where a
 * social account has its Chatting Address's balance or the fund button ([FundOrBalance]). [isMasked]: Wallet's eye.
 */
@Composable
fun TotalKaspaLabel(isMasked: Boolean = false) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val deps = remember {
        runCatching {
            dagger.hilt.android.EntryPointAccessors.fromApplication(context.applicationContext, FundChattingAddressDeps::class.java)
        }.getOrNull()
    } ?: return
    val walletService = remember(deps) { deps.walletService() }
    val main by walletService.balance.collectAsState()
    val known by walletService.balanceKnown.collectAsState()
    val noted by com.kachat.app.services.TotalKaspa.others.collectAsState()
    val account = remember(main) { runCatching { deps.walletManager().getActiveAccount()?.address }.getOrNull() }
    // a new account's other addresses hold nothing until they're read
    val cachedOthers = remember(main, account) {
        walletService.cachedSpendingAddressList().takeIf { it.isNotEmpty() }?.sumOf { it.balanceSompi.coerceAtLeast(0) }
    }
    val total = com.kachat.app.services.TotalKaspa.total(account, main.takeIf { known }, noted, cachedOthers)
    val masked = stringResource(R.string.total_balance)
    val text = when {
        isMasked -> com.kachat.app.ui.screens.portfolio.MASKED_AMOUNT
        total != null -> "${com.kachat.app.util.KaspaUnit.plain(total)} ${com.kachat.app.util.KaspaUnit.symbol}"
        else -> "-- ${com.kachat.app.util.KaspaUnit.symbol}"
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.androidx_semantics(masked, text),
    ) {
        androidx.compose.foundation.Image(
            painter = androidx.compose.ui.res.painterResource(R.drawable.ic_kaspa_logo),
            contentDescription = null,
            modifier = Modifier.size(15.dp),
        )
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = LocalAppColors.current.textSecondary, maxLines = 1)
    }
}

private fun Modifier.androidx_semantics(label: String, value: String): Modifier =
    this.then(androidx.compose.ui.Modifier.semantics(mergeDescendants = true) {
        contentDescription = label
        stateDescription = value
    })

/**
 * Settings > Appearance > Account Type (iOS 5.7, owner 2026-12-31): All Features with both off. Each switch asks first
 * ("Switch to Chat Only?"), showing the answer being asked about, and goes back on Cancel. [onSwitch]: sign out and straight
 * back in as that kind ([WalletViewModel.changeKind]).
 */
@Composable
internal fun AccountTypeSection(onSwitch: (com.kachat.app.services.AccountKind) -> Unit) {
    val current by com.kachat.app.services.AccountKind.flow.collectAsState()
    var asked by remember { mutableStateOf<com.kachat.app.services.AccountKind?>(null) }
    val shown = asked ?: current
    SettingsFormSection(title = stringResource(R.string.s57_account_type), footer = stringResource(R.string.s57_account_type_footer)) {
        listOf(com.kachat.app.services.AccountKind.CHAT_ONLY, com.kachat.app.services.AccountKind.WALLET_ONLY).forEachIndexed { index, kind ->
            if (index > 0) SettingsDivider(inset = IosRowTextInset)
            SettingsSwitchItem(stringResource(kind.titleRes), checked = shown == kind, icon = kind.icon) { on ->
                asked = if (on) kind else com.kachat.app.services.AccountKind.SOCIAL
            }
        }
    }
    val question = asked
    com.kachat.app.ui.components.PanelQuestion(
        question = question?.let {
            com.kachat.app.ui.components.PanelMenu.Question(
                stringResource(R.string.s57_switch_to, stringResource(it.titleRes)), stringResource(it.switchNoteRes),
            )
        },
        choices = listOf(
            com.kachat.app.ui.components.FloatingActionItem(
                stringResource(R.string.s57_switch), (question ?: com.kachat.app.services.AccountKind.SOCIAL).icon,
            ) { question?.let(onSwitch) },
            com.kachat.app.ui.components.FloatingActionItem(
                stringResource(R.string.cancel), androidx.compose.material.icons.Icons.Default.Close, startsGroup = true,
            ) {},
        ),
        onDone = { asked = null },
    )
}

/**
 * A chat-only account's Profile, where the posts would be (iOS 5.7 `ChatOnlyProfileCards`, owner 2026-12-31): its Chatting
 * Address with what it holds, its Kaspa Gifts and its usernames, on Wallet's squares. It has no Wallet tab.
 */
@Composable
internal fun ChatOnlyProfileCards(
    viewModel: WalletViewModel,
    navController: androidx.navigation.NavController,
    gifts: com.kachat.app.viewmodels.KaspaGiftViewModel = androidx.hilt.navigation.compose.hiltViewModel(),
    expiredNamesVm: KachatExpiredNamesViewModel = androidx.hilt.navigation.compose.hiltViewModel(),
) {
    val address by viewModel.address.collectAsState()
    val balance by viewModel.knownChattingSompi.collectAsState()
    val given by gifts.manager.given.collectAsState()
    val states by gifts.manager.states.collectAsState()
    val expired by expiredNamesVm.model.expired.collectAsState()
    val revision by viewModel.kachatRegistryRevision.collectAsState()
    var ownedCount by remember(address) { mutableIntStateOf(0) }
    // reloads whenever the registry moves (a name bought, renewed or transferred lands)
    LaunchedEffect(address, revision) { address?.let { owner -> viewModel.watchKachatOwnedCount(owner) { ownedCount = it } } }
    Column(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (address != null) WalletSquare(
            title = com.kachat.app.services.accountString(R.string.chatting_address),
            icon = com.kachat.app.ui.theme.IosSymbols.BubbleLeftAndBubbleRightFill,
            detail = balance?.let { "${com.kachat.app.util.KaspaUnit.plain(it)} ${com.kachat.app.util.KaspaUnit.symbol}" } ?: "--",
            onClick = { navController.navigate("identity_address_detail?sends=true") { launchSingleTop = true } },
            modifier = Modifier.fillMaxWidth().height(116.dp),
        )
        Row(Modifier.fillMaxWidth().height(116.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // what the gifts nobody has opened yet hold
            val locked = com.kachat.app.services.covenants.KaspaGiftManager.lockedSompi(given, states)
            WalletSquare(
                title = stringResource(R.string.covuibb_kaspa_gifts),
                icon = com.kachat.app.ui.theme.IosSymbols.GiftFill,
                detail = "${com.kachat.app.util.KaspaUnit.plain(locked)} ${com.kachat.app.util.KaspaUnit.symbol}",
                onClick = { navController.navigate(com.kachat.app.ui.screens.covenants.CovenantsRoutes.GIFTS) { launchSingleTop = true } },
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            WalletSquare(
                title = stringResource(R.string.names54_your_usernames),
                icon = androidx.compose.material.icons.Icons.Filled.AlternateEmail,
                detail = "${com.kachat.app.services.kachatnames.KachatExpiredNamesModel.usernamesCount(ownedCount, expired.size)}",
                onClick = { navController.navigate("kns_domains") { launchSingleTop = true } },
                modifier = Modifier.weight(1f).fillMaxHeight(),
                badge = if (expired.isNotEmpty()) ({ KachatExpiredCountPill(expired.size) }) else null,
            )
        }
    }
}
