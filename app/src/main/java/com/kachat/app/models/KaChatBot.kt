package com.kachat.app.models

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.LiveHelp
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.ui.graphics.vector.ImageVector
import com.kachat.app.R

/**
 * One KaChat bot: a Kaspa address that answers in an ordinary 1:1 chat (the KaChat-Bot repo, run
 * from the Kaspa Quick Start panel). Messaging it starts a private conversation; it asks its setup
 * questions in the chat (iOS `KaChatBot`, 82ab31d).
 */
data class KaChatBot(
    val id: String,
    @StringRes val nameRes: Int,
    @StringRes val summaryRes: Int,
    val icon: ImageVector,
    /** The bot's mainnet address. Bots run on mainnet only. */
    val address: String,
) {
    /** Why the bot can't be messaged from here (a string resource), or null when it can. */
    @get:StringRes
    val unavailableReasonRes: Int?
        get() = when {
            address.isEmpty() -> R.string.bots_coming_soon
            !com.kachat.app.util.KaspaAddress.isValidOnActiveNetwork(address) -> R.string.bots_mainnet_only
            else -> null
        }

    /** What Share copies (iOS 63daa3ed `shareURL`, owner 2026-12-10): the bot's profile link,
     *  `https://share.kdigitalfreedom.app/u/<address>`, the same builder anyone's profile Share uses.
     *  K draws it as the bot's card in chats and posts and opens the bot's chat from it; the site
     *  shows its profile page. Null for a bot with no address yet. */
    val shareUrl: String?
        get() = address.trim().takeIf { it.isNotEmpty() }?.let { com.kachat.app.ui.screens.KaChatLink.profileWebUrl(it) }

    companion object {
        /** Every bot, in the order Add Bot lists them and Chats shows ones added at the same time (iOS 82ab31d, 7dd508a;
         *  the mainnet addresses from 64ce0c7). */
        val all: List<KaChatBot> = listOf(
            KaChatBot(
                id = "block-rewards",
                nameRes = R.string.bot_block_rewards_name,
                summaryRes = R.string.bot_block_rewards_summary,
                icon = Icons.Outlined.ViewInAr,
                address = "kaspa:qram07v34rnfwthwc7vssvgapxtdy9mheg8mz0v0yudqtm8z94sv5upwasd8q",
            ),
            KaChatBot(
                id = "wallet",
                nameRes = R.string.bot_wallet_name,
                summaryRes = R.string.bot_wallet_summary,
                icon = com.kachat.app.ui.theme.IosSymbols.WalletPass,
                address = "kaspa:qzh3m296f44ez75avxd4k0dyvv5hj6sf06cuzaty5hk89w9nsprr6nngjsfvq",
            ),
            KaChatBot(
                id = "price",
                nameRes = R.string.bot_price_name,
                summaryRes = R.string.bot_price_summary,
                icon = Icons.AutoMirrored.Outlined.ShowChart,
                address = "kaspa:qzk2jrk7wq3zdw2n0260v87fglky82cg5u3pwy73wpktk3u864yecm5djll40",
            ),
            KaChatBot(
                id = "kaspa-answers",
                nameRes = R.string.bot_kaspa_answers_name,
                summaryRes = R.string.bot_kaspa_answers_summary,
                icon = Icons.AutoMirrored.Outlined.LiveHelp,
                address = "kaspa:qqj0vdfxv66xad0j382jeur2jpdpsjej2qzqzwaxtw66h2f3zg0djndh8ypq8",
            ),
        )

        private val addresses: Set<String> = all.map { it.address.lowercase() }.toSet()

        fun bot(address: String): KaChatBot? {
            val key = address.lowercase()
            return all.firstOrNull { it.address.lowercase() == key }
        }

        /** [address]'s bot name as a string resource, or null when it is no bot (iOS `BotNames`,
         *  7e0a520b). */
        @StringRes
        fun nameRes(address: String): Int? = bot(address)?.nameRes

        /**
         * What [address] is called when it is a bot, else null: its own name, locked in (owner,
         * iOS 7e0a520b `KaChatBot.name(for:)`). Read before any contact, Address Book or username
         * name, in K and in its notifications.
         */
        fun name(address: String): String? {
            val res = nameRes(address) ?: return null
            return runCatching { com.kachat.app.util.tr(res) }.getOrNull()
        }

        /** True for a bot's address. A bot is its own row in Chats, there once it's added, and can be
         *  deleted (iOS 1e5ef6ca [com.kachat.app.services.AddedBots], owner 2026-12-25). */
        fun isBot(address: String): Boolean = address.lowercase() in addresses

        /** The bots that can be messaged on this network. */
        val available: List<KaChatBot> get() = all.filter { it.unavailableReasonRes == null }
    }
}
