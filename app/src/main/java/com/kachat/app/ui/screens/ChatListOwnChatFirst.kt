package com.kachat.app.ui.screens

/**
 * Your own chat (Your Address) is always the first row of Chats, whatever came in since (iOS 5d533a44, owner
 * 2026-12-04), except in search results, where it keeps its place by date. Pure, for tests.
 */
internal fun <T> withOwnChatFirst(entries: List<T>, isSearching: Boolean, isOwnChat: (T) -> Boolean): List<T> {
    if (isSearching) return entries
    val own = entries.indexOfFirst(isOwnChat)
    if (own <= 0) return entries
    return buildList(entries.size) {
        add(entries[own])
        entries.forEachIndexed { index, entry -> if (index != own) add(entry) }
    }
}
