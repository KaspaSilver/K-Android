package com.kachat.app.services.quantumsafe

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Which of a group's epochs had their keys sent the quantum-safe way (iOS `QuantumSafeGroupEpochs`,
 * QUANTUM_SAFE_CHATS.md section 9), per account: the admin's phone notes each one it makes, and every phone notes an
 * epoch whose root it opened from a box (type 4) or, the admin's own copy, a self-sealed one (type 3). So a restored
 * phone knows again from the chain alone. A group is quantum-safe while its current epoch is in here.
 */
object QuantumSafeGroupEpochs {
    /** Epochs kept per group, newest: only the current one matters, the rest are history. */
    private const val KEPT_PER_GROUP = 64
    private const val PREFS = "kachat_pq_group_epochs"

    private val lock = Any()
    private var cache: Pair<String, MutableMap<String, MutableList<Long>>>? = null
    private val memory = HashMap<String, String>()

    private fun key(account: String) = "kachat_pq_group_epochs_v1_${account.lowercase()}"

    private fun read(account: String): String? {
        val context = QuantumSafeStorage.context ?: return memory[key(account)]
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key(account), null)
    }

    private fun write(account: String, value: String) {
        val context = QuantumSafeStorage.context
        if (context == null) { memory[key(account)] = value; return }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(key(account), value).apply()
    }

    private fun load(account: String): MutableMap<String, MutableList<Long>> {
        val a = account.lowercase()
        cache?.let { if (it.first == a) return it.second }
        val epochs = HashMap<String, MutableList<Long>>()
        read(a)?.let { saved ->
            runCatching {
                val o = JSONObject(saved)
                for (group in o.keys()) {
                    val list = o.optJSONArray(group) ?: continue
                    epochs[group] = MutableList(list.length()) { list.getLong(it) }
                }
            }
        }
        cache = a to epochs
        return epochs
    }

    fun contains(groupId: String, epoch: Long, account: String): Boolean = synchronized(lock) {
        load(account)[groupId.lowercase()]?.contains(epoch) == true
    }

    fun note(groupId: String, epoch: Long, account: String) = synchronized(lock) {
        val epochs = load(account)
        val group = groupId.lowercase()
        val list = epochs.getOrPut(group) { ArrayList() }
        if (list.contains(epoch)) return@synchronized
        list.add(epoch)
        list.sort()
        while (list.size > KEPT_PER_GROUP) list.removeAt(0)
        val o = JSONObject()
        for ((g, l) in epochs) o.put(g, JSONArray(l))
        write(account, o.toString())
    }

    /** Delete Account. */
    fun removeAll(account: String) = synchronized(lock) {
        val context = QuantumSafeStorage.context
        if (context == null) memory.remove(key(account))
        else context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(key(account)).apply()
        if (cache?.first == account.lowercase()) cache = null
    }
}
