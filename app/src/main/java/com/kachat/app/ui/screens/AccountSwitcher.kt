package com.kachat.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.kachat.app.R
import com.kachat.app.services.SavedAccountAvatars
import com.kachat.app.services.WalletManager
import com.kachat.app.ui.components.floatingPanelGlass
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.KaspaNetwork
import com.kachat.app.util.authenticateWithDeviceCredential
import com.kachat.app.viewmodels.WalletViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Switching accounts (iOS 1de489f0, owner 2026-12-03): hold the dock's Profile and slide to one of the
// accounts saved on this phone (AccountMenu). The sign-in screen shows each account's picture beside its name. The pictures are each account's own avatar, saved on
// the phone while that account was signed in (SavedAccountAvatars), so neither screen looks up
// another address.

/** The activity's WalletViewModel: the one whose sign-in state picks the sign-in screen or the
 *  app (Log Out uses it too). */
@Composable
private fun activityWalletViewModel(): WalletViewModel {
    val context = LocalContext.current
    return hiltViewModel(
        generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
            .first { it is androidx.activity.ComponentActivity } as androidx.activity.ComponentActivity
    )
}

/** A saved account's picture, or the person glyph until one is known (iOS `SavedAccountAvatar`). */
@Composable
fun SavedAccountAvatar(address: String, name: String, size: Dp) {
    val context = LocalContext.current
    val revision by SavedAccountAvatars.revision.collectAsState()
    val publicKey = remember(address) { SavedAccountAvatars.publicKeyOf(address) }
    val picture by produceState<ImageBitmap?>(
        initialValue = publicKey?.let { SavedAccountAvatars.cached(it) }?.asImageBitmap(),
        publicKey,
        revision,
    ) {
        value = publicKey?.let { key -> withContext(Dispatchers.IO) { SavedAccountAvatars.image(context, key) } }?.asImageBitmap()
    }
    val shown = picture
    if (shown != null) {
        Image(
            bitmap = shown,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(size).clip(CircleShape),
        )
    } else {
        ContactAvatar(imageUrl = null, fallbackText = name, size = size, includeAssignedPhoto = false)
    }
}

/**
 * Keeps the signed-in account's picture for the sign-in screen and the account switcher (iOS
 * 8cb4c88e `DockAvatar.rememberForSignIn`), at a size those rows can use: the photo you gave your
 * own address in Contacts, else your `.kachat` avatar ([avatarUrl], what the dock shows). When the
 * profile is known and has no picture, the saved copy goes too (not while it is still loading,
 * which also reads as no picture). Called by the dock's Profile icon, which shows while signed in.
 */
@Composable
internal fun SavedAccountAvatarRecorder(address: String?, avatarUrl: String?) {
    if (address.isNullOrEmpty()) return
    val context = LocalContext.current
    val book = com.kachat.app.services.AddressBookManager.shared
    val photoVersion = book?.photoVersion ?: 0
    val identityRevision by com.kachat.app.services.kachatnames.KachatNamesRegistry.identityRevision.collectAsState()
    androidx.compose.runtime.LaunchedEffect(address, avatarUrl, photoVersion, identityRevision) {
        val publicKey = SavedAccountAvatars.publicKeyOf(address) ?: return@LaunchedEffect
        val assigned = withContext(Dispatchers.IO) { book?.cachedPhoto(address) ?: book?.photo(address) }
        if (assigned != null) {
            val source = "$publicKey|assigned|$photoVersion"
            if (source == lastRecordedAvatar && SavedAccountAvatars.cached(publicKey) != null) return@LaunchedEffect
            withContext(Dispatchers.IO) { SavedAccountAvatars.save(context, assigned, publicKey) }
            lastRecordedAvatar = source
            return@LaunchedEffect
        }
        if (!avatarUrl.isNullOrBlank()) {
            val source = "$publicKey|url|$avatarUrl"
            if (source == lastRecordedAvatar && SavedAccountAvatars.cached(publicKey) != null) return@LaunchedEffect
            val request = coil.request.ImageRequest.Builder(context)
                .data(avatarUrl)
                .size(SAVED_AVATAR_PIXELS)
                .allowHardware(false)
                .build()
            val result = com.kachat.app.services.LinkPreviewService.profileImageLoader(context).execute(request)
            val drawable = (result as? coil.request.SuccessResult)?.drawable ?: return@LaunchedEffect
            val bitmap = (drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                ?: runCatching {
                    val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: SAVED_AVATAR_PIXELS
                    val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: SAVED_AVATAR_PIXELS
                    android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888).also { out ->
                        drawable.setBounds(0, 0, w, h)
                        drawable.draw(android.graphics.Canvas(out))
                    }
                }.getOrNull()
                ?: return@LaunchedEffect
            withContext(Dispatchers.IO) { SavedAccountAvatars.save(context, bitmap, publicKey) }
            lastRecordedAvatar = source
            return@LaunchedEffect
        }
        // the profile is known and has no picture
        val identity = com.kachat.app.services.kachatnames.KachatNamesRegistry.cachedIdentityOf(address)
        if (com.kachat.app.services.kachatnames.KachatNamesService.isEnabled && identity != null && identity.profile?.avatar.isNullOrBlank()) {
            withContext(Dispatchers.IO) { SavedAccountAvatars.remove(context, publicKey) }
            lastRecordedAvatar = null
        }
    }
}

/** The picture [SavedAccountAvatarRecorder] saved last, so the same one isn't encoded again. */
@Volatile
private var lastRecordedAvatar: String? = null

/** What [SavedAccountAvatarRecorder] asks for: the saved file's 144-pixel square. */
private const val SAVED_AVATAR_PIXELS = 144

/** The signed-in account first, then the rest as the sign-in screen lists them. */
internal fun accountsCurrentFirst(accounts: List<WalletManager.Account>, current: String?): List<WalletManager.Account> {
    if (current.isNullOrEmpty()) return accounts
    val (mine, rest) = accounts.partition { KaspaNetwork.isSameAccount(it.address, current) }
    return mine + rest
}

/**
 * Share Profile beside Profile's title (iOS 824a30bb `ProfileShareChip`, owner 2026-11-26), in
 * glass: the share icon and "Share Profile".
 */
@Composable
fun ProfileShareChip(onClick: () -> Unit) {
    val haptic = com.kachat.app.util.rememberHaptics()
    GlassChipButton(stringResource(R.string.profile_share_profile), Icons.Outlined.IosShare) {
        haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
        onClick()
    }
}

/**
 * A profile header's button: its icon in the accent and its name, on Share Profile's glass. Profile's own, other people's
 * and User Info's (iOS 0cfb9cd4 `GlassChipLabel`, owner 2026-12-25).
 */
@Composable
internal fun GlassChipButton(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    /** A picture in place of the icon (Tip's Kaspa logo). */
    image: androidx.compose.ui.graphics.painter.Painter? = null,
    /** Red on Log Out, its name too. */
    isDestructive: Boolean = false,
    onClickLabel: String? = null,
    accessibilityLabel: String? = null,
    onClick: () -> Unit,
) {
    val colors = LocalAppColors.current
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .toolbarGlass()
            .clickable(onClickLabel = onClickLabel, role = Role.Button, onClick = onClick)
            .then(
                if (accessibilityLabel != null) Modifier.clearAndSetSemantics { contentDescription = accessibilityLabel }
                else Modifier.semantics(mergeDescendants = true) {}
            )
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (image != null) {
            Image(painter = image, contentDescription = null, modifier = Modifier.size(16.dp).clip(CircleShape))
        } else if (icon != null) {
            Icon(icon, contentDescription = null, tint = if (isDestructive) colors.danger else KaspaTeal, modifier = Modifier.size(17.dp))
        }
        // a long translation shrinks rather than wraps
        KachatFitText(
            title,
            color = if (isDestructive) colors.danger else colors.textPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            minScale = 0.75f,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** From the bottom of the system bars to just above the dock (its 60dp bar and 12dp margin), as Kaspa
 *  Hub's menu. */
private val AccountMenuBottom = 80.dp

/**
 * Holding the dock's Profile (iOS 1de489f0 `AccountMenu`, owner 2026-12-03; a button on Profile and a half
 * sheet before): the accounts saved on this phone in a panel over it, the signed-in one checked, and Add
 * Another Account. Slide to one and let go ([slide]), or let go on Profile and tap one. Picking one is Log
 * Out, then sign in, as the sign-in screen does; Add Another Account logs out to that screen. Laid over
 * the tabs, dock and all.
 */
@Composable
fun AccountMenu(slide: HubMenuSlide, isPresented: Boolean, onDismiss: () -> Unit) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val haptic = com.kachat.app.util.rememberHaptics()
    val walletViewModel = activityWalletViewModel()
    val allAccounts by walletViewModel.accounts.collectAsState()
    val currentAddress by walletViewModel.address.collectAsState()
    val biometricLogin by walletViewModel.biometricAccountLoginEnabled.collectAsState()
    val isAccountActionRunning by walletViewModel.isAccountActionRunning.collectAsState()
    val accounts = remember(allAccounts, currentAddress) { accountsCurrentFirst(allAccounts, currentAddress) }
    var keysMissing by remember { mutableStateOf(false) }
    var confirmAddAnother by remember { mutableStateOf(false) }
    val fallbackName = stringResource(R.string.saved_account)

    fun isCurrent(account: WalletManager.Account): Boolean =
        currentAddress?.let { KaspaNetwork.isSameAccount(account.address, it) } == true

    /** A saved account, or null for Add Another Account. */
    fun pick(account: WalletManager.Account?) {
        haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
        onDismiss()
        if (account == null) {
            confirmAddAnother = true
            return
        }
        if (isAccountActionRunning || isCurrent(account)) return
        if (!walletViewModel.hasKeysOnThisPhone(account.address)) {
            keysMissing = true
            return
        }
        if (biometricLogin) {
            context.authenticateWithDeviceCredential(
                title = context.getString(R.string.unlock_to_sign_in_to, account.name.trim().ifEmpty { fallbackName }),
                onSuccess = { walletViewModel.switchToSavedAccount(account.address) },
                onFailure = {},
                // the no-screen-lock dialog worded for signing in, as the sign-in screen's (iOS 1c54aa68, audit 2026-12-10-3 L14)
                screenLockMessage = context.getString(R.string.a1c54b_misc_sign_in_screen_lock_message),
            )
        } else {
            walletViewModel.switchToSavedAccount(account.address)
        }
    }

    // set up as the menu opens, not once at launch: the pages' own Back is set up after this layer, so it came first and
    // Back walked the pages under the open menu
    if (isPresented) BackHandler { onDismiss() }
    LaunchedEffect(isPresented) { if (!isPresented) slide.panel.highlighted = null }
    LaunchedEffect(slide.released) {
        val row = slide.released ?: return@LaunchedEffect
        slide.released = null
        if (row == accounts.size) pick(null) else accounts.getOrNull(row)?.let { pick(it) }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val panelWidth = minOf(maxWidth * 0.7f, 300.dp)
        val maxPanelHeight = maxHeight * 0.5f
        AnimatedVisibility(
            visible = isPresented,
            enter = fadeIn(spring(dampingRatio = 0.85f, stiffness = 400f)),
            exit = fadeOut(spring(dampingRatio = 0.85f, stiffness = 400f)),
        ) {
            // a tap outside, the dock included, closes it
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = com.kachat.app.ui.components.PANEL_DIM))
                    .clickable(enabled = isPresented, interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() },
            )
        }
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val origin = TransformOrigin(if (rtl) 0f else 1f, 1f)
        AnimatedVisibility(
            visible = isPresented,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 16.dp, bottom = AccountMenuBottom)
                // before its scaling: where it rests when open, for a finger sliding from the dock
                .onGloballyPositioned(slide.panel::note),
            enter = scaleIn(spring(dampingRatio = 0.82f, stiffness = 380f), initialScale = 0.4f, transformOrigin = origin) +
                fadeIn(spring(dampingRatio = 0.82f, stiffness = 380f)),
            exit = scaleOut(spring(dampingRatio = 0.85f, stiffness = 420f), targetScale = 0.4f, transformOrigin = origin) +
                fadeOut(spring(dampingRatio = 0.85f, stiffness = 420f)),
        ) {
            val rowsScroll = rememberScrollState()
            androidx.compose.runtime.SideEffect { slide.panel.scrolled = { rowsScroll.value.toFloat() } }
            Column(
                Modifier
                    .width(panelWidth)
                    .heightIn(max = maxPanelHeight)
                    .floatingPanelGlass()
                    .verticalScroll(rowsScroll),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Spacer(Modifier.height(6.dp))
                accounts.forEachIndexed { index, account ->
                    val alias = account.name.trim().ifEmpty { fallbackName }
                    AccountMenuRow(slide, index, enabled = isPresented, onClick = { pick(account) }) {
                        SavedAccountAvatar(address = account.address, name = alias, size = 34.dp)
                        MiddleEllipsisText(
                            alias,
                            color = colors.textPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        if (isCurrent(account)) {
                            Icon(
                                Icons.Filled.Check,
                                contentDescription = stringResource(R.string.account_signed_in),
                                tint = KaspaTeal,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    color = colors.divider,
                    thickness = 0.5.dp,
                )
                AccountMenuRow(slide, accounts.size, enabled = isPresented, onClick = { pick(null) }) {
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(KaspaTeal.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Add, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(18.dp)) }
                    Box(Modifier.weight(1f)) {
                        KachatFitText(
                            stringResource(R.string.add_another_account),
                            color = colors.textPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Medium,
                            minScale = 0.7f,
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }

    // the app's panels, never a system alert (iOS 1c54aa68, audit 2026-12-10-6 UI4)
    com.kachat.app.ui.components.PanelNotice(
        stringResource(R.string.recovery_phrase_needed),
        if (keysMissing) stringResource(R.string.recovery_phrase_needed_message) else null,
    ) { keysMissing = false }
    com.kachat.app.ui.components.PanelQuestion(
        question = if (confirmAddAnother) com.kachat.app.ui.components.PanelMenu.Question(
            stringResource(R.string.add_another_account_confirm_title),
            stringResource(R.string.add_another_account_confirm_message),
        ) else null,
        choices = listOf(
            com.kachat.app.ui.components.FloatingActionItem(
                stringResource(R.string.log_out), Icons.AutoMirrored.Outlined.Logout,
            ) { walletViewModel.logout() },
            com.kachat.app.ui.components.FloatingActionItem(
                stringResource(R.string.cancel), Icons.Default.Close, startsGroup = true,
            ),
        ),
        onDone = { confirmAddAnother = false },
    )
}

/** One choice of [AccountMenu], lit while a finger slides over it. */
@Composable
private fun AccountMenuRow(
    slide: HubMenuSlide,
    index: Int,
    enabled: Boolean,
    onClick: () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        Modifier
            .onGloballyPositioned { coordinates ->
                val top = coordinates.positionInParent().y
                slide.panel.rows[index] = top..(top + coordinates.size.height)
            }
            .padding(horizontal = 6.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(KaspaTeal.copy(alpha = if (slide.panel.highlighted == index) 0.22f else 0f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}
