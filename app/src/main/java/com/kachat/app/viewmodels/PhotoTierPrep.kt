package com.kachat.app.viewmodels

import android.content.Context
import android.net.Uri
import android.util.Log
import com.kachat.app.util.GifPrep
import com.kachat.app.util.ImagePrep
import com.kachat.app.util.PhotoPolicy
import com.kachat.app.util.PhotoTier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A composer's pending on-chain photo compressed for every [PhotoTier], off the main thread, so
 * the quality sheet can show each one's real fee and the send that follows doesn't compress
 * again (iOS 7c5c22e3 `preparePhotoTiers` / `photoTierFees`). Once per photo.
 *
 * An animation's tiers are GIFs ([GifPrep.prepareForTiers], iOS d7c56280), whether it was a GIF,
 * an animated WebP or PNG, or a HEIF sequence: a tier no size of it fits has no entry, and the
 * sheet keeps showing that tier's budget.
 */
class PhotoTierPrep(
    private val scope: CoroutineScope,
    private val context: Context,
    private val forGroup: Boolean,
) {
    private val _fees = MutableStateFlow<Map<PhotoTier, Long>>(emptyMap())
    /** The fee each tier's compressed photo will cost, once known (the sheet shows the budget
     *  until then). */
    val fees: StateFlow<Map<PhotoTier, Long>> = _fees.asStateFlow()

    private val _failedPhoto = MutableStateFlow<Uri?>(null)
    /** The photo that couldn't be made small enough for any quality: its fee pill says so instead of waiting, and
     *  [prepare] tries it again (iOS 1c54aa68, audit 2026-12-10-6 B8). */
    val failedPhoto: StateFlow<Uri?> = _failedPhoto.asStateFlow()

    private var uri: Uri? = null
    private var gif = false
    private var data: Map<PhotoTier, ByteArray> = emptyMap()
    private var job: Job? = null

    /** Starts compressing [photo] for every tier, unless that is already done or running. */
    fun prepare(photo: Uri, gif: Boolean = false) {
        // a failed photo tries again (its quality pill, B8)
        if (uri == photo && this.gif == gif && _failedPhoto.value != photo) return
        job?.cancel()
        _failedPhoto.value = null
        uri = photo
        this.gif = gif
        data = emptyMap()
        _fees.value = emptyMap()
        val budgets = PhotoTier.values().associateWith { it.maxBytes(forGroup) }
        job = scope.launch {
            val results = try {
                withContext(Dispatchers.Default) {
                    if (gif) GifPrep.prepareForTiers(readBytes(photo), budgets.values)
                    else ImagePrep.prepareJpegForTiers(context, photo, budgets.values)
                }
            } catch (e: Exception) {
                Log.w("PhotoTierPrep", "Could not compress the photo for its tiers", e)
                if (uri == photo && this@PhotoTierPrep.gif == gif && e !is kotlinx.coroutines.CancellationException) _failedPhoto.value = photo
                return@launch
            }
            if (uri != photo || this@PhotoTierPrep.gif != gif) return@launch
            val byTier = budgets.mapNotNull { (tier, budget) -> results[budget]?.let { tier to it } }.toMap()
            if (byTier.isEmpty()) {
                _failedPhoto.value = photo
                return@launch
            }
            data = byTier
            _fees.value = byTier.mapValues { PhotoPolicy.estimatedFeeSompi(it.value.size, forGroup) }
        }
    }

    /** [photo] at [tier]: compressed already for the sheet, else now (off the main thread).
     *  A [gif] no size of which fits the tier throws [GifPrep.TooLongException]. */
    suspend fun dataFor(photo: Uri, tier: PhotoTier, gif: Boolean = false): ByteArray {
        if (uri == photo && this.gif == gif) data[tier]?.let { return it }
        if (gif) {
            val budget = tier.maxBytes(forGroup)
            return withContext(Dispatchers.Default) { GifPrep.prepareForTiers(readBytes(photo), listOf(budget))[budget] }
                ?: throw GifPrep.TooLongException()
        }
        return withContext(Dispatchers.Default) { ImagePrep.prepareForTier(context, photo, tier, forGroup).bytes }
    }

    private fun readBytes(photo: Uri): ByteArray =
        context.contentResolver.openInputStream(photo)?.use { it.readBytes() } ?: throw IllegalStateException("Could not read image")

    /** [photo] was sent: nothing of it is kept. One picked meanwhile keeps its own. */
    fun clear(photo: Uri) {
        if (uri == null || uri == photo) clear()
    }

    fun clear() {
        job?.cancel()
        job = null
        uri = null
        gif = false
        data = emptyMap()
        _fees.value = emptyMap()
        _failedPhoto.value = null
    }
}
