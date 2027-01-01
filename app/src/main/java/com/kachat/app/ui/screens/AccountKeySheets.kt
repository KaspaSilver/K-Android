package com.kachat.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.services.AccountKpubBranch
import com.kachat.app.services.accountKpub
import com.kachat.app.services.accountString
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.rememberHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Settings > Account > Extended Public Key (iOS 5.6 `AccountKpubView`, owner 2026-12-15): this account's kpub, to watch
 * it in another wallet. Laid out as Cold Storage's Watch This Account: the QR on a white card, Copy kpub, what it shows.
 * No kpub as text, as Cold Storage. Two pages when the account has both: the chatting chain and Manage Addresses' regular
 * addresses ([accountKpub]), each checked against the account's own addresses before it shows. Shown behind the seed's
 * biometric gate ("Unlock to view your extended public key").
 */
@Composable
fun AccountKpubSheet(walletManager: com.kachat.app.services.WalletManager, onDismiss: () -> Unit) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val haptic = rememberHaptics()
    var kpubs by remember { mutableStateOf<Map<AccountKpubBranch, String>>(emptyMap()) }
    var images by remember { mutableStateOf<Map<AccountKpubBranch, ImageBitmap>>(emptyMap()) }
    var loaded by remember { mutableStateOf(false) }
    var branch by remember { mutableStateOf(AccountKpubBranch.CHATTING) }
    // the sheet shows first; each key is a seed read and a few derivations
    LaunchedEffect(Unit) {
        val (found, made) = withContext(Dispatchers.Default) {
            // a chat-only account has no other addresses (iOS 5.7)
            val keys = (if (com.kachat.app.services.ChatOnly.isOn) listOf(AccountKpubBranch.CHATTING) else AccountKpubBranch.entries).mapNotNull { b -> walletManager.accountKpub(b)?.let { b to it } }.toMap()
            // "L" correction, as Cold Storage's kpub QR: a kpub is long, and a lower level scans better on screen
            keys to keys.mapNotNull { (b, kpub) -> qrBitmap(kpub)?.let { b to it } }.toMap()
        }
        kpubs = found
        images = made
        if (found[branch] == null) found.keys.firstOrNull()?.let { branch = it }
        loaded = true
    }
    val branches = AccountKpubBranch.entries.filter { kpubs[it] != null }
    val copiedText = stringResource(R.string.cold_kpub_copied)
    fun copy() {
        val kpub = kpubs[branch] ?: return
        com.kachat.app.util.copyPrivateKeyWithAutoWipe(context, kpub, label = "kpub")
        haptic(IosHaptic.SUCCESS)
        IosToasts.show(copiedText)
    }
    @Composable
    fun title(b: AccountKpubBranch): String = when (b) {
        AccountKpubBranch.CHATTING -> com.kachat.app.services.accountString(R.string.chatting_address)
        AccountKpubBranch.ADDRESSES -> stringResource(R.string.wo56_kpub_other_addresses)
    }

    IosFullSheet(onDismissed = onDismiss, swipeToDismiss = true, qrScreen = true) { close ->
        androidx.activity.compose.BackHandler { close() }
        Column(Modifier.fillMaxSize().background(qrScreenBackground()).navigationBarsPadding()) {
            SheetNavBar(
                title = stringResource(R.string.wo56_kpub_title),
                leading = { SheetBarButton(stringResource(R.string.close), onClick = close) },
                titleView = { modifier ->
                    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(24.dp).background(KaspaTeal, CircleShape), contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Visibility, contentDescription = null, tint = Color.Black, modifier = Modifier.size(13.dp))
                        }
                        Text(
                            stringResource(R.string.wo56_kpub_title),
                            color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                        )
                    }
                },
            )
            // one screen, no scrolling (owner, 2026-12-15): the title in the bar, the QR taking what's left
            Column(
                Modifier.fillMaxSize().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when {
                    !loaded -> Box(Modifier.height(272.dp), contentAlignment = Alignment.Center) {
                        com.kachat.app.ui.theme.IosActivityIndicator(color = colors.textSecondary)
                    }
                    branches.isEmpty() -> Box(Modifier.heightIn(min = 200.dp), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.wo56_kpub_couldnt), color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center)
                    }
                    else -> {
                        if (branches.size > 1) {
                            com.kachat.app.ui.components.PageCycleBar(
                                titles = branches.map { title(it) },
                                selectedIndex = branches.indexOf(branch).coerceAtLeast(0),
                                onSelect = { branch = branches[it] },
                            )
                        } else {
                            Text(title(branch), color = colors.textSecondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                if (branch == AccountKpubBranch.CHATTING) accountString(R.string.wo56_kpub_chatting_blurb)
                                else stringResource(R.string.wo56_kpub_addresses_blurb),
                                color = colors.textSecondary, fontSize = 13.sp, textAlign = TextAlign.Center,
                            )
                            Text(branch.path, color = colors.textSecondary, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                        }
                        // as big as the screen leaves, up to 240 (never under 120): the one part that gives way
                        Box(
                            Modifier
                                .weight(1f, fill = false)
                                .sizeIn(minWidth = 148.dp, minHeight = 148.dp, maxWidth = 268.dp, maxHeight = 268.dp)
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.White)
                                .border(1.dp, com.kachat.app.ui.theme.KPalette.hairline, RoundedCornerShape(16.dp))
                                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { copy() }
                                .padding(14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            val image = images[branch]
                            if (image != null) {
                                Image(image, contentDescription = null, filterQuality = FilterQuality.None, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                            } else {
                                com.kachat.app.ui.theme.IosActivityIndicator(color = Color.Gray)
                            }
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 46.dp)
                                .clip(RoundedCornerShape(50))
                                .background(KaspaTeal)
                                .clickable { copy() },
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.copy_kpub), color = Color.Black, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Column(
                            Modifier.fillMaxWidth().sendKaspaGlass(18.dp).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            KeyNote(Icons.Filled.CheckCircle, colors.success, stringResource(R.string.wo56_kpub_note_watch))
                            KeyNote(Icons.Filled.Cancel, colors.danger, stringResource(R.string.wo56_kpub_note_private))
                            KeyNote(Icons.Filled.Shield, KaspaTeal, stringResource(R.string.wo56_kpub_note_quantum))
                        }
                    }
                }
            }
        }
    }
}

/**
 * The 12 or 24 words as a Standard SeedQR for KasSigner (iOS 5.6 `SeedQRView`, owner 2026-12-15), from Settings >
 * Account > View 12 or 24 Words once revealed, and a Timed Vault's Recovery Phrase ([warning]: its own). KasSigner loads
 * it from its home screen's scan. As the iPhone: blurred while the screen is recorded or cast, and a screenshot gets the
 * same warning as the words ([com.kachat.app.ui.components.ScreenCapture]: API 35 sees both; below it a recording can't
 * be told, so the window refuses the capture there). It hides again after a minute, and the passphrase is never in it.
 * Reusable: pass the words, whether a passphrase goes with them, and what anyone with the code could do.
 */
@Composable
fun SeedQrSheet(
    words: List<String>,
    hasPassphrase: Boolean,
    onDismiss: () -> Unit,
    warning: String = stringResource(R.string.wo56_seedqr_warning),
) {
    // where a recording can't be told: the activity's window is made secure first, so the sheet's own window inherits it
    // as it's made
    com.kachat.app.ui.components.SecureWhereUndetectable()
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { ready = true }
    if (!ready) return
    val colors = LocalAppColors.current
    val wordList = remember { org.bitcoinj.crypto.MnemonicCode.INSTANCE.wordList }
    // made here, never kept in the shared QR cache: it is the seed
    val image = remember(words) { com.kachat.app.util.SeedQR.standard(words, wordList)?.let { qrBitmap(it) } }
    var shown by remember { mutableStateOf(true) }
    var showToken by remember { mutableIntStateOf(0) }
    // shown for a minute at a time, as the words are for 20 seconds
    LaunchedEffect(showToken) {
        shown = true
        delay(60_000)
        shown = false
    }
    IosFullSheet(onDismissed = onDismiss, swipeToDismiss = true, qrScreen = true) { close ->
        androidx.activity.compose.BackHandler { close() }
        // a screenshot while the code shows: "Delete That Screenshot", as the words say it (iOS `userDidTakeScreenshotNotification`)
        com.kachat.app.ui.components.ScreenshotWarning(enabled = shown)
        Column(Modifier.fillMaxSize().background(qrScreenBackground()).navigationBarsPadding()) {
            SheetNavBar(
                title = stringResource(R.string.wo56_seedqr_title),
                trailing = { SheetBarButton(stringResource(R.string.done), onClick = close) },
            )
            Column(
                Modifier.fillMaxSize().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    stringResource(R.string.wo56_seedqr_scan_hint),
                    color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center,
                )
                Box(
                    Modifier
                        .weight(1f, fill = false)
                        .sizeIn(minWidth = 172.dp, minHeight = 172.dp, maxWidth = 312.dp, maxHeight = 312.dp)
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White)
                        .border(1.dp, com.kachat.app.ui.theme.KPalette.hairline, RoundedCornerShape(16.dp))
                        .padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        // blurred while the screen is recorded or mirrored (iOS `SecureView`)
                        shown && image != null -> com.kachat.app.ui.components.HiddenWhileRecorded(Modifier.fillMaxSize()) {
                            Image(image, contentDescription = null, filterQuality = FilterQuality.None, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                        }
                        !shown -> Column(
                            Modifier.fillMaxSize().clickable { showToken++ },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(Icons.Filled.VisibilityOff, contentDescription = null, tint = Color.Gray, modifier = Modifier.size(34.dp))
                            Spacer(Modifier.height(10.dp))
                            Text(stringResource(R.string.wo56_seedqr_tap_to_show), color = Color.Gray, fontSize = 15.sp, textAlign = TextAlign.Center)
                        }
                        else -> Text(stringResource(R.string.wo56_seedqr_couldnt), color = Color.Gray, fontSize = 15.sp, textAlign = TextAlign.Center)
                    }
                }
                Column(
                    Modifier.fillMaxWidth().sendKaspaGlass(18.dp).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    KeyNote(Icons.Filled.Cancel, colors.danger, warning)
                    if (hasPassphrase) {
                        KeyNote(Icons.Filled.Key, Color(0xFFFF9500), stringResource(R.string.wo56_seedqr_passphrase_note))
                    }
                }
            }
        }
    }
}

/** A note under the QR: its icon, then the text (iOS `note`). */
@Composable
private fun KeyNote(icon: ImageVector, tint: Color, text: String) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        Text(text, color = LocalAppColors.current.textSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
    }
}

/** [content] as a QR at one pixel per module, error correction L (ZXing's default; numeric mode for an all-digit
 *  message, as a Standard SeedQR needs: 25 by 25 for 12 words, 29 by 29 for 24), drawn without filtering. */
private fun qrBitmap(content: String): ImageBitmap? {
    val matrix = runCatching {
        com.google.zxing.qrcode.QRCodeWriter().encode(
            content, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0,
            mapOf(
                com.google.zxing.EncodeHintType.MARGIN to 0,
                com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.L,
            ),
        )
    }.getOrNull() ?: return null
    val w = matrix.width
    val h = matrix.height
    val pixels = IntArray(w * h) { i -> if (matrix.get(i % w, i / w)) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
    val bitmap = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    return bitmap.asImageBitmap()
}
