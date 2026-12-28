package com.kachat.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.models.KaChatBot
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.viewmodels.ChatViewModel

/**
 * Add Bot (iOS 1e5ef6ca `AddBotView`, owner 2026-12-25), laid out as Add Public Chat: every bot with what it does, and
 * Add, or Open once it's in Chats.
 */
@Composable
internal fun AddBotPage(
    chatViewModel: ChatViewModel,
    /** Open on an added one, with its address. */
    onOpenBot: (String) -> Unit,
    onClose: () -> Unit,
) {
    val colors = LocalAppColors.current
    val haptic = com.kachat.app.util.rememberHaptics()
    val entries by chatViewModel.botEntries.collectAsState()
    val added = remember(entries) { entries.mapTo(HashSet<String>()) { it.bot.id } }
    Column(Modifier.fillMaxSize()) {
        SheetNavBar(
            title = stringResource(R.string.s561_add_bot),
            leading = { SheetBarButton(stringResource(R.string.done), onClick = onClose) },
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 28.dp, bottom = 24.dp),
        ) {
            SettingsSection(title = null) {
                KaChatBot.all.forEachIndexed { index, bot ->
                    val name = stringResource(bot.nameRes)
                    AddBotRow(
                        bot = bot,
                        name = name,
                        isAdded = bot.id in added,
                        onTap = {
                            haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                            if (bot.id in added) chatViewModel.openBotChat(bot, name, onOpenBot)
                            else chatViewModel.addBot(bot, name) { haptic(com.kachat.app.util.IosHaptic.SUCCESS) }
                        },
                    )
                    if (index < KaChatBot.all.size - 1) SettingsDivider()
                }
            }
            Text(
                stringResource(if (KaChatBot.available.isEmpty()) R.string.bots_mainnet_only else R.string.s561_add_bot_footer),
                color = colors.textSecondary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp),
            )
        }
    }
}

@Composable
private fun AddBotRow(bot: KaChatBot, name: String, isAdded: Boolean, onTap: () -> Unit) {
    val colors = LocalAppColors.current
    val canUse = bot.unavailableReasonRes == null
    val label = stringResource(if (isAdded) R.string.s561_open else R.string.s561_add)
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 17.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BotAvatar(bot, size = 44.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(name, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text(stringResource(bot.summaryRes), color = colors.textSecondary, fontSize = 15.sp)
        }
        Text(
            label,
            color = (if (isAdded) KaspaTeal else Color.Black).copy(alpha = if (canUse) 1f else 0.5f),
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier
                .alpha(if (canUse) 1f else 0.4f)
                .clip(CircleShape)
                .background(if (isAdded) KaspaTeal.copy(alpha = 0.15f) else KaspaTeal)
                .clickable(enabled = canUse, onClick = onTap)
                .semantics { contentDescription = "$label, $name" }
                .padding(horizontal = 16.dp, vertical = 7.dp),
        )
    }
}
