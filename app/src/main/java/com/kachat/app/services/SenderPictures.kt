package com.kachat.app.services

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.util.Base64
import android.util.Log
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.VectorPath
import com.kachat.app.models.KaChatBot
import com.kachat.app.services.database.KaChatDatabase
import com.kachat.app.services.kachatnames.KachatNamesRegistry
import com.kachat.app.services.kachatnames.KachatSocialImageResolver
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.SafeBitmapDecode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Who a message's notification is from: their picture and name (owner, 2026-12-03; iOS bbb15042
 * `MessageNotification`, `SenderPictureSync`). Only 1:1 messages and payments, groups and public
 * chats ask here: nothing for Posts, the wallet, usernames or Message Requests.
 *
 * The iPhone's notification extension is another process, so K there keeps small copies of these
 * pictures per account. On Android a push runs in K's own process, so the pictures are read where
 * the avatars' own are kept, also when the push is what started K: the photo you gave them (a
 * folder per account), the avatar they set (the profile pictures' disk cache), the one carried in
 * the chat backup (their contact row, per account). There is no copy to go stale or to outlive a
 * deleted account (audit 2026-12-04 M14, L22). Nothing is looked up or downloaded.
 */
@Singleton
class SenderPictures @Inject constructor(
    @ApplicationContext private val context: Context,
    private val walletManager: WalletManager,
    // Lazy: each of these reaches NotificationHelper, which uses this.
    private val database: dagger.Lazy<KaChatDatabase>,
    private val addressBook: dagger.Lazy<AddressBookManager>,
    private val registry: dagger.Lazy<KachatNamesRegistry>,
    private val socialImages: dagger.Lazy<KachatSocialImageResolver>,
) {
    /** [address]'s round picture, as the app shows it: K's person glyph for someone without one,
     *  a bot's symbol for a bot. Never fails, and never holds a banner back for long. */
    suspend fun picture(address: String): Bitmap = withContext(Dispatchers.IO) {
        val found = try {
            withTimeoutOrNull(FIND_BUDGET_MS) { find(address) }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            // OutOfMemoryError included: the glyph then
            Log.w(TAG, "could not read a sender's picture: ${t.javaClass.simpleName}")
            null
        }
        found?.let { runCatching { round(it) }.getOrNull() } ?: symbol(Icons.Filled.Person, PERSON_GLYPH)
    }

    /** What K calls [address] without asking anyone: the name you gave them (chat or Contacts),
     *  else the .kachat name K has seen (iOS `knownName(of:)`). Null when it knows none. */
    suspend fun knownName(address: String): String? {
        // a bot goes by its own name, whatever the list says (iOS 7e0a520b `botName(of:)`)
        KaChatBot.name(address)?.let { return it }
        val wallet = walletManager.getActiveAccount()?.address
        val alias = wallet?.let {
            try {
                database.get().contactDao().getContact(address, it)?.alias?.trim()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
        return alias?.takeIf { it.isNotEmpty() }
            ?: AddressBookManager.nameFor(address)?.takeIf { it.isNotBlank() }
            ?: KnownKachatNames.name(context, address)
    }

    /** [knownName], else [given] (how the push named them), else the short address. */
    suspend fun name(address: String, given: String? = null): String =
        knownName(address) ?: given?.trim()?.takeIf { it.isNotEmpty() } ?: KaspaAddress.shortDisplay(address)

    /** The order [com.kachat.app.ui.screens.ContactAvatar] shows them in. */
    private suspend fun find(address: String): Bitmap? {
        val wallet = walletManager.getActiveAccount()?.address ?: return null
        addressBook.get().photoForNotification(wallet, address)?.let { return it }
        KaChatBot.bot(address)?.let { return symbol(it.icon, BOT_GLYPH) }
        val avatar = registry.get().identityOnThisPhone(address)?.profile?.avatar
        socialImages.get().cached(avatar)?.avatar?.let { url -> downloaded(url)?.let { return it } }
        val backup = database.get().contactDao().getContact(address, wallet)?.backupPhotoBase64
        if (backup.isNullOrBlank()) return null
        return SafeBitmapDecode.decode(Base64.decode(backup, Base64.DEFAULT), DECODE_SIDE)
    }

    /** The picture at [url] as the profile pictures' store has it, or null. No request. */
    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    private fun downloaded(url: String): Bitmap? {
        val disk = LinkPreviewService.profileImageLoader(context).diskCache ?: return null
        val bytes = disk.openSnapshot(url)?.use { snapshot ->
            snapshot.data.toFile().takeIf { it.length() in 1..MAX_FILE_BYTES }?.readBytes()
        } ?: return null
        return SafeBitmapDecode.decode(bytes, DECODE_SIDE)
    }

    companion object {
        private const val TAG = "SenderPictures"

        /** A large icon's 64 dp on a 3x screen. */
        internal const val SIDE = 192
        private const val DECODE_SIDE = 512
        private const val MAX_FILE_BYTES = 10_000_000L
        private const val FIND_BUDGET_MS = 2_000L

        /** The app's circles (iOS `SenderPictures.symbol`): Kaspa's teal on its dark green. Opaque,
         *  so it reads on a light and a dark shade alike. */
        private const val GLYPH_COLOR = 0xFF70C7BA.toInt()
        private const val CIRCLE_COLOR = 0xFF1C2E2B.toInt()
        /** How much of the circle the glyph takes, as the avatars draw them. */
        private const val PERSON_GLYPH = 0.5f
        private const val BOT_GLYPH = 0.48f

        /** How a [width] x [height] picture fills a [side]-pixel square, centred: the scale, and
         *  where its left and top go. Pure. */
        internal fun fill(width: Int, height: Int, side: Int): Triple<Float, Float, Float> {
            val w = width.coerceAtLeast(1)
            val h = height.coerceAtLeast(1)
            val scale = maxOf(side.toFloat() / w, side.toFloat() / h)
            return Triple(scale, (side - w * scale) / 2f, (side - h * scale) / 2f)
        }

        /** [source] cut to a circle: a large icon is shown as it is given. */
        internal fun round(source: Bitmap): Bitmap {
            val safe = if (source.config == Bitmap.Config.HARDWARE) source.copy(Bitmap.Config.ARGB_8888, false) else source
            val (scale, left, top) = fill(safe.width, safe.height, SIDE)
            val out = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                shader = BitmapShader(safe, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                    setLocalMatrix(Matrix().apply {
                        setScale(scale, scale)
                        postTranslate(left, top)
                    })
                }
            }
            Canvas(out).drawCircle(SIDE / 2f, SIDE / 2f, SIDE / 2f, paint)
            return out
        }

        /** [icon] on the app's circle, [part] of it wide. */
        internal fun symbol(icon: ImageVector, part: Float): Bitmap {
            val out = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.color = CIRCLE_COLOR
            canvas.drawCircle(SIDE / 2f, SIDE / 2f, SIDE / 2f, paint)
            paint.color = GLYPH_COLOR
            val scale = SIDE * part / maxOf(icon.viewportWidth, icon.viewportHeight)
            canvas.translate((SIDE - icon.viewportWidth * scale) / 2f, (SIDE - icon.viewportHeight * scale) / 2f)
            canvas.scale(scale, scale)
            // Material's icons are filled paths, straight under the root
            for (node in icon.root) {
                if (node is VectorPath) canvas.drawPath(PathParser().addPathNodes(node.pathData).toPath().asAndroidPath(), paint)
            }
            return out
        }
    }
}
