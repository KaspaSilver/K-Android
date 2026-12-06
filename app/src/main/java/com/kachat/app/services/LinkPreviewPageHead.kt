package com.kachat.app.services

/**
 * What a page says about itself: its `<meta>` tags and title, read in one pass (iOS 7d1617b9
 * `LinkPreviewService.PageHead`). The patterns used before took time growing with the square of the
 * page, so a page made for it held up every preview (audit 2026-12-04 M12). Attributes in any order,
 * single, double or no quotes: real pages aren't consistent about either.
 */
internal class LinkPreviewPageHead(private val html: String) {
    /** By `property` or `name`, in lower case: the first of each that says something. */
    val meta: Map<String, String> get() = found
    var title: String? = null
        private set

    private val found = HashMap<String, String>()

    init {
        var at = 0
        var tags = 0
        while (at < html.length && tags < MAX_TAGS) {
            if (html[at] != '<') {
                at++
                continue
            }
            when {
                hasName("meta", at + 1) -> {
                    tags++
                    at = readMeta(at + 5)
                }
                title == null && hasName("title", at + 1) -> {
                    tags++
                    at = readTitle(at + 6)
                }
                // what a page says about itself comes before this
                title != null && found.isNotEmpty() && hasName("body", at + 1) -> at = html.length
                else -> at++
            }
        }
    }

    /** [name] at [start], in any case, with the tag's name ending there. */
    private fun hasName(name: String, start: Int): Boolean {
        val end = start + name.length
        if (end >= html.length) return false
        for (i in name.indices) if ((html[start + i].code or 0x20) != name[i].code) return false
        return isSpace(html[end]) || html[end] == '>'
    }

    private fun isSpace(c: Char): Boolean = c == ' ' || c in '\t'..'\r'

    /** Its attributes, up to its `>`; where reading goes on. */
    private fun readMeta(start: Int): Int {
        val end = minOf(html.length, start + MAX_TAG)
        var at = start
        var key: String? = null
        var content: String? = null
        while (at < end && html[at] != '>') {
            if (isSpace(html[at]) || html[at] == '/') {
                at++
                continue
            }
            val nameStart = at
            while (at < end && !isSpace(html[at]) && html[at] != '=' && html[at] != '>') at++
            val name = html.substring(nameStart, at).lowercase()
            while (at < end && isSpace(html[at])) at++
            if (at >= end || html[at] != '=') continue
            at++
            while (at < end && isSpace(html[at])) at++
            if (at >= end) break
            val quote = html[at]
            val valueStart: Int
            val valueEnd: Int
            if (quote == '"' || quote == '\'') {
                at++
                valueStart = at
                while (at < end && html[at] != quote) at++
                valueEnd = at
                if (at < end) at++
            } else {
                valueStart = at
                while (at < end && !isSpace(html[at]) && html[at] != '>') at++
                valueEnd = at
            }
            when (name) {
                "property", "name" -> if (key == null) key = html.substring(valueStart, valueEnd).trim().lowercase()
                "content" -> if (content == null) content = html.substring(valueStart, valueEnd).trim()
            }
        }
        if (!key.isNullOrEmpty() && !content.isNullOrEmpty() && key !in found) found[key] = content
        return at
    }

    private fun readTitle(start: Int): Int {
        val end = minOf(html.length, start + MAX_TAG)
        var at = start
        while (at < end && html[at] != '>') at++
        if (at >= end) return at
        at++
        val textStart = at
        while (at < end && html[at] != '<') at++
        html.substring(minOf(textStart, at), at).trim().takeIf { it.isNotEmpty() }?.let { title = it }
        return at
    }

    private companion object {
        const val MAX_TAG = 8_192
        const val MAX_TAGS = 400
    }
}
