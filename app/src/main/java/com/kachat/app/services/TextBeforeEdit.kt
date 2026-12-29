package com.kachat.app.services

import java.util.concurrent.ConcurrentHashMap

/**
 * What was typed when an edit began, back in the field once the edit is cancelled or sent (iOS 38e3570e `TextBeforeEdit`,
 * 2026-12-28: it was lost). In memory, by account and conversation ([DraftStore]'s keys).
 */
object TextBeforeEdit {
    private val kept = ConcurrentHashMap<String, String>()

    private fun key(account: String, chat: String) = "${account.lowercase()}|${chat.lowercase()}"

    fun keep(text: String, account: String, chat: String) {
        kept[key(account, chat)] = text
    }

    fun peek(account: String, chat: String): String = kept[key(account, chat)].orEmpty()

    fun take(account: String, chat: String): String = kept.remove(key(account, chat)).orEmpty()
}
