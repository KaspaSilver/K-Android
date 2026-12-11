package com.kachat.app.ui.screens.publicchats

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.repository.BroadcastRepository
import com.kachat.app.services.publicchats.RoomEmptyState
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.viewmodels.BroadcastViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * An empty room (iOS 1c54aa68 `PublicChatChannelView.emptyState`, audit 2026-12-10-5 M9): a spinner
 * until its indexer first answers, "Couldn't load this room's history." with Try Again when that
 * indexer isn't answering, else "No messages yet" and the invitation. A failed first page never
 * reads as an empty room. Asks again every 3 seconds while it shows, for the spinner's limit.
 */
@Composable
fun RoomEmptyHistory(channelName: String, padding: PaddingValues, broadcastViewModel: BroadcastViewModel) {
    val colors = LocalAppColors.current
    val sourceFlow = remember(channelName) { broadcastViewModel.roomHistorySource(channelName) }
    val source by sourceFlow.collectAsState(initial = BroadcastRepository.RoomHistorySource(indexed = false, unreachable = false, answered = true))
    var shownAt by remember(channelName) { mutableLongStateOf(System.currentTimeMillis()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(channelName) {
        while (true) {
            delay(3_000)
            now = System.currentTimeMillis()
        }
    }
    var retrying by remember(channelName) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val state = RoomEmptyState.of(source.indexed, source.unreachable, source.answered, now - shownAt)
    Column(
        modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        when (state) {
            RoomEmptyState.FAILED -> {
                Icon(Icons.Default.WifiOff, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(52.dp))
                Text(
                    stringResource(R.string.a1c54_groups_room_history_failed),
                    color = colors.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
                Box(Modifier.size(width = 120.dp, height = 32.dp), contentAlignment = Alignment.Center) {
                    if (retrying) {
                        com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(20.dp), color = colors.textSecondary)
                    } else {
                        Text(
                            stringResource(R.string.try_again),
                            color = KaspaTeal,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable {
                                if (retrying) return@clickable
                                retrying = true
                                shownAt = System.currentTimeMillis()
                                now = shownAt
                                scope.launch {
                                    broadcastViewModel.retryRoomHistory(channelName)
                                    retrying = false
                                }
                            }.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
            RoomEmptyState.LOADING ->
                com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(24.dp), color = colors.textSecondary)
            RoomEmptyState.EMPTY -> {
                // iOS emptyState: the radio-waves glyph at 48 in secondary, "No messages yet" in
                // headline and the invitation in subheadline secondary, 16 apart, centred.
                Icon(Icons.Default.Sensors, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(52.dp))
                Text(
                    stringResource(R.string.pc_no_messages_yet),
                    color = colors.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    stringResource(R.string.kpui_be_first_to_post_in, channelName),
                    color = colors.textSecondary,
                    fontSize = 15.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
