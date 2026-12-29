package com.kachat.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.services.WalletManager
import com.kachat.app.services.covenants.CovenantNetwork
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.KaspaNetwork
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.UtxoMath
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

@EntryPoint
@InstallIn(SingletonComponent::class)
interface DeleteAccountBalanceDeps {
    fun walletManager(): WalletManager
    fun covenantNetwork(): CovenantNetwork
    fun waitingPeriodManager(): com.kachat.app.services.covenants.WaitingPeriodManager
    fun inheritanceManager(): com.kachat.app.services.covenants.InheritanceManager
    fun kaspaGiftManager(): com.kachat.app.services.covenants.KaspaGiftManager
    fun tokenWallet(): com.kachat.app.services.tokens.TokenWallet
}

/**
 * Delete Account's Total Balance (iOS 1c54aa68 `DeleteAccountSheet.totalBalanceCard`, owner 2026-12-10): what the account's
 * chatting address and every spending address this phone derived for it hold, on the active network, so what's on it is
 * seen before it goes. Read once as the warning opens, from a node, else the REST API (only shown, nothing spends it),
 * 35 s at most; an empty answer only the REST API gave is "Couldn't check", never 0 KAS.
 */
object DeleteAccountBalance {
    /** At most this many addresses a request, one request at a time: an account can have thousands derived. */
    const val CHUNK = 500
    /** A node read alone may take 20 s before the REST API is asked (audit 2026-12-10-7 review). */
    const val LIMIT_MS = 35_000L

    /**
     * The addresses to read: [accountAddress] on the active network (an account saved on the other network keeps its own
     * encoding, which was left out: audit 2026-12-10-7 D1) and [derived], lowercased, on the active network, each once.
     */
    fun addresses(accountAddress: String, derived: List<String>, onActiveNetwork: (String) -> Boolean): List<String> {
        val seen = HashSet<String>()
        return (KaspaNetwork.accountAddressVariants(accountAddress) + derived)
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() && onActiveNetwork(it) && seen.add(it) }
    }

    /** One chunk's answer: its coins' amounts and whether only the REST API gave it. */
    data class ChunkRead(val amounts: List<Long>, val fromRest: Boolean)

    /**
     * The total over [addresses], read [CHUNK] at a time by [read]; saturating, so a display total never wraps on a bad
     * answer. Null when nothing is known: a zero only the REST API gave says nothing (requireNodeAnswer).
     */
    suspend fun total(addresses: List<String>, read: suspend (List<String>) -> ChunkRead): Long? {
        if (addresses.isEmpty()) return null
        var total = 0L
        var restOnly = false
        for (chunk in addresses.chunked(CHUNK)) {
            val answer = read(chunk)
            if (answer.fromRest) restOnly = true
            total = answer.amounts.fold(total, UtxoMath::addingSaturated)
        }
        return if (total == 0L && restOnly) null else total
    }
}

/** What [DeleteAccountTotalBalanceCard] shows: still reading, the total, or that it couldn't check. */
private sealed interface BalanceAnswer {
    data object Reading : BalanceAnswer
    data class Known(val sompi: Long) : BalanceAnswer
    data object Unknown : BalanceAnswer
}

/** "Total Balance" above Delete on the Delete Account warning (iOS 1c54aa68 `totalBalanceCard`). */
@Composable
fun DeleteAccountTotalBalanceCard(accountAddress: String) {
    val context = LocalContext.current
    val colors = LocalAppColors.current
    val deps = remember {
        runCatching {
            dagger.hilt.android.EntryPointAccessors.fromApplication(context.applicationContext, DeleteAccountBalanceDeps::class.java)
        }.getOrNull()
    }
    var answer by remember(accountAddress) { mutableStateOf<BalanceAnswer>(BalanceAnswer.Reading) }
    // read once as the warning opens; closing it stops the read (the effect leaves composition)
    LaunchedEffect(accountAddress) {
        if (deps == null) {
            answer = BalanceAnswer.Unknown
            return@LaunchedEffect
        }
        val addresses = DeleteAccountBalance.addresses(
            accountAddress,
            // the addresses this phone derived for the account: no key needed, so a signed-out account works too
            deps.walletManager().cachedSpendingAddresses(accountAddress),
            KaspaNetwork::isOnActiveNetwork,
        )
        val sompi = try {
            // the read or the time limit, whichever comes first: the read is stopped then
            withTimeoutOrNull(DeleteAccountBalance.LIMIT_MS) {
                DeleteAccountBalance.total(addresses) { chunk ->
                    val read = deps.covenantNetwork().coinsSourced(chunk)
                    DeleteAccountBalance.ChunkRead(read.coins.map { it.utxoEntry.amount }, read.fromRest)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        answer = sompi?.let { BalanceAnswer.Known(it) } ?: BalanceAnswer.Unknown
    }
    val title = stringResource(R.string.total_balance)
    val couldntCheck = stringResource(R.string.couldnt_check)
    val shown = when (val now = answer) {
        is BalanceAnswer.Known -> "${KaspaUnit.plain(now.sompi)} ${KaspaUnit.symbol}"
        BalanceAnswer.Unknown -> couldntCheck
        BalanceAnswer.Reading -> null
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .background(com.kachat.app.ui.theme.KPalette.subtleFill, RoundedCornerShape(16.dp))
            .border(1.dp, com.kachat.app.ui.theme.KPalette.hairline, RoundedCornerShape(16.dp))
            .padding(16.dp)
            .clearAndSetSemantics { contentDescription = listOfNotNull(title, shown).joinToString(", ") },
    ) {
        Icon(Icons.Default.AccountBalanceWallet, contentDescription = null, tint = KaspaTeal, modifier = Modifier.width(28.dp).size(24.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
            Text(title, color = colors.textSecondary, fontSize = 15.sp)
            when (val now = answer) {
                is BalanceAnswer.Known -> Text(
                    shown.orEmpty(),
                    color = if (now.sompi > 0) colors.textPrimary else colors.textSecondary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                BalanceAnswer.Unknown -> Text(couldntCheck, color = colors.textSecondary, fontSize = 17.sp)
                BalanceAnswer.Reading -> androidx.compose.foundation.layout.Box(Modifier.height(24.dp), contentAlignment = Alignment.CenterStart) {
                    com.kachat.app.ui.theme.IosActivityIndicator(color = colors.textSecondary)
                }
            }
        }
    }
}

/**
 * Under Delete Account's Total Balance (iOS 0c5a227d `DeleteAccountSheet.covenantsNote`, audit 2026-12-16 MON-2): the total is
 * the account's addresses, and Kaspa in vaults and gifts isn't on them. Signed in, what Covenants holds (Timed Vaults,
 * Inheritance Vaults, gifts not yet opened); signed out, only that it has vaults is known. Nothing to say: nothing shown.
 */
@Composable
fun DeleteAccountCovenantsNote(accountAddress: String) {
    val context = LocalContext.current
    val deps = remember {
        runCatching {
            dagger.hilt.android.EntryPointAccessors.fromApplication(context.applicationContext, DeleteAccountBalanceDeps::class.java)
        }.getOrNull()
    } ?: return
    val active by deps.walletManager().activeAddressFlow.collectAsState()
    val loggedOut by deps.walletManager().loggedOutFlow.collectAsState()
    val isSignedIn = !loggedOut && active?.let { KaspaNetwork.isSameAccount(it, accountAddress) } == true
    val waiting by deps.waitingPeriodManager().totalSompiFlow.collectAsState()
    val inheritanceHeld by deps.inheritanceManager().held.collectAsState()
    val given by deps.kaspaGiftManager().given.collectAsState()
    val giftStates by deps.kaspaGiftManager().states.collectAsState()
    val note = if (!isSignedIn) {
        val hasVaults = remember(accountAddress) {
            runCatching {
                com.kachat.app.services.covenants.VaultRecovery.setups(com.kachat.app.services.covenants.CovenantStore.prefs(context), accountAddress).isNotEmpty() ||
                    com.kachat.app.services.covenants.InheritanceManager.hasSavedVaults(context, accountAddress)
            }.getOrDefault(false)
        }
        if (hasVaults) stringResource(R.string.integ_delete_has_vaults) else null
    } else {
        val held = remember(waiting, inheritanceHeld, given, giftStates) {
            UtxoMath.addingSaturated(
                UtxoMath.addingSaturated(waiting, deps.inheritanceManager().totalSompi),
                com.kachat.app.services.covenants.KaspaGiftManager.lockedSompi(given, giftStates),
            )
        }
        if (held > 0L) stringResource(R.string.integ_delete_not_counted, "${KaspaUnit.plain(held)} ${KaspaUnit.symbol}") else null
    }
    if (note != null) {
        Text(
            note,
            color = LocalAppColors.current.warning,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * kUSDT isn't in Total Balance either (iOS 3404f8b7 `DeleteAccountSheet.tokenNote`, audit 2026-12-29). Signed in and looked
 * up, how much; else only that it isn't counted, when the account ever had some here.
 */
@Composable
fun DeleteAccountTokenNote(accountAddress: String) {
    val context = LocalContext.current
    val deps = remember {
        runCatching {
            dagger.hilt.android.EntryPointAccessors.fromApplication(context.applicationContext, DeleteAccountBalanceDeps::class.java)
        }.getOrNull()
    } ?: return
    val wallet = deps.tokenWallet()
    val active by deps.walletManager().activeAddressFlow.collectAsState()
    val loggedOut by deps.walletManager().loggedOutFlow.collectAsState()
    val held by wallet.holdingsFlow.collectAsState()
    val token = com.kachat.app.services.tokens.WalletToken.KUSDT
    val isSignedIn = !loggedOut && active?.let { KaspaNetwork.isSameAccount(it, accountAddress) } == true
    val hadSome = remember(accountAddress) { wallet.hasEverHeld(accountAddress, token) }
    val note = when {
        isSignedIn && wallet.holdingsKnown -> {
            val units = remember(held) { wallet.holdings(token).fold(0L) { sum, one -> UtxoMath.addingSaturated(sum, one.units) } }
            if (units > 0L) stringResource(R.string.s561_not_counted, com.kachat.app.services.tokens.TokenAmount.amount(units, token)) else null
        }
        hadSome -> stringResource(R.string.s561_kusdt_not_counted)
        else -> null
    } ?: return
    Text(
        note,
        color = LocalAppColors.current.warning,
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}
