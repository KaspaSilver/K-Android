package com.kachat.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBackIos
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.AccountBox
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Language
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import com.kachat.app.R
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.services.CacheManager
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.components.PanelMenu
import com.kachat.app.ui.components.PanelQuestion
import com.kachat.app.ui.theme.LocalAppColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** iOS CacheManager's `systemImage`s: person.crop.square, globe, doc. */
private fun CacheManager.Category.icon(): ImageVector = when (this) {
    CacheManager.Category.PROFILES -> Icons.Outlined.AccountBox
    CacheManager.Category.WEB_RESPONSES -> Icons.Outlined.Language
    CacheManager.Category.TEMPORARY_FILES -> Icons.AutoMirrored.Outlined.InsertDriveFile
}

/**
 * Settings > Storage > Cache & Photos (iOS a512e744 `CacheSettingsPage`): what the app is holding that
 * it could fetch again, with a way to drop any of it, then the photos you gave your contacts.
 *
 * No cache category is user data - see [CacheManager] for why each qualifies. That is the whole reason
 * it can offer a plain "Clear". The photos are, so they have their own section and their own button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CacheSettingsScreen(
    onBack: () -> Unit,
    cacheManager: CacheManager,
) {
    val colors = LocalAppColors.current
    val scope = rememberCoroutineScope()
    var sizes by remember { mutableStateOf<Map<CacheManager.Category, Long>>(emptyMap()) }
    var measuring by remember { mutableStateOf(true) }
    var pendingClear by remember { mutableStateOf<CacheManager.Category?>(null) }
    var showClearAll by remember { mutableStateOf(false) }

    suspend fun refresh() {
        measuring = true
        sizes = cacheManager.sizes()
        measuring = false
    }

    LaunchedEffect(Unit) { refresh() }
    val total = sizes.values.sum()

    Scaffold(
        containerColor = colors.background,
        topBar = { SettingsSubpageBar(title = stringResource(R.string.a51settings_cache_and_photos), onBack = onBack) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            // An iOS Form: the first header 4 under the bar, sections spaced by
            // SettingsFormSection.
            Spacer(Modifier.height(4.dp))

            // Total, on one row (iOS CacheSettingsPage).
            SettingsFormSection(title = null) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.total), color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, modifier = Modifier.weight(1f))
                    if (measuring && total == 0L) {
                        com.kachat.app.ui.theme.IosActivityIndicator(color = colors.textSecondary, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                    } else {
                        Text(
                            CacheManager.formatted(total),
                            color = colors.textPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 17.sp,
                            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                        )
                    }
                }
            }

            SettingsFormSection(title = stringResource(R.string.whats_cached)) {
                CacheManager.Category.entries.forEachIndexed { index, category ->
                    if (index > 0) SettingsDivider(54.dp)
                    val bytes = sizes[category] ?: 0L
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = bytes > 0) { pendingClear = category }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        // the category's symbol, accent, in a 26-wide column (iOS `systemImage`)
                        Box(Modifier.width(26.dp).padding(top = 1.dp), contentAlignment = Alignment.Center) {
                            Icon(category.icon(), contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(stringResource(category.title), color = colors.textPrimary, style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(category.detail), color = colors.textSecondary, fontSize = 12.sp)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            CacheManager.formatted(bytes),
                            color = colors.textSecondary,
                            fontSize = 15.sp,
                            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                        )
                    }
                }
            }

            // Clear All Cache: red text, no icon; dimmed while there is nothing to clear (iOS).
            SettingsFormSection(title = null) {
                Text(
                    stringResource(R.string.clear_all_cache),
                    color = colors.danger,
                    fontSize = 17.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = total > 0) { showClearAll = true }
                        .alpha(if (total > 0) 1f else 0.4f)
                        .heightIn(min = 52.dp)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                )
            }

            ContactPhotosSection()

            // Pushed inside the Settings tab: the page ends clear of the dock.
            Spacer(Modifier.height(24.dp + LocalDockInset.current))
        }
    }

    // Each asks in the app's panel (iOS 4b37172c; a half sheet before): what goes, then the choice; a
    // tap outside is Cancel.
    val clearing = pendingClear
    PanelQuestion(
        question = clearing?.let { category ->
            PanelMenu.Question(
                stringResource(R.string.clear_category_title, stringResource(category.title)),
                stringResource(R.string.cache_freed_detail, CacheManager.formatted(sizes[category] ?: 0L), stringResource(category.detail)),
            )
        },
        choices = listOf(
            FloatingActionItem(stringResource(R.string.clear), Icons.Outlined.Delete, isDestructive = true) {
                if (clearing != null) scope.launch { cacheManager.clear(clearing); refresh() }
            },
            cacheCancelChoice(),
        ),
        onDone = { pendingClear = null },
    )

    PanelQuestion(
        question = if (showClearAll) PanelMenu.Question(
            stringResource(R.string.clear_all_cache_title),
            stringResource(R.string.cache_frees_your_messages_are_not_touched, CacheManager.formatted(total)),
        ) else null,
        choices = listOf(
            FloatingActionItem(stringResource(R.string.notification_center_clear_all), Icons.Outlined.Delete, isDestructive = true) {
                scope.launch { cacheManager.clearAll(); refresh() }
            },
            cacheCancelChoice(),
        ),
        onDone = { showClearAll = false },
    )
}

/** Cancel, last in each of this page's questions (iOS 4b37172c `cancelChoice`). */
@Composable
private fun cacheCancelChoice() = FloatingActionItem(
    stringResource(R.string.cancel), Icons.Default.Close, hint = stringResource(R.string.leave_everything_as_it_is),
)

/** Your own data, not cache: photos you assigned in Contacts (iOS cda0d99; here from Storage, iOS
 *  a512e744). Their own section, with their own button: clearing the cache never touches them. */
@Composable
private fun ContactPhotosSection() {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val addressBook = com.kachat.app.services.AddressBookManager.shared
    var photoBytes by remember { mutableStateOf<Long?>(null) }
    var confirmRemove by remember { mutableStateOf(false) }
    val photoVersion = addressBook?.photoVersion ?: 0
    LaunchedEffect(photoVersion) {
        photoBytes = withContext(Dispatchers.IO) { addressBook?.photosBytesOnDevice() ?: 0L }
    }
    SettingsFormSection(title = null) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(ContactsIcon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(16.dp))
            Text(stringResource(R.string.ab_photos_title), color = colors.textPrimary, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            val bytes = photoBytes
            if (bytes != null) {
                Text(
                    com.kachat.app.util.IosByteCount.format(context, bytes),
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
                )
            } else {
                com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(16.dp), color = colors.textSecondary, strokeWidth = 2.dp)
            }
        }
        if ((photoBytes ?: 0L) > 0L) {
            SettingsDivider(inset = IosRowTextInset)
            Text(
                stringResource(R.string.ab_photos_remove),
                color = colors.danger,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { confirmRemove = true }
                    .heightIn(min = 52.dp)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            )
        }
    }
    PanelQuestion(
        question = if (confirmRemove) PanelMenu.Question(
            stringResource(R.string.ab_photos_remove_question),
            stringResource(R.string.ab_photos_frees, com.kachat.app.util.IosByteCount.format(context, photoBytes ?: 0L)),
        ) else null,
        choices = listOf(
            FloatingActionItem(stringResource(R.string.remove), Icons.Outlined.Delete, isDestructive = true) {
                addressBook?.removeAllPhotos()
            },
            cacheCancelChoice(),
        ),
        onDone = { confirmRemove = false },
    )
}
