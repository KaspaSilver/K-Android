package com.kachat.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.PhoneIphone
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.services.quantumsafe.QuantumSafe
import com.kachat.app.services.quantumsafe.QuantumSafeAccount
import com.kachat.app.services.quantumsafe.QuantumSafeChatKeyStore
import com.kachat.app.services.quantumsafe.QuantumSafeKeyService
import com.kachat.app.ui.theme.IosSymbols
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// What people see of quantum-safe private chats (iOS QuantumSafeViews.swift, QUANTUM_SAFE_CHATS.md section 10): a
// shield in the chat's header, a line where it starts, a held message's Quantum-Safe row, User Info's Encryption row,
// and Settings > Account > Quantum-Safe Chats (also in Help & About).

@EntryPoint
@InstallIn(SingletonComponent::class)
interface QuantumSafeViewDeps {
    fun walletManager(): com.kachat.app.services.WalletManager
    fun quantumSafeKeys(): QuantumSafeKeyService
}

@Composable
internal fun rememberQuantumSafeDeps(): QuantumSafeViewDeps {
    val context = LocalContext.current
    return remember(context) { EntryPointAccessors.fromApplication(context.applicationContext, QuantumSafeViewDeps::class.java) }
}

/** Where a private chat stands (iOS `QuantumSafeChatStatus`). */
enum class QuantumSafeChatStatus {
    /** The chat has a quantum-safe key: everything sent in it from now on, both ways, is quantum-safe. */
    PROTECTED,
    /** Their key is on chain: your next text starts it. */
    NEXT_MESSAGE,
    /** Their K hasn't published a key (not updated, or another app). */
    STANDARD;

    val labelRes: Int
        get() = when (this) {
            PROTECTED -> R.string.qs56_quantum_safe
            NEXT_MESSAGE -> R.string.qs56_next_message
            STANDARD -> R.string.qs56_standard
        }

    companion object {
        fun of(address: String, keys: QuantumSafeKeyService): QuantumSafeChatStatus = when {
            QuantumSafeChatKeyStore.keys(address).isNotEmpty() -> PROTECTED
            QuantumSafe.sends && keys.pinned(address) != null -> NEXT_MESSAGE
            else -> STANDARD
        }
    }
}

/** Settings > Account > Quantum-Safe Chats and Help & About's row, pushed (iOS `QuantumSafeChatsView`). */
@Composable
fun QuantumSafeChatsScreen(onBack: () -> Unit) {
    val colors = LocalAppColors.current
    Column(Modifier.fillMaxSize().background(colors.background)) {
        com.kachat.app.ui.screens.tokens.TokenPushedTopBar(title = stringResource(R.string.qs56_title), onBack = onBack)
        QuantumSafeChatsBody(Modifier.padding(bottom = LocalDockInset.current))
    }
}

/** The same, as a sheet with Done: what the start line, the Encryption rows and a message's row open. */
@Composable
fun QuantumSafeChatsSheet(onDismiss: () -> Unit) {
    IosFullSheet(onDismissed = onDismiss, swipeToDismiss = true, grouped = true) { close ->
        androidx.activity.compose.BackHandler { close() }
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            SheetNavBar(
                title = stringResource(R.string.qs56_title),
                trailing = { SheetBarButton(stringResource(R.string.qs56_done), onClick = close) },
            )
            QuantumSafeChatsBody()
        }
    }
}

@Composable
private fun QuantumSafeChatsBody(modifier: Modifier = Modifier) {
    val colors = LocalAppColors.current
    val deps = rememberQuantumSafeDeps()
    var protectedCount by remember { mutableIntStateOf(0) }
    var published by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.Default) {
            // sets the chat keys' account when nothing has yet
            runCatching { QuantumSafeAccount.keys(deps.walletManager()) }
            protectedCount = QuantumSafeChatKeyStore.peers().size
            published = runCatching { deps.quantumSafeKeys().isPublished(deps.walletManager().getAddress()) }.getOrDefault(false)
        }
    }
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 40.dp, bottom = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(IosSymbols.LockShieldFill, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(54.dp))
            Text(stringResource(R.string.qs56_title), color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.qs56_intro), color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center)
        }
        SettingsFormSection(title = null, footer = stringResource(R.string.qs56_key_footer)) {
            ValueRow(stringResource(R.string.qs56_your_key), stringResource(if (published) R.string.qs56_published else R.string.qs56_not_published))
            HorizontalDivider(color = colors.divider, modifier = Modifier.padding(horizontal = 16.dp))
            ValueRow(stringResource(R.string.qs56_protected_chats), "$protectedCount")
        }
        SettingsFormSection(title = stringResource(R.string.qs56_how_it_works)) {
            Point(com.kachat.app.ui.theme.IosSymbols.BubbleLeftAndBubbleRight, stringResource(R.string.qs56_point_starts))
            HorizontalDivider(color = colors.divider, modifier = Modifier.padding(start = 54.dp, end = 16.dp))
            Point(Icons.Outlined.PhoneIphone, stringResource(R.string.qs56_point_devices))
            HorizontalDivider(color = colors.divider, modifier = Modifier.padding(start = 54.dp, end = 16.dp))
            Point(Icons.Outlined.ErrorOutline, stringResource(R.string.qs56_point_older))
        }
    }
}

@Composable
private fun ValueRow(label: String, value: String) {
    val colors = LocalAppColors.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = colors.textPrimary, fontSize = 17.sp, modifier = Modifier.weight(1f))
        Text(value, color = colors.textSecondary, fontSize = 17.sp, textAlign = TextAlign.End)
    }
}

@Composable
private fun Point(icon: ImageVector, text: String) {
    val colors = LocalAppColors.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
        }
        Text(text, color = colors.textPrimary, fontSize = 15.sp, modifier = Modifier.weight(1f))
    }
}

/** The line above a chat's first quantum-safe message (iOS `QuantumSafeStartLine`): tapping it says how it works. */
@Composable
fun QuantumSafeStartLine(onTap: () -> Unit) {
    val shape = RoundedCornerShape(percent = 50)
    val colors = LocalAppColors.current
    val hint = stringResource(R.string.qs56_start_line_hint)
    Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier
                .background(KaspaTeal.copy(alpha = 0.12f), shape)
                .border(0.5.dp, colors.textPrimary.copy(alpha = 0.06f), shape)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onTap)
                .semantics(mergeDescendants = true) { contentDescription = hint }
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(IosSymbols.LockShieldFill, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(12.dp))
            Text(
                stringResource(R.string.qs56_start_line),
                color = KaspaTeal, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
            )
        }
    }
}

/** User Info's and Group Info's Encryption row: the status, a tap says how it works. */
@Composable
fun QuantumSafeEncryptionRow(status: String, onTap: () -> Unit) {
    val colors = LocalAppColors.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onTap).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.qs56_encryption), color = colors.textPrimary, fontSize = 17.sp)
        Spacer(Modifier.width(12.dp))
        Text(status, color = colors.textSecondary, fontSize = 17.sp, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
    }
}

/** Spacer for the header's shield beside the name. */
internal val QUANTUM_SAFE_HEADER_SHIELD = 11.dp

@Composable
internal fun QuantumSafeHeaderShield() {
    val label = stringResource(R.string.qs56_quantum_safe)
    Icon(
        IosSymbols.LockShieldFill, contentDescription = label, tint = KaspaTeal,
        modifier = Modifier.size(QUANTUM_SAFE_HEADER_SHIELD).height(QUANTUM_SAFE_HEADER_SHIELD),
    )
}
