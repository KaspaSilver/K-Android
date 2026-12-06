package com.kachat.app.util

import com.kachat.app.R
import java.util.Base64

/**
 * What multisig's Copy buttons put on the clipboard and its Paste buttons read: ordinary text for any
 * chat, group or note (iOS e36493c5 `MultisigText`, owner 2026-12-03: no chat integration, only copy and
 * paste). A `#` line on top says what it is; KasSigner's own files start with one too, and readers skip
 * it. Nothing pasted is trusted: [MultisigGroup] and [MultisigTransaction] check all of it.
 */
object MultisigText {
    /** The key with the path that makes it a multisig one. Its seed's fingerprint isn't known here: zeros. */
    fun key(kpub: String): String =
        "# ${multisigText(R.string.msigbb_text_key, "Multisig key")}\n[00000000/45'/111111'/0']$kpub"

    fun wallet(group: MultisigGroup): String =
        "# ${multisigText(R.string.msigbb_text_wallet, "Multisig wallet")}, ${group.title}\n${group.descriptor}"

    /** The transaction with the signatures so far, in base64: a third shorter than hex. */
    fun request(kspt: ByteArray, signatures: Int, group: MultisigGroup): String =
        "# ${multisigText(R.string.msigbb_text_transaction, "Multisig transaction")}, ${progress(signatures, group.required)}\n" +
            Base64.getEncoder().encodeToString(kspt)

    /** Whatever a person somewhere else needs to do to get their key here. */
    fun invite(required: Int, total: Int): String = multisigText(
        R.string.msigbb_invite,
        "I'm setting up a $required of $total multisig wallet and need your KasSigner's key.",
        required, total,
    )

    fun shortKey(kpub: String): String = "${kpub.take(10)}…${kpub.takeLast(8)}"

    /** "1 of 2 signatures" */
    fun progress(signatures: Int, required: Int): String {
        val signed = minOf(signatures, required)
        return multisigText(R.string.msig345_signatures_progress, "$signed of $required signatures", signed, required)
    }

    fun progress(transaction: MultisigTransaction): String = progress(transaction.signers.size, transaction.group.required)

    // Reading

    /** The descriptor, else the first key, else the text itself. */
    fun code(raw: String): String {
        val text = straight(raw)
        val start = text.indexOf(MultisigGroup.DESCRIPTOR_PREFIX)
        if (start >= 0) {
            val end = text.indexOf(')', start)
            // cut short it's no wallet, and never just its first key
            if (end < 0) return text.trim()
            // a chat or a mail can have broken it over lines
            return text.substring(start, end + 1).filterNot { it.isWhitespace() }
        }
        return keys(raw).firstOrNull() ?: text.trim()
    }

    /** Every key in a text, with its path when it has one: several people's answers copied together. */
    fun keys(raw: String): List<String> = KEY.findAll(straight(raw)).map { it.value }.toList()

    /** The transaction in a pasted text, in base64 or hex; null when it holds none. */
    fun kspt(raw: String): ByteArray? {
        val lines = raw.split(LINE_BREAK).filter { it.isNotEmpty() && !it.trimStart().startsWith("#") }
        val whole = decoded(lines.joinToString("").filterNot { it.isWhitespace() })
        if (whole != null && reads(whole)) return whole
        // broken over lines with words around it: from the line it starts on, as many as make it whole
        // (iOS 7d1617b9, audit 2026-12-04 L14)
        val cleaned = lines.map { it.trim() }.filter { it.isNotEmpty() }.take(400)
        for (start in cleaned.indices) {
            if (!startsCode(cleaned[start])) continue
            val joined = StringBuilder()
            var best: ByteArray? = null
            var isWhole = false
            for (line in cleaned.subList(start, cleaned.size)) {
                if (!line.all(::isCodeChar)) break
                joined.append(line)
                val data = decoded(joined.toString()) ?: continue
                // a word after it can pass for more of it: one that reads in full is it
                val isAll = reads(data)
                if (isAll || !isWhole) best = data
                isWhole = isWhole || isAll
            }
            if (best != null) return best
        }
        // a single word of a sentence
        return lines.asSequence().flatMap { it.split(WORD_BREAK).asSequence() }.firstNotNullOfOrNull(::decoded) ?: whole
    }

    private fun reads(kspt: ByteArray): Boolean = KsptCodec.decode(kspt).isSuccess

    /** Hex is also valid base64, so it's tried first. */
    private fun decoded(text: String): ByteArray? {
        if (!startsCode(text)) return null
        return (bytesFromHex(text) ?: fromBase64(text))?.takeIf { KsptCodec.looksLikeKspt(it) }
    }

    /** "KSPT", in base64 or in hex: nothing else is worth decoding. */
    private fun startsCode(text: String): Boolean = text.startsWith("S1NQV") || text.startsWith("4b535054", ignoreCase = true)

    private fun fromBase64(text: String): ByteArray? =
        if (text.length % 4 != 0) null else runCatching { Base64.getDecoder().decode(text) }.getOrNull()

    private fun isCodeChar(c: Char): Boolean = c in '0'..'9' || c in 'A'..'Z' || c in 'a'..'z' || c == '+' || c == '/' || c == '='

    private val KEY = Regex("""(\[[0-9a-fA-F]{8}/[0-9'/]+\])?kpub[1-9A-HJ-NP-Za-km-z]{100,120}""")
    private val LINE_BREAK = Regex("""[\n\r\u000B\u000C\u0085\u2028\u2029]+""")
    private val WORD_BREAK = Regex("""\s+""")

    /** Keyboards and notes turn the path's ' into a curly one. */
    private fun straight(text: String): String = text.replace('\u2019', '\'').replace('\u2018', '\'').replace('\u2032', '\'')
}
