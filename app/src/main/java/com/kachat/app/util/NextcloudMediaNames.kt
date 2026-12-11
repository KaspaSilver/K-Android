package com.kachat.app.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * The names and content types media goes to Nextcloud under, as iPhone names it (iOS
 * `ChatDetailView` / `GroupChatDetailView` `mediaTimestampFormatter`, `sniffImageFormat`,
 * `MediaLocationStrip.videoWithoutLocation`, the voice note's "voice_<stamp>.m4a"): the server and
 * every other client see what iPhone would have sent. Pure, for the tests.
 */
object NextcloudMediaNames {
    /** One kind of name ending and the content type that goes with it. */
    data class Kind(val ext: String, val contentType: String)

    /** "20260811-101502": iOS's `yyyyMMdd-HHmmss` in en_US_POSIX, the phone's own time zone. */
    fun stamp(nowMs: Long, zone: TimeZone = TimeZone.getDefault()): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).apply { timeZone = zone }.format(Date(nowMs))

    /** A voice note: always an AAC .m4a, "audio/mp4". */
    val VOICE = Kind("m4a", "audio/mp4")

    fun voiceFilename(nowMs: Long, zone: TimeZone = TimeZone.getDefault()): String = "voice_${stamp(nowMs, zone)}.${VOICE.ext}"

    fun photoFilename(kind: Kind, nowMs: Long, zone: TimeZone = TimeZone.getDefault()): String = "photo_${stamp(nowMs, zone)}.${kind.ext}"

    fun videoFilename(ext: String, nowMs: Long, zone: TimeZone = TimeZone.getDefault()): String = "video_${stamp(nowMs, zone)}.$ext"

    /**
     * iOS `sniffImageFormat`: the photo's own bytes say what it is, so the stored name's ending matches its
     * container (Nextcloud serves the Content-Type from it). Any ISO-BMFF image ("ftyp" at 4) is "heic"; anything
     * unknown is "jpg".
     */
    fun sniffImage(bytes: ByteArray): Kind {
        fun startsWith(vararg magic: Int) = bytes.size >= magic.size && magic.indices.all { (bytes[it].toInt() and 0xFF) == magic[it] }
        fun ascii(at: Int, text: String) = bytes.size >= at + text.length && text.indices.all { bytes[at + it] == text[it].code.toByte() }
        return when {
            startsWith(0xFF, 0xD8, 0xFF) -> Kind("jpg", "image/jpeg")
            startsWith(0x89, 0x50, 0x4E, 0x47) -> Kind("png", "image/png")
            startsWith(0x47, 0x49, 0x46, 0x38) -> Kind("gif", "image/gif")
            bytes.size >= 12 && ascii(0, "RIFF") && ascii(8, "WEBP") -> Kind("webp", "image/webp")
            bytes.size >= 12 && ascii(4, "ftyp") -> Kind("heic", "image/heic")
            else -> Kind("jpg", "image/jpeg")
        }
    }

    /** iOS `MediaLocationStrip.videoTypes`, in its order. */
    val VIDEO_TYPES = listOf(
        Kind("mp4", "video/mp4"),
        Kind("mov", "video/quicktime"),
        Kind("m4v", "video/x-m4v"),
    )

    /**
     * The picked video's own name ending: from its file name, else its content type, else "mov" (iOS
     * `PickedMovieFile`: a file with no ending is copied as ".mov").
     */
    fun videoSourceExt(displayName: String?, contentType: String?): String {
        val fromName = displayName?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.isNotEmpty() && it.length <= 5 && it.all(Char::isLetterOrDigit) }
        if (fromName != null) return fromName
        return when (contentType?.lowercase()?.substringBefore(';')?.trim()) {
            "video/mp4" -> "mp4"
            "video/quicktime" -> "mov"
            "video/x-m4v" -> "m4v"
            "video/3gpp" -> "3gp"
            "video/3gpp2" -> "3g2"
            "video/webm" -> "webm"
            "video/x-matroska" -> "mkv"
            else -> "mov"
        }
    }

    /**
     * iOS `videoWithoutLocation`'s choice: an ".mp4" stays MP4, anything else is written as QuickTime (.mov); the other
     * types follow as fallbacks, in iOS's order. Android writes each with MediaMuxer's MPEG-4 writer - MOV and MP4 are
     * both ISO-BMFF - so the first is the one used.
     */
    fun videoTypesFor(sourceExt: String): List<Kind> {
        val wanted = if (sourceExt.lowercase() == "mp4") "mp4" else "mov"
        return VIDEO_TYPES.filter { it.ext == wanted } + VIDEO_TYPES.filter { it.ext != wanted }
    }
}
