package com.kachat.app.util

/**
 * The @token being typed at the caret of a post's text (iOS 01f71184 / 9e6d97bf
 * `KaPostsMentionToken`).
 *
 * At the caret, not the end of the text (owner, 2026-11-30): editing a post puts the caret inside
 * text that's already there, and an @ typed mid-post offered nothing.
 *
 * Walks back over the token only: the regex it replaced (`(^|[\s(\[{<"'])@([a-z0-9-]*)$`)
 * scanned the whole post, several times per keystroke (iOS audit 2026-11-27 P6).
 */
object KaPostsMentionToken {
    /** The token at a collapsed caret: [replaceStart] is its "@", [replaceEnd] the end of the word
     *  (what a completion replaces), [query] what's typed from the "@" to the caret, lowercased. */
    data class Token(val replaceStart: Int, val replaceEnd: Int, val query: String)

    private fun isTokenChar(ch: Char) = ch.code < 128 && (ch.isLetterOrDigit() || ch == '-')

    /** The token around a collapsed caret ([selectionStart] == [selectionEnd]); null for a
     *  highlighted range. It must start the text or follow whitespace or opening punctuation, so
     *  emails don't trigger it. */
    fun token(text: String, selectionStart: Int, selectionEnd: Int): Token? {
        if (selectionStart != selectionEnd) return null
        val caret = selectionEnd.coerceIn(0, text.length)
        var start = caret
        while (start > 0 && isTokenChar(text[start - 1])) start -= 1
        if (start == 0) return null
        val at = start - 1
        if (text[at] != '@') return null
        if (at > 0) {
            val lead = text[at - 1]
            if (!(lead.isWhitespace() || lead in "([{<\"'")) return null
        }
        var end = caret
        while (end < text.length && isTokenChar(text[end])) end += 1
        return Token(at, end, text.substring(start, caret).lowercase())
    }

    /** The token at the caret ("" right after "@"), lowercased, or null. */
    fun query(text: String, selectionStart: Int, selectionEnd: Int): String? = token(text, selectionStart, selectionEnd)?.query

    /** The token at the end of [text]. */
    fun query(text: String): String? = query(text, text.length, text.length)

    /** Replaces the token at the caret with "@handle" and returns the new text and the caret after
     *  it, or null when there's no token there. At the end of the text a space follows; before a
     *  space the caret steps over it; before a line break or punctuation ("@al|,") nothing is
     *  added and the caret stays right after the name (iOS 61527107: it went past a line break,
     *  and wrote "@alice ,"). */
    fun complete(handle: String, text: String, selectionStart: Int, selectionEnd: Int): Pair<String, Int>? {
        val token = token(text, selectionStart, selectionEnd) ?: return null
        val next = text.getOrNull(token.replaceEnd)
        val inserted = "@$handle"
        val replacement = if (next == null) "$inserted " else inserted
        val updated = text.substring(0, token.replaceStart) + replacement + text.substring(token.replaceEnd)
        val caret = token.replaceStart + replacement.length + (if (next == ' ') 1 else 0)
        return updated to caret.coerceAtMost(updated.length)
    }
}
