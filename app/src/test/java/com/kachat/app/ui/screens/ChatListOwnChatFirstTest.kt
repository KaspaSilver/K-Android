package com.kachat.app.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test

/** Your Address is always the first row of Chats, except in search results (iOS 5d533a44). */
class ChatListOwnChatFirstTest {
    private val own: (String) -> Boolean = { it == "me" }

    @Test
    fun ownChatMovesFirstKeepingTheOthersInOrder() {
        assertEquals(listOf("me", "a", "b", "c"), withOwnChatFirst(listOf("a", "b", "me", "c"), isSearching = false, isOwnChat = own))
    }

    @Test
    fun alreadyFirstOrMissingIsUnchanged() {
        assertEquals(listOf("me", "a"), withOwnChatFirst(listOf("me", "a"), isSearching = false, isOwnChat = own))
        assertEquals(listOf("a", "b"), withOwnChatFirst(listOf("a", "b"), isSearching = false, isOwnChat = own))
        assertEquals(emptyList<String>(), withOwnChatFirst(emptyList(), isSearching = false, isOwnChat = own))
    }

    @Test
    fun searchResultsKeepTheirOrder() {
        assertEquals(listOf("a", "me"), withOwnChatFirst(listOf("a", "me"), isSearching = true, isOwnChat = own))
    }
}
