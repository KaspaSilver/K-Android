package com.kachat.app.ui.screens

/**
 * A post's text with what's never shown taken out, and where each place in it went ([at]). Every lookup is a binary search:
 * counted from the start of the text each time, a long reply full of names and styles held its thread up (iOS 5.7, audit
 * 2026-12-31). Pure, for the tests.
 */
internal class KaPostTextCuts private constructor(val text: String, private val starts: IntArray, private val length: Int) {
    /** Where the character at [index] of the whole text is now; one inside a cut, where the cut was. */
    fun at(index: Int): Int {
        var low = 0
        var high = starts.size
        while (low < high) {
            val middle = (low + high) / 2
            if (starts[middle] < index) low = middle + 1 else high = middle
        }
        if (low == 0) return index
        return index - (low - 1) * length - minOf(length, index - starts[low - 1])
    }

    companion object {
        private const val ENDING = ".kachat"

        /** [text] without the ".kachat" that ends any of [mentions] (in order, never overlapping). */
        fun of(text: String, mentions: List<IntRange>): KaPostTextCuts {
            val starts = mentions.mapNotNull { range ->
                val start = range.last + 1 - ENDING.length
                start.takeIf { it > range.first && text.regionMatches(it, ENDING, 0, ENDING.length, ignoreCase = true) }
            }
            if (starts.isEmpty()) return KaPostTextCuts(text, IntArray(0), ENDING.length)
            val out = StringBuilder(text.length)
            var cursor = 0
            for (start in starts) {
                out.append(text, cursor, start)
                cursor = start + ENDING.length
            }
            out.append(text, cursor, text.length)
            return KaPostTextCuts(out.toString(), starts.toIntArray(), ENDING.length)
        }

        /** [range] minus [blocked] (in order, never overlapping), in order. */
        fun outside(blocked: List<IntRange>, range: IntRange): List<IntRange> {
            if (range.isEmpty()) return emptyList()
            var low = 0
            var high = blocked.size
            while (low < high) {
                val middle = (low + high) / 2
                if (blocked[middle].last < range.first) low = middle + 1 else high = middle
            }
            val out = ArrayList<IntRange>(2)
            var cursor = range.first
            while (low < blocked.size && blocked[low].first <= range.last) {
                if (blocked[low].first > cursor) out += cursor until blocked[low].first
                cursor = maxOf(cursor, blocked[low].last + 1)
                low++
            }
            if (cursor <= range.last) out += cursor..range.last
            return out
        }
    }
}
