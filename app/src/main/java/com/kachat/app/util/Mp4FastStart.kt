package com.kachat.app.util

import java.io.File
import java.io.RandomAccessFile

/**
 * The movie's index ("moov") moved ahead of its media ("mdat"), the chunk offsets moved with it: iOS exports a
 * Nextcloud video with `shouldOptimizeForNetworkUse`, which writes it that way, so a share link starts playing before
 * the whole file is down. MediaMuxer writes the index last; this rewrites the file as iOS would have written it.
 */
object Mp4FastStart {
    /** One top-level box: where it starts, its whole length and its type. */
    data class Box(val offset: Long, val size: Long, val type: String)

    /** The top-level boxes of a file [length] bytes long, read through [read]; null when they don't add up. */
    fun topLevelBoxes(length: Long, read: (offset: Long, count: Int) -> ByteArray): List<Box>? {
        val boxes = ArrayList<Box>()
        var at = 0L
        while (at < length) {
            if (length - at < 8) return null
            val head = read(at, 8)
            var size = u32(head, 0)
            val type = String(head, 4, 4, Charsets.ISO_8859_1)
            if (size == 1L) {
                if (length - at < 16) return null
                size = u64(read(at + 8, 8), 0)
            } else if (size == 0L) {
                size = length - at
            }
            if (size < 8 || at + size > length) return null
            boxes.add(Box(at, size, type))
            at += size
        }
        return boxes
    }

    /** Containers on the way from "moov" down to the chunk offset tables. */
    private val CONTAINERS = setOf("moov", "trak", "mdia", "minf", "stbl", "edts", "dinf", "mvex")

    /**
     * Adds [delta] to every chunk offset in [moov] (a whole "moov" box), in place. False when an offset would no
     * longer fit its 32-bit table or the box doesn't parse: the file is then left as MediaMuxer wrote it.
     */
    fun shiftChunkOffsets(moov: ByteArray, delta: Long): Boolean = shiftWithin(moov, 8, moov.size, delta)

    private fun shiftWithin(data: ByteArray, start: Int, end: Int, delta: Long): Boolean {
        var at = start
        while (at + 8 <= end) {
            var size = u32(data, at)
            val type = String(data, at + 4, 4, Charsets.ISO_8859_1)
            var header = 8
            if (size == 1L) {
                if (at + 16 > end) return false
                size = u64(data, at + 8)
                header = 16
            } else if (size == 0L) {
                size = (end - at).toLong()
            }
            if (size < header || at + size > end) return false
            val boxEnd = (at + size).toInt()
            when (type) {
                in CONTAINERS -> if (!shiftWithin(data, at + header, boxEnd, delta)) return false
                "stco", "co64" -> {
                    val body = at + header + 4 // version and flags
                    if (body + 4 > boxEnd) return false
                    val count = u32(data, body)
                    val width = if (type == "stco") 4 else 8
                    if (body + 4 + count * width > boxEnd) return false
                    for (i in 0 until count.toInt()) {
                        val p = body + 4 + i * width
                        if (type == "stco") {
                            val shifted = u32(data, p) + delta
                            if (shifted > 0xFFFF_FFFFL) return false
                            put32(data, p, shifted)
                        } else {
                            put64(data, p, u64(data, p) + delta)
                        }
                    }
                }
            }
            at = boxEnd
        }
        return at == end
    }

    /**
     * [bytes] with its "moov" ahead of its first "mdat"; the same array when it already is, or when it can't be done.
     * The in-memory twin of [rewrite], for the tests.
     */
    fun fastStart(bytes: ByteArray): ByteArray {
        val boxes = topLevelBoxes(bytes.size.toLong()) { offset, count -> bytes.copyOfRange(offset.toInt(), offset.toInt() + count) }
            ?: return bytes
        val plan = plan(boxes) ?: return bytes
        val moov = bytes.copyOfRange(plan.moov.offset.toInt(), (plan.moov.offset + plan.moov.size).toInt())
        if (!shiftChunkOffsets(moov, plan.moov.size)) return bytes
        val out = java.io.ByteArrayOutputStream(bytes.size)
        for (box in plan.order) {
            if (box === plan.moov) out.write(moov) else out.write(bytes, box.offset.toInt(), box.size.toInt())
        }
        return out.toByteArray()
    }

    private class Plan(val moov: Box, val order: List<Box>)

    /** The boxes in their new order: "moov" just before the first "mdat"; null when there is nothing to move. */
    private fun plan(boxes: List<Box>): Plan? {
        val moov = boxes.singleOrNull { it.type == "moov" } ?: return null
        val firstMdat = boxes.indexOfFirst { it.type == "mdat" }
        val moovIndex = boxes.indexOf(moov)
        if (firstMdat < 0 || moovIndex < firstMdat) return null
        val order = boxes.toMutableList()
        order.removeAt(moovIndex)
        order.add(firstMdat, moov)
        return Plan(moov, order)
    }

    /**
     * Writes [input] with its index first to [output]. False (and [output] removed) when it already was, or when it
     * can't be rewritten; the caller then keeps [input] as it is.
     */
    fun rewrite(input: File, output: File): Boolean {
        try {
            RandomAccessFile(input, "r").use { source ->
                val length = source.length()
                val boxes = topLevelBoxes(length) { offset, count ->
                    ByteArray(count).also { source.seek(offset); source.readFully(it) }
                } ?: return false
                val plan = plan(boxes) ?: return false
                if (plan.moov.size > 64L * 1024 * 1024) return false
                val moov = ByteArray(plan.moov.size.toInt()).also { source.seek(plan.moov.offset); source.readFully(it) }
                if (!shiftChunkOffsets(moov, plan.moov.size)) return false
                java.io.FileOutputStream(output).use { sink ->
                    val buffer = ByteArray(1 shl 16)
                    for (box in plan.order) {
                        if (box === plan.moov) {
                            sink.write(moov)
                            continue
                        }
                        source.seek(box.offset)
                        var left = box.size
                        while (left > 0) {
                            val n = source.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                            if (n < 0) throw java.io.EOFException()
                            sink.write(buffer, 0, n)
                            left -= n
                        }
                    }
                }
            }
            return true
        } catch (e: Exception) {
            output.delete()
            return false
        }
    }

    private fun u32(b: ByteArray, at: Int): Long =
        ((b[at].toLong() and 0xFF) shl 24) or ((b[at + 1].toLong() and 0xFF) shl 16) or
            ((b[at + 2].toLong() and 0xFF) shl 8) or (b[at + 3].toLong() and 0xFF)

    private fun u64(b: ByteArray, at: Int): Long = (u32(b, at) shl 32) or u32(b, at + 4)

    private fun put32(b: ByteArray, at: Int, v: Long) {
        for (i in 0 until 4) b[at + i] = (v ushr (24 - 8 * i)).toByte()
    }

    private fun put64(b: ByteArray, at: Int, v: Long) {
        for (i in 0 until 8) b[at + i] = (v ushr (56 - 8 * i)).toByte()
    }
}
