package com.kachat.app.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.os.Build
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * A photo or video sent via Nextcloud goes to a public link, so its location goes first (iOS 1c54aa68
 * `MediaLocationStrip`, audit 2026-12-10-4 M5). Android's photo picker already leaves location out on Android 10
 * and later for an app without ACCESS_MEDIA_LOCATION, which K doesn't ask for; this does it on every version and
 * for files from other providers, as iOS does.
 */
object MediaLocationStrip {
    /** A photo ready for a share link. */
    data class Photo(val bytes: ByteArray, val filename: String, val contentType: String)

    /** `ExifInterface.TAG_XMP` (API 29), by its value: before Android 10 ExifInterface doesn't read XMP at all. */
    private const val XMP_TAG = "Xmp"

    /** Every GPS tag ExifInterface knows: each one set to null leaves the GPS directory out of what it writes. */
    private val GPS_TAGS = listOf(
        ExifInterface.TAG_GPS_VERSION_ID, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_SATELLITES,
        ExifInterface.TAG_GPS_STATUS, ExifInterface.TAG_GPS_MEASURE_MODE, ExifInterface.TAG_GPS_DOP,
        ExifInterface.TAG_GPS_SPEED_REF, ExifInterface.TAG_GPS_SPEED, ExifInterface.TAG_GPS_TRACK_REF,
        ExifInterface.TAG_GPS_TRACK, ExifInterface.TAG_GPS_IMG_DIRECTION_REF, ExifInterface.TAG_GPS_IMG_DIRECTION,
        ExifInterface.TAG_GPS_MAP_DATUM, ExifInterface.TAG_GPS_DEST_LATITUDE_REF, ExifInterface.TAG_GPS_DEST_LATITUDE,
        ExifInterface.TAG_GPS_DEST_LONGITUDE_REF, ExifInterface.TAG_GPS_DEST_LONGITUDE, ExifInterface.TAG_GPS_DEST_BEARING_REF,
        ExifInterface.TAG_GPS_DEST_BEARING, ExifInterface.TAG_GPS_DEST_DISTANCE_REF, ExifInterface.TAG_GPS_DEST_DISTANCE,
        ExifInterface.TAG_GPS_PROCESSING_METHOD, ExifInterface.TAG_GPS_AREA_INFORMATION, ExifInterface.TAG_GPS_DATESTAMP,
        ExifInterface.TAG_GPS_DIFFERENTIAL,
    )

    /**
     * The photo without location: its own bytes when it has none; the same file with the GPS tags (and any XMP,
     * which can carry them too) taken out where Android can write its metadata (JPEG; PNG and WebP from Android
     * 11); else a JPEG of it, which carries none. Null when none of that works. Off the main thread.
     */
    fun shareablePhoto(context: Context, bytes: ByteArray, filename: String, contentType: String): Photo? {
        val exif = runCatching { ExifInterface(ByteArrayInputStream(bytes)) }.getOrNull()
            // not a format ExifInterface reads (a GIF): no EXIF location to carry
            ?: return Photo(bytes, filename, contentType)
        if (!hasLocation(exif)) return Photo(bytes, filename, contentType)
        if (canRewrite(contentType)) {
            rewrittenWithoutLocation(context, bytes)?.let { return Photo(it, filename, contentType) }
        }
        val jpeg = jpegOf(bytes, exif) ?: return null
        return Photo(jpeg, filename.substringBeforeLast('.', filename) + ".jpg", "image/jpeg")
    }

    /** Whether ExifInterface can write this type's metadata back. Pure, for the tests. */
    fun canRewrite(contentType: String, sdk: Int = Build.VERSION.SDK_INT): Boolean = when (contentType.lowercase()) {
        "image/jpeg", "image/jpg" -> true
        "image/png", "image/webp" -> sdk >= Build.VERSION_CODES.R
        else -> false
    }

    private fun hasLocation(exif: ExifInterface): Boolean =
        GPS_TAGS.any { exif.getAttribute(it) != null } ||
            exif.getAttribute(XMP_TAG)?.contains("GPS", ignoreCase = true) == true

    /** The same file through ExifInterface's writer with every GPS tag and the XMP left out, checked after. */
    private fun rewrittenWithoutLocation(context: Context, bytes: ByteArray): ByteArray? {
        val file = File.createTempFile("strip", ".img", context.cacheDir)
        return try {
            file.writeBytes(bytes)
            val exif = ExifInterface(file.absolutePath)
            GPS_TAGS.forEach { exif.setAttribute(it, null) }
            exif.setAttribute(XMP_TAG, null)
            exif.saveAttributes()
            val out = file.readBytes()
            val check = ExifInterface(ByteArrayInputStream(out))
            if (hasLocation(check)) null else out
        } catch (e: Exception) {
            null
        } finally {
            file.delete()
        }
    }

    /** A JPEG of the photo, turned the way its EXIF says (BitmapFactory ignores it), at 0.9 as iOS writes it. */
    private fun jpegOf(bytes: ByteArray, exif: ExifInterface): ByteArray? {
        val bitmap = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull() ?: return null
        val matrix = android.graphics.Matrix()
        when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> { matrix.setRotate(180f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(-90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
        }
        val turned = if (matrix.isIdentity) bitmap else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        return try {
            ByteArrayOutputStream().use { out ->
                if (!turned.compress(Bitmap.CompressFormat.JPEG, 90, out)) null else out.toByteArray()
            }
        } finally {
            if (turned !== bitmap) turned.recycle()
            bitmap.recycle()
        }
    }

    /** A video ready for a share link: a temp file the caller deletes, with the name ending and content type it was written as. */
    data class Video(val file: File, val ext: String, val contentType: String)

    /**
     * A copy of the video with no metadata (location included), the streams copied as they are (iOS's passthrough
     * export with no metadata, `shouldOptimizeForNetworkUse`): MediaMuxer writes only the streams and the turn the
     * video is shown at, then the index goes ahead of the media ([Mp4FastStart]). Named as iOS names it
     * ([NextcloudMediaNames.videoTypesFor]): an .mp4 stays .mp4 / video/mp4, anything else goes as .mov /
     * video/quicktime - MOV and MP4 are both ISO-BMFF, written here by MediaMuxer's MPEG-4 writer. Checked after: no
     * location left. Null when it can't be made, and the video then isn't uploaded. Off the main thread.
     *
     * A WebM whose streams the MPEG-4 writer can't take (VP8, Vorbis) is copied as WebM: iPhone can't read a WebM at
     * all, so it has no name for one.
     */
    fun videoWithoutLocation(context: Context, uri: android.net.Uri, contentType: String?): Video? {
        val displayName = runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.takeIf { uri.scheme == "file" }
        val sourceExt = NextcloudMediaNames.videoSourceExt(displayName, contentType)
        val kind = NextcloudMediaNames.videoTypesFor(sourceExt).first()
        remux(context, uri, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4, kind)?.let { muxed ->
            val faststart = File.createTempFile("nc-video-", ".${kind.ext}", context.cacheDir)
            if (Mp4FastStart.rewrite(muxed.file, faststart)) {
                muxed.file.delete()
                return muxed.copy(file = faststart)
            }
            faststart.delete()
            return muxed
        }
        if (sourceExt == "webm" || contentType?.lowercase()?.startsWith("video/webm") == true) {
            return remux(context, uri, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM, NextcloudMediaNames.Kind("webm", "video/webm"))
        }
        return null
    }

    private fun remux(context: Context, uri: android.net.Uri, outputFormat: Int, kind: NextcloudMediaNames.Kind): Video? {
        val out = File.createTempFile("nc-video-", ".${kind.ext}", context.cacheDir)
        val extractor = android.media.MediaExtractor()
        var muxer: android.media.MediaMuxer? = null
        var started = false
        try {
            extractor.setDataSource(context, uri, null)
            val rotation = runCatching {
                android.media.MediaMetadataRetriever().let { r ->
                    try {
                        r.setDataSource(context, uri)
                        r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()
                    } finally {
                        r.release()
                    }
                }
            }.getOrNull() ?: 0
            val mux = android.media.MediaMuxer(out.absolutePath, outputFormat).also { muxer = it }
            val trackMap = HashMap<Int, Int>()
            var bufferSize = 1 shl 20
            for (index in 0 until extractor.trackCount) {
                val trackFormat = extractor.getTrackFormat(index)
                val mime = trackFormat.getString(android.media.MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("video/") && !mime.startsWith("audio/")) continue
                trackMap[index] = mux.addTrack(trackFormat)
                extractor.selectTrack(index)
                if (trackFormat.containsKey(android.media.MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    bufferSize = maxOf(bufferSize, trackFormat.getInteger(android.media.MediaFormat.KEY_MAX_INPUT_SIZE))
                }
            }
            if (trackMap.isEmpty()) return null.also { out.delete() }
            if (rotation != 0) mux.setOrientationHint(rotation)
            mux.start()
            started = true
            var buffer = java.nio.ByteBuffer.allocate(bufferSize)
            val info = android.media.MediaCodec.BufferInfo()
            while (true) {
                val track = extractor.sampleTrackIndex
                if (track < 0) break
                val size = try {
                    extractor.readSampleData(buffer, 0)
                } catch (e: IllegalArgumentException) {
                    // a sample larger than the buffer: a bigger one, and the same sample again
                    if (buffer.capacity() >= 256 shl 20) throw e
                    buffer = java.nio.ByteBuffer.allocate(buffer.capacity() * 2)
                    continue
                }
                if (size < 0) break
                val target = trackMap[track]
                if (target != null) {
                    info.set(0, size, extractor.sampleTime, sampleFlags(extractor.sampleFlags))
                    mux.writeSampleData(target, buffer, info)
                }
                extractor.advance()
            }
            mux.stop()
            started = false
            mux.release()
            muxer = null
            // checked: no location left
            if (hasVideoLocation(out)) return null.also { out.delete() }
            return Video(out, kind.ext, kind.contentType)
        } catch (e: Exception) {
            out.delete()
            return null
        } finally {
            extractor.release()
            muxer?.let { m ->
                if (started) runCatching { m.stop() }
                runCatching { m.release() }
            }
        }
    }

    /** MediaExtractor's sample flags as MediaCodec buffer flags: only a sync frame carries over. */
    private fun sampleFlags(extractorFlags: Int): Int =
        if (extractorFlags and android.media.MediaExtractor.SAMPLE_FLAG_SYNC != 0) android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME else 0

    private fun hasVideoLocation(file: File): Boolean {
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_LOCATION) != null
        } catch (e: Exception) {
            true
        } finally {
            runCatching { retriever.release() }
        }
    }
}
