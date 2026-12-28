package com.kachat.app.viewmodels

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.InvalidationTracker
import com.kachat.app.repository.BroadcastRepository
import com.kachat.app.repository.ChatRepository
import com.kachat.app.repository.GroupRepository
import com.kachat.app.services.DeletedMessageLog
import com.kachat.app.services.MessageHit
import com.kachat.app.services.MessagePlace
import com.kachat.app.services.MessageSearch
import com.kachat.app.services.SearchableMessage
import com.kachat.app.services.WalletManager
import com.kachat.app.services.database.KaChatDatabase
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * The Chats list's message search (iOS 0cfb9cd4, 03fbc59c `MessageSearch`; the rules are [MessageSearch]'s). The first
 * search reads the words of every message once, off the main thread, and each letter typed after that only looks
 * through what was read. It's let go of when the field is emptied, and read again only once something in the store has
 * changed.
 */
@HiltViewModel
class MessageSearchViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val chatRepository: ChatRepository,
    private val groupRepository: GroupRepository,
    private val broadcastRepository: BroadcastRepository,
    private val walletManager: WalletManager,
    private val database: KaChatDatabase,
) : ViewModel() {
    private val _hits = MutableStateFlow<List<MessageHit>>(emptyList())
    val hits: StateFlow<List<MessageHit>> get() = _hits

    /** The messages are being read for the first search, with nothing to show yet. */
    private val _isReading = MutableStateFlow(false)
    val isReading: StateFlow<Boolean> get() = _isReading

    // Main thread only, but [isStale].
    private var messages: List<SearchableMessage>? = null
    private var readAt = 0L
    private var readJob: Deferred<List<SearchableMessage>>? = null
    private var searchJob: Job? = null

    /** The store saved a message, edit or deletion since the read began. */
    @Volatile private var isStale = false

    private val observer = object : InvalidationTracker.Observer(arrayOf("messages", "message_edits", "group_messages", "broadcast_messages")) {
        override fun onInvalidated(tables: Set<String>) {
            isStale = true
        }
    }

    init {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { database.invalidationTracker.addObserver(observer) }
                .onFailure { Log.w(TAG, "Search can't tell when messages change", it) }
        }
    }

    override fun onCleared() {
        close()
        CoroutineScope(Dispatchers.IO).launch { runCatching { database.invalidationTracker.removeObserver(observer) } }
    }

    /** Looks for [query] in the messages of [shown], the places the list's filter shows. */
    fun search(query: String, shown: Set<MessagePlace>) {
        searchJob?.cancel()
        val words = MessageSearch.wordsOf(query)
        if (words.isEmpty()) {
            close()
            return
        }
        // said at once, so "No Results" never flashes before the first search has looked
        if (messages == null) _isReading.value = true
        searchJob = viewModelScope.launch {
            // a word typed fast is looked for once
            delay(120)
            val all = allMessages()
            val found = withContext(Dispatchers.Default) {
                val wallet = runCatching { walletManager.getAddress() }.getOrNull().orEmpty()
                // deleted here since the read: not listed while it's reused
                val deleted = DeletedMessageLog.all(appContext, DeletedMessageLog.Kind.CHAT, wallet) +
                    DeletedMessageLog.all(appContext, DeletedMessageLog.Kind.GROUP, wallet)
                MessageSearch.find(words, all, shown, deleted) { !isActive }
            }
            _isReading.value = false
            _hits.value = found
        }
    }

    /** The field emptied, or another account: nothing read stays in memory. */
    fun close() {
        searchJob?.cancel()
        searchJob = null
        readJob?.cancel()
        readJob = null
        messages = null
        readAt = 0L
        _hits.value = emptyList()
        _isReading.value = false
    }

    private suspend fun allMessages(): List<SearchableMessage> {
        messages?.let { if (android.os.SystemClock.elapsedRealtime() - readAt < (if (isStale) FRESH_FOR_MS else OLD_AFTER_MS)) return it }
        readJob?.let { return it.await() }
        isStale = false
        // of its own, so a letter typed meanwhile waits for this read rather than starting another
        val job = viewModelScope.async(start = CoroutineStart.LAZY) {
            val read = withContext(Dispatchers.Default) { readEverything() }
            messages = read
            readAt = android.os.SystemClock.elapsedRealtime()
            readJob = null
            read
        }
        readJob = job
        return job.await()
    }

    private suspend fun readEverything(): List<SearchableMessage> = coroutineScope {
        listOf(
            async { read("chats") { chatRepository.searchableMessages() } },
            async { read("groups") { groupRepository.searchableMessages() } },
            async { read("public chats") { broadcastRepository.searchableMessages() } },
        ).awaitAll().flatten().sortedByDescending { it.dateMs }
    }

    /** One store that can't be read doesn't take the others' messages with it. */
    private suspend fun read(what: String, from: suspend () -> List<SearchableMessage>): List<SearchableMessage> = try {
        from()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't read the $what for search", e)
        emptyList()
    }

    private companion object {
        const val TAG = "MessageSearch"

        /** What was read is used at least this long, so a busy moment doesn't read everything on every letter; after it,
         *  again once a message arrived or changed. */
        const val FRESH_FOR_MS = 20_000L

        /** Read again after this whatever happened. */
        const val OLD_AFTER_MS = 600_000L
    }
}
