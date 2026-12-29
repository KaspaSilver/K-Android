package com.kachat.app.services

/**
 * What was typed when an edit began, back in the field once the edit is cancelled or sent (iOS 38e3570e `TextBeforeEdit`,
 * 2026-12-28: it was lost). By account and conversation ([DraftStore]'s keys), and saved, so an edit K was closed on doesn't
 * lose it either (iOS 3404f8b7): [DraftStore] puts what's left over back as the draft when it reads an account's.
 */
object TextBeforeEdit {
    /** One account's kept texts, by conversation. */
    interface Storage {
        fun read(account: String): Map<String, String>
        fun write(account: String, texts: Map<String, String>)
    }

    /** Set by [DraftStore] as it's made; memory only without one. */
    @Volatile var storage: Storage? = null

    private val kept = HashMap<String, MutableMap<String, String>>()

    private fun account(address: String) = address.trim().lowercase()

    private fun texts(account: String): MutableMap<String, String> =
        kept.getOrPut(account) { storage?.read(account).orEmpty().toMutableMap() }

    @Synchronized
    fun keep(text: String, account: String, chat: String) {
        val owner = account(account)
        val texts = texts(owner)
        texts[chat.lowercase()] = text
        storage?.write(owner, texts)
    }

    @Synchronized
    fun peek(account: String, chat: String): String = texts(account(account))[chat.lowercase()].orEmpty()

    @Synchronized
    fun take(account: String, chat: String): String {
        val owner = account(account)
        val texts = texts(owner)
        val text = texts.remove(chat.lowercase()) ?: return ""
        storage?.write(owner, texts)
        return text
    }

    /** Everything still kept for [account], and no longer: its edits are over (K was closed, or another account was signed
     *  in), so each is its chat's draft again. */
    @Synchronized
    fun takeLeftOver(account: String): Map<String, String> {
        val owner = account(account)
        val left = texts(owner).toMap()
        if (left.isNotEmpty()) forget(owner)
        return left
    }

    /** [account]'s, erased with its drafts. */
    @Synchronized
    fun forget(account: String) {
        val owner = account(account)
        kept.remove(owner)
        storage?.write(owner, emptyMap())
    }
}
