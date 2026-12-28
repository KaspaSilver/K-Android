package com.kachat.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.kachat.app.R
import androidx.compose.ui.res.stringResource
import com.kachat.app.models.FeaturedBroadcastChannels
import com.kachat.app.ui.theme.IosSymbols
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.viewmodels.BroadcastViewModel

/**
 * Everything about one broadcast room that is not the messages: what it is, what is in it, how to
 * share it, who you have hidden, and which indexer it reads from.
 *
 * Reached by tapping the `#name` title in the room. It replaced two toolbar glyphs (share and
 * hidden users) that had no room to say what they were, and gave the per-room indexer somewhere
 * to live that is not the app-wide Connection Settings. Mirrors iOS's BroadcastRoomInfoView.
 */
@Composable
fun BroadcastRoomInfoScreen(
    channelName: String,
    onBack: () -> Unit,
    /** Pushes the room's hidden-users list, the way iOS pushes HiddenBroadcastSendersView. */
    onOpenHiddenUsers: () -> Unit,
    broadcastViewModel: BroadcastViewModel = hiltViewModel(),
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val haptic = com.kachat.app.util.rememberHaptics()
    val normalized = remember(channelName) { channelName.trim().lowercase() }

    // The room's window, as iOS counts it, and built once: a flow made inside composition would
    // restart its query on every recomposition.
    val windowFlow = remember(normalized) { broadcastViewModel.getMessageWindow(normalized) }
    val messages = windowFlow
        .collectAsState(initial = com.kachat.app.repository.BroadcastRepository.RoomWindow(emptyList(), false))
        .value.messages
    val joinedChannels by broadcastViewModel.joinedChannels.collectAsState()
    val hiddenSenders by broadcastViewModel.hiddenSenders.collectAsState()
    // The network's default when nothing is set: blank (no server) on testnet.
    val appWideIndexer by broadcastViewModel.appWideBroadcastIndexer.collectAsState()
    val storedOverrideFlow = remember(normalized) { broadcastViewModel.indexerOverrideFor(normalized) }
    val storedOverride by storedOverrideFlow.collectAsState(initial = "")

    val senderKnsNames by broadcastViewModel.senderKnsNames.collectAsState()
    val contactAliases by broadcastViewModel.contactAliases.collectAsState()
    val indexerCheck by broadcastViewModel.indexerCheck.collectAsState()
    var indexerText by remember { mutableStateOf("") }
    // Seeded once the stored value arrives, never on every emission - retyping would fight the
    // user mid-edit.
    var seeded by remember { mutableStateOf(false) }
    LaunchedEffect(storedOverride) {
        if (!seeded) { indexerText = storedOverride; seeded = true }
    }

    val isCurated = normalized in FeaturedBroadcastChannels.CURATED_NAMES
    val channel = joinedChannels.firstOrNull { it.channelName == normalized }
    val participants = remember(messages) { messages.map { it.senderAddress }.distinct().size }
    val hiddenHere = remember(hiddenSenders, normalized) {
        com.kachat.app.repository.BroadcastRepository.hiddenAddressesIn(normalized, hiddenSenders).size
    }

    // iOS's inset-grouped Form, section for section.
    SettingsFormPage(title = stringResource(R.string.kpui_room_info), onBack = onBack) {
        val is24Hour = com.kachat.app.util.is24HourClock()
        SettingsFormSection(
            title = null,
            first = true,
            // nothing is in the list unasked since iOS 824a30bb: a default room is one you added too
            footer = if (isCurated) stringResource(R.string.roomsoptin_room_info_curated) else stringResource(R.string.kpui_room_added_desc),
        ) {
            InfoRow(stringResource(R.string.s561_room), "#$normalized")
            FeaturedBroadcastChannels.languageDisplayName(normalized)?.let {
                SettingsDivider()
                InfoRow(stringResource(R.string.language), it)
            }
            SettingsDivider()
            InfoRow(stringResource(R.string.kpui_kind), if (isCurated) stringResource(R.string.l53_feed_tab_popular) else stringResource(R.string.kpui_added_by_you))
            channel?.joinedAt?.let {
                SettingsDivider()
                InfoRow(stringResource(R.string.kpui_joined), com.kachat.app.util.IosDateStyle.mediumDate(it))
            }
        }

        // Create's "Messages aren't saved" means no indexer keeps them: say this phone does (iOS
        // bf7867f7, audit 2026-12-07 L2). An indexer keeps it: the app-wide one tracks it, or its own.
        val hasIndexer = FeaturedBroadcastChannels.isIndexerTracked(normalized) || storedOverride.isNotBlank()
        SettingsFormSection(
            title = stringResource(R.string.pc_l53_room_on_this_device),
            footer = if (hasIndexer) null else stringResource(R.string.roomsoptin_create_point_history),
        ) {
            InfoRow(stringResource(R.string.messages), messages.size.toString())
            SettingsDivider()
            InfoRow(stringResource(R.string.kpui_people_who_posted), participants.toString())
            messages.maxOfOrNull { it.blockTimestamp }?.let {
                SettingsDivider()
                InfoRow(stringResource(R.string.kpui_latest), com.kachat.app.util.IosDateStyle.mediumDateShortTime(it, is24Hour))
            }
            messages.minOfOrNull { it.blockTimestamp }?.let {
                SettingsDivider()
                InfoRow(stringResource(R.string.kpui_oldest_held), com.kachat.app.util.IosDateStyle.mediumDateShortTime(it, is24Hour))
            }
            SettingsDivider()
            // Never removed for their age (iOS a512e744, owner 2026-12-02).
            InfoRow(stringResource(R.string.pc_l53_room_kept_for), stringResource(R.string.a51rooms_forever))
        }

        SettingsFormSection(title = null, footer = stringResource(R.string.s561_share_hide_footer)) {
            // Copied, no share sheet (iOS 709ab132, owner 2026-12-02): paste it in a chat, a post, anywhere.
            LinkRow(IosSymbols.DocOnDoc, stringResource(R.string.kpui_share_this_room), KaspaTeal, onClick = {
                // The https link only: it previews everywhere and opens the app when it is
                // installed, which a bare kachat:// line does neither of.
                val text = com.kachat.app.services.publicchats.PublicChatLink.shareText(normalized)
                clipboard.setText(androidx.compose.ui.text.AnnotatedString(text))
                haptic(com.kachat.app.util.IosHaptic.SUCCESS)
                IosToasts.show(context.getString(R.string.copied_to_clipboard))
            })
            SettingsDivider(inset = IosRowTextInset)
            LinkRow(IosSymbols.PersonCropCircleBadgeXmark, stringResource(R.string.kpui_hidden_users), colors.textPrimary, onClick = onOpenHiddenUsers) {
                Text(hiddenHere.toString(), color = colors.textSecondary, fontSize = 17.sp)
                IosDisclosureChevron()
            }
        }

        SettingsFormSection(
            title = stringResource(R.string.kpui_indexer_for_room),
            // The honest explanation of why this is per room at all. Testnet has none to follow (iOS KaPosts ae0b025).
            footer = if (appWideIndexer.isNotBlank()) stringResource(R.string.kpui_room_indexer_footer_follow, appWideIndexer)
                else stringResource(R.string.kpui_room_indexer_footer),
        ) {
            androidx.compose.foundation.text.BasicTextField(
                value = indexerText,
                onValueChange = { indexerText = it },
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(color = colors.textPrimary, fontSize = 17.sp),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(KaspaTeal),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri,
                    imeAction = androidx.compose.ui.text.input.ImeAction.Done,
                    autoCorrect = false,
                ),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                    // Saved even while the last Save is being checked (that check gives way);
                    // the field then shows the address as saved (https:// on a bare host).
                    onDone = { broadcastViewModel.saveIndexerOverride(normalized, indexerText, storedOverride)?.let { indexerText = it } },
                ),
                decorationBox = { field ->
                    Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                        if (indexerText.isEmpty()) {
                            Text(
                                appWideIndexer.ifBlank { stringResource(R.string.pc_no_testnet_indexer_yet) },
                                color = colors.textTertiary, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        field()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            SettingsDivider()
            // What the last Save found (iOS indexerCheckRow).
            when (val check = indexerCheck) {
                BroadcastViewModel.IndexerCheck.Idle -> Unit
                BroadcastViewModel.IndexerCheck.Checking -> CheckRow(stringResource(R.string.kpui_checking_indexer), colors.textSecondary) { CheckSpinner() }
                is BroadcastViewModel.IndexerCheck.Reachable -> CheckRow(
                    if (check.count == 0) stringResource(R.string.kpui_indexer_connected_empty) else stringResource(R.string.kpui_indexer_connected_has),
                    colors.success,
                ) { Icon(Icons.Default.CheckCircle, contentDescription = null, tint = colors.success, modifier = Modifier.size(14.dp)) }
                is BroadcastViewModel.IndexerCheck.Failed -> CheckRow(check.reason, colors.warning) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = colors.warning, modifier = Modifier.size(14.dp))
                }
            }
            // Not while the last Save is still being checked (iOS).
            val canSave = indexerCheck != BroadcastViewModel.IndexerCheck.Checking && indexerText.trim() != storedOverride.trim()
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clickable(enabled = canSave, role = androidx.compose.ui.semantics.Role.Button) {
                        broadcastViewModel.saveIndexerOverride(normalized, indexerText, storedOverride)?.let { indexerText = it }
                    }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.save), color = if (canSave) KaspaTeal else colors.textTertiary,
                    fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                )
                if (indexerCheck == BroadcastViewModel.IndexerCheck.Checking) CheckSpinner()
            }
            if (indexerText.isNotBlank()) {
                SettingsDivider()
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clickable(role = androidx.compose.ui.semantics.Role.Button) {
                            indexerText = ""
                            broadcastViewModel.saveIndexerOverride(normalized, "", storedOverride)
                        }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) { Text(stringResource(R.string.kpui_use_app_indexer), color = colors.danger, fontSize = 17.sp) }
            }
        }
    }
}

/** A label and its value at the right, in the secondary colour (iOS `LabeledContent`). */
@Composable
private fun InfoRow(label: String, value: String) {
    val colors = LocalAppColors.current
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, color = colors.textPrimary, fontSize = 17.sp, modifier = Modifier.weight(1f))
        Text(value, color = colors.textSecondary, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A row that does something: its symbol, its name, and [trailing] at the right. */
@Composable
private fun LinkRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    color: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .padding(start = 16.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(26.dp))
        Text(title, color = color, fontSize = 17.sp, modifier = Modifier.weight(1f).padding(start = 14.dp, end = 12.dp))
        trailing()
    }
}

@Composable
private fun CheckRow(text: String, color: androidx.compose.ui.graphics.Color, leading: @Composable () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        leading()
        Text(text, color = color, fontSize = 12.sp)
    }
    SettingsDivider()
}

@Composable
private fun CheckSpinner() = androidx.compose.material3.CircularProgressIndicator(
    modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = LocalAppColors.current.textSecondary,
)

/**
 * Who you have hidden in ONE broadcast room. Reached from Room Info; mirrors iOS's pushed
 * `HiddenBroadcastSendersView`.
 *
 * Its own screen rather than a sheet inside Room Info: unhiding is a list you work through, and
 * a sheet stacked on a sheet gives it no room and no title of its own.
 */
@Composable
fun BroadcastHiddenUsersScreen(
    channelName: String,
    onBack: () -> Unit,
    broadcastViewModel: BroadcastViewModel = hiltViewModel(),
) {
    val colors = LocalAppColors.current
    val normalized = remember(channelName) { channelName.trim().lowercase() }
    val hiddenSenders by broadcastViewModel.hiddenSenders.collectAsState()
    val senderKnsNames by broadcastViewModel.senderKnsNames.collectAsState()
    val contactAliases by broadcastViewModel.contactAliases.collectAsState()

    // hiddenAddressesIn returns a Set; sorted into a stable list so rows do not reshuffle when
    // one is unhidden.
    val rows = remember(hiddenSenders, normalized) {
        com.kachat.app.repository.BroadcastRepository
            .hiddenAddressesIn(normalized, hiddenSenders)
            .sorted()
    }
    LaunchedEffect(rows) { rows.forEach { broadcastViewModel.ensureSenderProfileFetched(it) } }

    SettingsFormPage(title = stringResource(R.string.kpui_hidden_users_title, normalized), onBack = onBack) {
        SettingsFormSection(title = null, first = true) {
            if (rows.isEmpty()) {
                Text(
                    // iOS HiddenPublicChatSendersView's words.
                    stringResource(R.string.kpui_no_hidden_users_in, normalized),
                    color = colors.textSecondary,
                    fontSize = 17.sp,
                    lineHeight = 22.sp,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                )
            }
            rows.forEachIndexed { index, address ->
                if (index > 0) SettingsDivider()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // The name over the full address, cut in the middle (iOS).
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            com.kachat.app.models.addressDisplayName(address, contactAliases[address], senderKnsNames[address]),
                            color = colors.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        MiddleEllipsisText(address, color = colors.textSecondary, fontSize = 11.sp)
                    }
                    TextButton(onClick = { broadcastViewModel.unhideSender(address, normalized) }) {
                        Text(stringResource(R.string.unhide), color = KaspaTeal, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
