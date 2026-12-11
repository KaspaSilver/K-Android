package com.kachat.app.util

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonParser

/**
 * A saved list read entry by entry (iOS 1c54aa68 `SavedList`, audit 2026-12-10-3 M1): one entry this build can't read
 * no longer empties the list for the next save to write over. Its raw JSON is kept and written back after the others,
 * unchanged. Used for `.kachat` claims, Waiting Period holds, gifts and invites.
 */
object SavedJsonList {
    /** [items] read; [unreadable] each entry that wasn't, as it was; [notAList] when the saved text isn't a JSON list. */
    class Read<T>(val items: List<T>, val unreadable: List<JsonElement>, val notAList: Boolean)

    /** [json] entry by entry, [row] reading one (a throw or null leaves it unreadable). Nothing saved reads as empty. */
    fun <T : Any> read(json: String?, row: (JsonElement) -> T?): Read<T> {
        if (json.isNullOrEmpty()) return Read(emptyList(), emptyList(), notAList = false)
        val array = runCatching { JsonParser.parseString(json) }.getOrNull()?.takeIf { it.isJsonArray }?.asJsonArray
            ?: return Read(emptyList(), emptyList(), notAList = true)
        val items = ArrayList<T>(array.size())
        val unreadable = ArrayList<JsonElement>()
        for (element in array) {
            val item = try {
                row(element)
            } catch (e: Exception) {
                null
            }
            if (item != null) items += item else unreadable += element
        }
        return Read(items, unreadable, notAList = false)
    }

    /** [encoded] (a JSON list) with the [unreadable] entries after its own, as they were. */
    fun keeping(encoded: String, unreadable: List<JsonElement>): String {
        if (unreadable.isEmpty()) return encoded
        val array = runCatching { JsonParser.parseString(encoded).asJsonArray }.getOrNull() ?: JsonArray()
        for (element in unreadable) array.add(element)
        return array.toString()
    }

    /** Where a saved text that isn't a list is set aside (`<key>_unreadable`, as iOS). */
    fun asideKey(key: String): String = key + "_unreadable"
}
