package com.kachat.app.services

import java.util.concurrent.ConcurrentHashMap

/**
 * Which addresses the Kaspa REST API has already answered for (iOS 9eb1c52b `AddressActivityService.everUsed`).
 *
 * The server counts every address against an allowance the whole internet connection shares, 3,000 that fill back up at
 * about 2 a second, and each pull down of Wallet asked about 1,450, after which nothing could be read for minutes (owner,
 * 2026-12-28). A used address stays used; "never used" is good for a day.
 */
class AskedAddresses(
    private val readSaved: (owner: String) -> Map<String, Long>,
    private val writeSaved: (owner: String, said: Map<String, Long>) -> Unit,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    /** [isFromMemory]: some "never used" were remembered, so what landed there since is for a node to say. */
    data class EverUsed(val used: Set<String>, val isFromMemory: Boolean)

    /** By the address's last 16 characters (its checksum covers the network), [USED], else when it was said to be unused. */
    private val remembered = ConcurrentHashMap<String, Long>()
    private val loadedOwners = HashSet<String>()

    /**
     * Which of [addresses] were ever used, [ask]ing the server only about ones it hasn't answered for, [partSize] at a time;
     * null when it couldn't be asked. [asksAgain]: a "never used" from before isn't enough (an import, once).
     */
    suspend fun everUsed(
        addresses: List<String>,
        owner: String?,
        partSize: Int,
        asksAgain: Boolean = false,
        ask: suspend (List<String>) -> Map<String, Long>?,
    ): EverUsed? {
        if (owner != null) load(owner)
        val now = nowMs()
        fun answer(address: String): Boolean? {
            val said = remembered[key(address)] ?: return null
            return if (said == USED) true else if (now - said < UNUSED_GOOD_FOR_MS && said <= now) false else null
        }
        val isFromMemory = !asksAgain && addresses.any { answer(it) == false }
        val unasked = addresses.filter { if (asksAgain) answer(it) != true else answer(it) == null }
        var isComplete = true
        try {
            // a part at a time, each kept: a refusal halfway doesn't have the first part asked, and counted, again
            for (part in unasked.chunked(partSize)) {
                val said = ask(part)
                if (said == null) {
                    isComplete = false
                    break
                }
                for (address in part) remembered[key(address)] = if (said.containsKey(address)) USED else now
            }
        } finally {
            if (owner != null && unasked.isNotEmpty()) save(owner, unasked)
        }
        if (!isComplete) return null
        return EverUsed(addresses.filterTo(HashSet()) { answer(it) == true }, isFromMemory)
    }

    @Synchronized
    private fun load(owner: String) {
        if (!loadedOwners.add(owner)) return
        for ((key, said) in readSaved(owner)) {
            val had = remembered[key]
            remembered[key] = if (had == null) said else if (had == USED || said == USED) USED else maxOf(had, said)
        }
    }

    @Synchronized
    private fun save(owner: String, asked: List<String>) {
        val saved = HashMap(readSaved(owner))
        for (address in asked) remembered[key(address)]?.let { saved[key(address)] = it }
        writeSaved(owner, saved)
    }

    companion object {
        const val USED = 0L
        const val UNUSED_GOOD_FOR_MS = 86_400_000L

        internal fun key(address: String): String = address.lowercase().takeLast(16)

        /** One "key time" a line. */
        internal fun encode(said: Map<String, Long>): String = said.entries.joinToString("\n") { "${it.key} ${it.value}" }

        internal fun decode(text: String?): Map<String, Long> {
            val out = HashMap<String, Long>()
            text?.lineSequence()?.forEach { line ->
                val time = line.substringAfter(' ', "").toLongOrNull() ?: return@forEach
                out[line.substringBefore(' ')] = time
            }
            return out
        }
    }
}
