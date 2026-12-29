package com.kachat.app.services

import android.content.Context
import coil.ImageLoader
import coil.imageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Open Graph metadata scraped from a message link, for rendering a rich preview card. */
data class LinkPreviewData(
    val url: String,
    val title: String?,
    val description: String?,
    val imageUrl: String?,
    val siteName: String?,
    /** Set only for Nextcloud public-share links: "image"/"video"/"audio"/"pdf"/"file" (generic
     *  fallback — a valid share ALWAYS gets a kind, never null). Tells the card this link is a
     *  directly shareable file and which kind, so tapping opens the in-app viewer / system player
     *  instead of the browser. Mirrors iOS's `LinkPreviewData.nextcloudMedia`. */
    val nextcloudMedia: String? = null,
    /** The share's raw-file `/download` URL (streams via range requests) — the viewer's source. */
    val mediaDownloadUrl: String? = null,
    /** The shared file's Content-Length from the HEAD probe — the attachment card's size caption. */
    val mediaByteSize: Long? = null,
    /** The Nextcloud server answered that this public share no longer exists (404/410), so the
     *  sender revoked it or it expired. The card renders a neutral "no longer shared" tile and,
     *  crucially, stops showing the share URL - a link nobody can open is just the sender's
     *  server address sitting in the transcript. Only ever set on a definite answer FROM the
     *  server; a network failure leaves this false and the card simply renders nothing.
     *  Mirrors iOS's `LinkPreviewData.nextcloudShareRevoked`. */
    val nextcloudShareRevoked: Boolean = false,
    /** Width over height of a picture that has to be seen whole (X's picture of a post), never cropped to the card
     *  (iOS 5f571d4d `imageAspect`). */
    val imageAspect: Float? = null,
)

/**
 * Fetches Open Graph preview metadata for links sent in chat messages (private, group, and
 * broadcast rooms alike). Each recipient's own device does this fetch when the message
 * renders, rather than the sender embedding preview data in the encrypted message payload, so
 * link previews never bloat the on-chain/indexer payload.
 *
 * Plain object, not Hilt-injected - [com.kachat.app.ui.screens.MessageBubble] and
 * `GroupMessageBubble` are presentational composables with no ViewModel threaded through, so this
 * mirrors the existing no-DI utility pattern [com.kachat.app.util.TextLinkify] already uses,
 * rather than changing those composables' signatures. Owns its own short-timeout client, separate
 * from [com.kachat.app.di.AppModule]'s REST-API client - arbitrary user-supplied URLs need
 * tighter timeouts than trusted API hosts.
 */
object LinkPreviewService {
    private const val FETCH_TIMEOUT_SECONDS = 8L
    private const val MAX_BODY_BYTES = 1_000_000L
    /** A preview image is useless cut short, so past this it fails instead (iOS maxImageBytes). */
    private const val MAX_IMAGE_BYTES = 5_000_000L
    /** The Nextcloud full-quality viewer deliberately fetches the original (iOS fullImageMaxBytes). */
    private const val MAX_FULL_IMAGE_BYTES = 50_000_000L
    /** The most a profile picture or banner downloads: past this it's not one (iOS 4f8e14bb). */
    private const val MAX_PROFILE_IMAGE_BYTES = 10_000_000L
    private const val CACHE_LIMIT = 2_048
    private const val CACHE_TTL_MS = 24L * 60 * 60 * 1000

    /** A room or feed full of links asked for all of them at once: at most this many pages and pictures are read at a
     *  time, the rest wait their turn (iOS 03fbc59c `takeTurn`, audit 2026-12-26). */
    private const val MOST_AT_ONCE = 6
    private val turns = Semaphore(MOST_AT_ONCE)

    private val client = OkHttpClient.Builder()
        .connectTimeout(FETCH_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(FETCH_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(FETCH_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .withRedirectRules()
        .dns(PublicOnlyDns)
        .build()

    /**
     * A preview fetch never reaches into the reader's own network (security audit L1): a public
     * name that resolves to a loopback, link-local, private (site-local) or IPv6 unique-local
     * address is refused, as if it didn't resolve. Android only.
     */
    private object PublicOnlyDns : okhttp3.Dns {
        override fun lookup(hostname: String): List<java.net.InetAddress> {
            // every answer public, or none is used: a name that points anywhere into the person's
            // own network is refused whole, as the iPhone's `allResolvedAddressesArePublic` does
            // (iOS f5def5c8)
            val answers = okhttp3.Dns.SYSTEM.lookup(hostname)
            if (answers.isEmpty() || !answers.all { isPublicAddress(it) }) {
                throw PrivateHostException("$hostname has no public address")
            }
            return answers
        }
    }

    /** A name that points into the person's own network: refused for good, never a passing failure. */
    private class PrivateHostException(message: String) : java.net.UnknownHostException(message)

    /** Set by the scrape on its own thread: the fetch failed for a reason that passes (no connection, a timeout, a 408,
     *  429 or 5xx answer), so it's tried again in a minute, not cached as "no preview" for a day (iOS 1c54aa68, audit
     *  2026-12-10-5 L6). */
    private val lastFetchTransient = ThreadLocal<Boolean>()
    /** Links whose last fetch failed that way, with when. */
    private val transientFailureAt = LinkedHashMap<String, Long>()
    private const val TRANSIENT_RETRY_MS = 60_000L
    private const val TRANSIENT_LIMIT = 200

    /** Whether a failed fetch is worth trying again in a minute: offline or a timeout, never a private name (iOS
     *  1c54aa68). Pure. */
    internal fun isTransientFailure(error: Throwable?, status: Int?): Boolean = when {
        status != null -> status == 408 || status == 429 || status >= 500
        error is PrivateHostException -> false
        else -> error is java.io.IOException
    }

    /** Not loopback, link-local, private (site-local), IPv6 unique-local, any-local or multicast. */
    internal fun isPublicAddress(address: java.net.InetAddress): Boolean {
        if (address.isLoopbackAddress || address.isLinkLocalAddress || address.isSiteLocalAddress ||
            address.isAnyLocalAddress || address.isMulticastAddress
        ) return false
        return isPublicIp(address.address)
    }

    /** Audit 2026-12-05 L5: the raw-bytes rule behind [isPublicAddress], also refusing carrier-NAT
     *  (100.64/10, Tailscale and phone VPNs), benchmarking (198.18/15), the IETF block (192.0.0/24,
     *  iOS f5def5c8), 0/8 and 240/4, and IPv6
     *  ::, ::1, fc00::/7, fe80::/10, fec0::/10, multicast, plus any IPv4 range above inside an
     *  IPv4-mapped, IPv4-compatible or NAT64 (64:ff9b::/96) address. */
    internal fun isPublicIp(bytes: ByteArray): Boolean {
        fun u(i: Int) = bytes[i].toInt() and 0xff
        if (bytes.size == 4) {
            val a = u(0); val b = u(1)
            return !(a == 0 || a == 10 || a == 127 || a >= 224 ||
                (a == 100 && b in 64..127) || (a == 169 && b == 254) || (a == 172 && b in 16..31) ||
                (a == 192 && b == 168) || (a == 192 && b == 0 && u(2) == 0) || (a == 198 && (b == 18 || b == 19)))
        }
        if (bytes.size != 16) return false
        // ::/96 (unspecified, loopback and the deprecated IPv4-compatible form): never public (iOS f5def5c8)
        if ((0 until 12).all { u(it) == 0 }) return false
        val first10Zero = (0 until 10).all { u(it) == 0 }
        // ::ffff:a.b.c.d (mapped), ::a.b.c.d (compatible; also :: and ::1), 64:ff9b::a.b.c.d (NAT64)
        val embedsV4 = (first10Zero && u(10) == 0xff && u(11) == 0xff) ||
            (first10Zero && u(10) == 0 && u(11) == 0) ||
            (u(0) == 0x00 && u(1) == 0x64 && u(2) == 0xff && u(3) == 0x9b && (4 until 12).all { u(it) == 0 })
        // :: and ::1 embed 0.0.0.0 / 0.0.0.1, refused as 0/8
        if (embedsV4) return isPublicIp(bytes.copyOfRange(12, 16))
        if ((u(0) and 0xfe) == 0xfc) return false // fc00::/7 unique-local
        if (u(0) == 0xfe && (u(1) and 0xc0) == 0x80) return false // fe80::/10 link-local
        if (u(0) == 0xfe && (u(1) and 0xc0) == 0xc0) return false // fec0::/10 site-local
        if (u(0) == 0xff) return false // multicast
        return true
    }

    /**
     * Whether [url]'s host is a public name (security audit L1, the rule [isAllowedRedirect]
     * applies to a redirect elsewhere): not localhost, a `.local` name, a bare single-label name
     * or an IP literal. A preview's first fetch goes only there.
     */
    fun isPublicHostUrl(url: String): Boolean = hostOf(url)?.let { isPublicHost(it) } ?: false

    /** Not a machine on the person's own network: a link, or the picture a page names, can come from
     *  anyone (iOS 345a03c3 `isPublicHost`). [host] is lowercase, an IPv6 literal without brackets. */
    internal fun isPublicHost(host: String): Boolean {
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || !host.contains('.')) return false
        return !isIpLiteral(host)
    }

    /** IP literals: IPv6 carries colons, IPv4 is digits and dots only. */
    private fun isIpLiteral(host: String): Boolean = host.contains(':') || host.all { it.isDigit() || it == '.' }

    /**
     * Whether a request may go to [host] at all: OkHttp never asks [PublicOnlyDns] about an IP
     * literal, so one on a local network is refused here, whatever named it (a page's picture, a
     * profile's; audit 2026-12-03 L8). Names are left to the DNS.
     */
    internal fun mayConnectTo(host: String): Boolean {
        if (!isIpLiteral(host)) return true
        // a literal is parsed, never looked up
        return runCatching { isPublicAddress(java.net.InetAddress.getByName(host)) }.getOrDefault(false)
    }

    /** A picture on another host than its page's: a public one only (iOS 345a03c3, audit 2026-12-03 L8). */
    internal fun allowsPicture(imageUrl: String, pageUrl: String): Boolean {
        val imageHost = imageUrl.toHttpUrlOrNull()?.host ?: return false
        return imageHost == pageUrl.toHttpUrlOrNull()?.host || isPublicHost(imageHost)
    }

    // `null` value = "fetched, but no preview data found" - still worth caching so a bad/plain
    // link isn't refetched on every scroll. Bounded FIFO eviction, not LRU - simplicity over
    // optimality for a cosmetic, cheap-to-refetch-on-relaunch cache.
    private val cache = LinkedHashMap<String, LinkPreviewData?>()
    /** When each entry was stored: past [CACHE_TTL_MS] it is dropped and refetched - a link whose
     *  page changed (or whose preview image URL was a short-lived signed one) would otherwise
     *  stay stale for the whole process lifetime (iOS cacheTTL). */
    private val cacheStoredAt = HashMap<String, Long>()
    private val cacheLock = Any()

    private val youTubeHosts = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "youtu.be")

    /** A real desktop-browser User-Agent. A self-identifying bot UA (the old value) makes sites
     *  like Instagram serve a login/consent wall whose HTML has a title but no post-specific
     *  `og:image`; a browser UA gets the real page. Shared with the image loader (see
     *  [com.kachat.app.ui.screens.LinkPreviewCard]) so image CDNs (cdninstagram/fbcdn) that reject
     *  non-browser requests don't 403. Mirrors iOS's `LinkPreviewService.browserUserAgent`. */
    const val BROWSER_USER_AGENT =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.4 Safari/605.1.15"

    /** Meta's own link-scraper User-Agent. Instagram/Facebook serve full Open Graph tags -
     *  including `og:image` - to this crawler, whereas a browser UA increasingly gets a login wall
     *  with no post image. Used for the scrape on Meta hosts. Mirrors iOS's
     *  `facebookExternalHitUserAgent`. */
    const val FACEBOOK_EXTERNAL_HIT_UA =
        "facebookexternalhit/1.1 (+http://www.facebook.com/externalhit_uatext.php)"

    /** Hosts that gate `og:image` behind Meta's crawler UA (a plain/bot UA gets a login wall). */
    private val metaScrapeHosts = setOf(
        "instagram.com", "www.instagram.com", "m.instagram.com",
        "facebook.com", "www.facebook.com", "m.facebook.com", "fb.watch"
    )

    /** `https://host/s/TOKEN` (or `/index.php/s/TOKEN`, token 10+ url-safe chars). */
    private val nextcloudSharePathRegex = Regex("""^(/index\.php)?/s/([A-Za-z0-9_-]{10,})/?$""")

    /** What a Nextcloud server answers for a public share that was deleted, expired, or had its
     *  link removed. */
    private val SHARE_GONE_STATUSES = setOf(404, 410)

    data class NextcloudShareEndpoints(val downloadUrl: String, val previewUrl: String)

    /** A Nextcloud public share's raw-file `/download` and thumbnail `/preview` endpoints
     *  (query/fragment stripped); null for any other URL. */
    fun nextcloudShareEndpoints(url: String): NextcloudShareEndpoints? {
        val httpUrl = url.toHttpUrlOrNull() ?: return null
        val match = nextcloudSharePathRegex.find(httpUrl.encodedPath) ?: return null
        val prefix = if (match.groupValues[1].isNotEmpty()) "/index.php" else ""
        val base = httpUrl.newBuilder()
            .encodedPath("$prefix/s/${match.groupValues[2]}")
            .query(null)
            .fragment(null)
            .build()
            .toString()
        return NextcloudShareEndpoints(downloadUrl = "$base/download", previewUrl = "$base/preview")
    }

    /**
     * Coil loaders that stop reading an image past its cap (iOS 4f8e14bb `fetchCapped`): the link
     * comes from whoever sent the message, and its server decides how much would come down
     * otherwise. Built from the app's loader, so the memory and disk caches are the same ones.
     */
    @Volatile private var previewLoader: ImageLoader? = null
    @Volatile private var fullLoader: ImageLoader? = null
    @Volatile private var profileLoader: ImageLoader? = null

    fun previewImageLoader(context: Context): ImageLoader = previewLoader ?: synchronized(this) {
        previewLoader ?: context.applicationContext.imageLoader.newBuilder()
            .okHttpClient(client.newBuilder().addInterceptor(CappedBodyInterceptor(MAX_IMAGE_BYTES)).build())
            .components {
                add(PixelCapDecoderFactory())
                add(TakesTurnsFetcherFactory("preview"))
            }
            .build()
            .also { previewLoader = it }
    }

    /** [previewImageLoader] with the original file's higher cap, for the full-screen photo viewer. */
    fun fullImageLoader(context: Context): ImageLoader = fullLoader ?: synchronized(this) {
        fullLoader ?: context.applicationContext.imageLoader.newBuilder()
            // downloadClient: the public-only DNS and the redirect rules are already on it
            .okHttpClient(downloadClient.newBuilder().addInterceptor(CappedBodyInterceptor(MAX_FULL_IMAGE_BYTES)).build())
            .components {
                add(PixelCapDecoderFactory())
                add(TakesTurnsFetcherFactory("full"))
            }
            .build()
            .also { fullLoader = it }
    }

    /**
     * [previewImageLoader] for profile pictures and banners. The URL is whatever the profile's
     * owner set, so the size is theirs too (iOS 4f8e14bb). Shares the app's memory cache; the
     * pictures have their own disk store, and the copy there always shows at once whatever the
     * host's cache headers say ([ProfileImageStore], iOS `KNSProfileImageCache`): a stale header
     * made every avatar wait for the network after a relaunch.
     */
    fun profileImageLoader(context: Context): ImageLoader = profileLoader ?: synchronized(this) {
        ProfileImageStore.init(context)
        profileLoader ?: context.applicationContext.imageLoader.newBuilder()
            .okHttpClient(profileHttpClient())
            .diskCache {
                coil.disk.DiskCache.Builder()
                    .directory(ProfileImageStore.imagesDirectory(context))
                    .maxSizeBytes(ProfileImageStore.MAX_DISK_BYTES)
                    .build()
            }
            .respectCacheHeaders(false)
            .components { add(PixelCapDecoderFactory()) }
            .build()
            .also { profileLoader = it }
    }

    @Volatile private var profileClient: OkHttpClient? = null

    /** The profile pictures' client: each download records what the host said about it
     *  ([ProfileImageStore.ValidatorRecorder]), then the redirect rules and the size cap. */
    fun profileHttpClient(): OkHttpClient = profileClient ?: synchronized(this) {
        // downloadClient carries the public-only DNS and the redirect rules
        profileClient ?: ProfileImageStore.withRecorder(downloadClient.newBuilder())
            .addInterceptor(CappedBodyInterceptor(MAX_PROFILE_IMAGE_BYTES))
            .build()
            .also { profileClient = it }
    }

    /** One site: the same host, or one a subdomain of the other (www.x.com and x.com, cdn.x.com
     *  and x.com). iOS d7c56280 `isSameSite`. */
    fun isSameSite(a: String?, b: String?): Boolean {
        val ha = a?.let { hostOf(it) } ?: return false
        val hb = b?.let { hostOf(it) } ?: return false
        return ha == hb || ha.endsWith(".$hb") || hb.endsWith(".$ha")
    }

    /**
     * Where a preview fetch may be redirected (iOS d7c56280 `isAllowedRedirect`): back to the same
     * host (an http-only server moving a path), or to an https URL on a public name. Never to
     * plain http elsewhere, an IP address or a local name, so a link can't bounce the reader's
     * phone onto another server in the clear or into their own network.
     */
    fun isAllowedRedirect(from: String?, to: String): Boolean {
        val host = hostOf(to) ?: return false
        val scheme = to.substringBefore("://", missingDelimiterValue = "").lowercase()
        val oldHost = from?.let { hostOf(it) }
        if (oldHost != null && oldHost == host && (scheme == "https" || scheme == "http")) return true
        return scheme == "https" && isPublicHost(host)
    }

    /** The lowercased host of [url], brackets of an IPv6 literal removed; null when it has none. */
    private fun hostOf(url: String): String? =
        runCatching { java.net.URI(url).host }.getOrNull()
            ?.lowercase()?.removePrefix("[")?.removeSuffix("]")?.takeIf { it.isNotEmpty() }

    /** A stricter redirect rule for one request, on top of [isAllowedRedirect]: a KaPost card's
     *  page and image fetches carry one ([KaPostLinkPreviewPolicy.allowsRedirect] /
     *  [KaPostLinkPreviewPolicy.allowsImage]), as a request tag so Coil passes it through too. */
    class RedirectGate(val allows: (String) -> Boolean)

    /**
     * The URL a player may be given for a shared video, after a tap (iOS 75f61141 `mediaURLSafeForPlayer`, audit 2026-12-20 M7):
     * one ranged read through this client, whose redirects stay on public names, then the URL they ended at. The system's player
     * follows redirects itself, so a shared link could reach the phone's own network. Null when any of that fails.
     */
    suspend fun mediaUrlSafeForPlayer(url: String): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url(url).header("Range", "bytes=0-0").build()
            turns.withPermit {
                client.newCall(request).execute().use { response -> if (response.isSuccessful) response.request.url.toString() else null }
            }
        }.getOrNull()
    }

    /** Redirects followed only where [isAllowedRedirect] says, by [RedirectRulesInterceptor]
     *  rather than OkHttp's own follow-up. */
    private fun OkHttpClient.Builder.withRedirectRules(): OkHttpClient.Builder =
        followRedirects(false).followSslRedirects(false).addInterceptor(RedirectRulesInterceptor())

    /**
     * Follows a redirect only where [isAllowedRedirect] says; refused, the call ends with the 3xx,
     * which no caller takes as a preview. The Referer is dropped when the redirect leaves the
     * referring site (iOS d7c56280 `CappedResponseReader`'s redirect delegate).
     */
    private class RedirectRulesInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            var request = chain.request()
            if (!mayConnectTo(request.url.host)) throw IOException("${request.url.host} is on a local network")
            var response = chain.proceed(request)
            repeat(MAX_REDIRECTS) {
                if (response.code !in REDIRECT_CODES) return response
                val next = response.header("Location")?.let { request.url.resolve(it) } ?: return response
                if (!isAllowedRedirect(request.url.toString(), next.toString())) return response
                // Audit 2026-12-05 L5: every hop's host too (a name is then held to PublicOnlyDns)
                if (!mayConnectTo(next.host)) return response
                // A KaPost card's fetch: every hop also held to its allow-list (iOS redirectPolicy).
                request.tag(RedirectGate::class.java)?.let { gate -> if (!gate.allows(next.toString())) return response }
                val builder = request.newBuilder().url(next)
                // 303 always, and 301/302 for anything but GET or HEAD, go on as a GET (OkHttp's
                // own rule); 307/308 keep the method and body.
                if (response.code == 303 || (response.code in 301..302 && request.method != "GET" && request.method != "HEAD")) {
                    builder.method("GET", null)
                }
                request.header("Referer")?.let { referer ->
                    if (!isSameSite(next.toString(), referer)) builder.removeHeader("Referer")
                }
                request = builder.build()
                response.close()
                response = chain.proceed(request)
            }
            return response
        }

        private companion object {
            val REDIRECT_CODES = setOf(300, 301, 302, 303, 307, 308)
            const val MAX_REDIRECTS = 20
        }
    }

    /**
     * Refuses a picture past [MAX_SOURCE_PIXELS], or one whose size can't be read, before it is
     * decoded (iOS 5b7c772c `ImageDownsampler`): a 48 MP camera photo is about the largest real
     * one. Null, passing it to Coil's own decoder, for everything else.
     */
    private class PixelCapDecoderFactory : coil.decode.Decoder.Factory {
        override fun create(
            result: coil.fetch.SourceResult,
            options: coil.request.Options,
            imageLoader: ImageLoader,
        ): coil.decode.Decoder? {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            runCatching {
                android.graphics.BitmapFactory.decodeStream(result.source.source().peek().inputStream(), null, bounds)
            }
            val width = bounds.outWidth
            val height = bounds.outHeight
            if (width > 0 && height > 0 && width.toDouble() * height.toDouble() <= MAX_SOURCE_PIXELS) return null
            return object : coil.decode.Decoder {
                override suspend fun decode(): coil.decode.DecodeResult = throw IOException("Image size ${width}x$height refused")
            }
        }
    }

    /** The server answered, but not with a picture K may use: too large. */
    internal class PictureRefusedException(message: String) : IOException(message)

    /** Pictures a server refused, with when: not asked for again for a few minutes, every time their card is scrolled
     *  past (iOS 03fbc59c `imageFailedAt`, audit 2026-12-26). A phone with no signal asks again at once. */
    internal class RefusedPictures(private val now: () -> Long = System::currentTimeMillis) {
        private val refusedAt = HashMap<String, Long>()

        fun isWaiting(key: String): Boolean = synchronized(refusedAt) {
            val at = refusedAt[key] ?: return false
            if (now() - at < WAIT_MS) return true
            refusedAt.remove(key)
            false
        }

        fun note(key: String) = synchronized(refusedAt) {
            if (refusedAt.size > LIMIT) refusedAt.clear()
            refusedAt[key] = now()
        }

        companion object {
            const val WAIT_MS = 180_000L
            private const val LIMIT = 500

            /** A server's own refusal (an answer without the picture, or one too large), never a dropped connection. */
            fun isRefusal(error: Throwable): Boolean =
                error is coil.network.HttpException || error is PictureRefusedException
        }
    }

    private val refusedPictures = RefusedPictures()

    /** One picture under one loader's cap, and under a post card's stricter rules or not. */
    private fun pictureKey(url: String, loader: String, gated: Boolean): String = "$loader|$gated|$url"

    /**
     * Coil's own web fetcher, read in turn with every other preview ([turns]) and not asked again for one a server
     * refused ([refusedPictures]). A picture already in memory never comes here.
     */
    private class TakesTurnsFetcherFactory(private val loader: String) : coil.fetch.Fetcher.Factory<android.net.Uri> {
        override fun create(data: android.net.Uri, options: coil.request.Options, imageLoader: ImageLoader): coil.fetch.Fetcher? {
            val scheme = data.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return null
            val own = imageLoader.components.fetcherFactories.indexOfFirst { it.first === this }
            if (own < 0) return null
            val fetcher = imageLoader.components.newFetcher(data, options, imageLoader, own + 1)?.first ?: return null
            val key = pictureKey(data.toString(), loader, options.tags.tag(RedirectGate::class.java) != null)
            return object : coil.fetch.Fetcher {
                override suspend fun fetch(): coil.fetch.FetchResult? {
                    if (refusedPictures.isWaiting(key)) throw IOException("refused a moment ago")
                    try {
                        return turns.withPermit { fetcher.fetch() }
                    } catch (e: Exception) {
                        if (RefusedPictures.isRefusal(e)) refusedPictures.note(key)
                        throw e
                    }
                }
            }
        }
    }

    /** Past this the source isn't a real picture (iOS 5b7c772c `maxSourcePixels`, matching chat
     *  photos). */
    private const val MAX_SOURCE_PIXELS = 50_000_000.0

    /** Fails a response whose body passes [limit], at the declared Content-Length when there is
     *  one, or as the bytes arrive, so it never all lands in memory first. */
    private class CappedBodyInterceptor(private val limit: Long) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val response = chain.proceed(chain.request())
            val body = response.body ?: return response
            if (body.contentLength() > limit) {
                response.close()
                throw PictureRefusedException("Response is larger than $limit bytes")
            }
            val capped = object : ForwardingSource(body.source()) {
                private var total = 0L
                override fun read(sink: Buffer, byteCount: Long): Long {
                    val read = super.read(sink, byteCount)
                    if (read > 0) {
                        total += read
                        if (total > limit) throw PictureRefusedException("Response is larger than $limit bytes")
                    }
                    return read
                }
            }.buffer()
            return response.newBuilder().body(capped.asResponseBody(body.contentType(), body.contentLength())).build()
        }
    }

    /** What the sender just uploaded, stored as its preview without asking the server: the sender's own bubble shows the
     *  media card at once (iOS `LinkPreviewService.seed`, used by `seedNextcloudPreview`). */
    fun seed(data: LinkPreviewData) {
        synchronized(cacheLock) {
            cache.remove(data.url)
            if (cache.size >= CACHE_LIMIT) cache.keys.firstOrNull()?.let { oldest ->
                cache.remove(oldest)
                cacheStoredAt.remove(oldest)
            }
            cache[data.url] = data
            cacheStoredAt[data.url] = System.currentTimeMillis()
            transientFailureAt.remove(data.url)
        }
    }

    /** What [cachedPreview] knows of a link: its preview, or null [data] for a link that has none. */
    class Known(val data: LinkPreviewData?)

    /** The answer already here for [url], for a card's first frame, a link waiting for a tap included (iOS
     *  `cachedResultIfKnown`); null when it has to be asked for. */
    fun cachedPreview(url: String): Known? = synchronized(cacheLock) {
        val key = cacheKey(url)
        if (!cache.containsKey(key) || System.currentTimeMillis() - (cacheStoredAt[key] ?: 0L) >= CACHE_TTL_MS) null
        else Known(cache[key])
    }

    /** A KaPost link is cached apart from the same link in a chat, since it's fetched under stricter rules (iOS
     *  `cacheKey(for:)`). */
    private fun cacheKey(url: String): String = if (KaPostLinkPreviewPolicy.isMarkedForPreview(url)) "kapost|$url" else url

    /** When [data] counts as stored: a post on X without its picture is asked for again in ten minutes, not tomorrow
     *  (iOS 03fbc59c, audit 2026-12-26). Pure. */
    internal fun storedAt(data: LinkPreviewData?, url: String, now: Long): Long {
        val pictureMissing = data != null && data.imageUrl == null && data.siteName == X_SITE_NAME &&
            url.toHttpUrlOrNull()?.encodedPath?.contains("/status") == true
        return if (pictureMissing) now + X_PICTURE_RETRY_MS - CACHE_TTL_MS else now
    }

    suspend fun fetchPreview(url: String): LinkPreviewData? {
        // a gift's link opens it: never fetched or kept here, one K can't read included (iOS bbb15042)
        if (com.kachat.app.ui.screens.KaChatLink.isGiftAddress(url)) return null
        val key = cacheKey(url)
        synchronized(cacheLock) {
            if (cache.containsKey(key)) {
                val storedAt = cacheStoredAt[key] ?: 0L
                if (System.currentTimeMillis() - storedAt < CACHE_TTL_MS) return cache[key]
                // Expired: drop it and fall through to a fresh fetch, which re-stores it at the
                // back of the FIFO like any new entry.
                cache.remove(key)
                cacheStoredAt.remove(key)
            }
            // a passing failure is held off for a minute, never a day (iOS 1c54aa68, audit 2026-12-10-5 L6)
            transientFailureAt[key]?.let { failedAt ->
                if (System.currentTimeMillis() - failedAt < TRANSIENT_RETRY_MS) return null
            }
        }

        val (fetched, transient) = turns.withPermit {
            withContext(Dispatchers.IO) {
                lastFetchTransient.set(false)
                val parsed = fetchAndParse(url)
                parsed to (lastFetchTransient.get() == true)
            }
        }
        // offline, a timeout, a 429 or 5xx: tried again in a minute, not cached as "no preview" for a day
        if (fetched == null && transient) {
            synchronized(cacheLock) {
                transientFailureAt.remove(key)
                transientFailureAt[key] = System.currentTimeMillis()
                while (transientFailureAt.size > TRANSIENT_LIMIT) transientFailureAt.remove(transientFailureAt.keys.first())
            }
            return null
        }
        synchronized(cacheLock) { transientFailureAt.remove(key) }
        val result = fetched?.let { data ->
            // A KaPost card's image only from the site or its image servers; anything else draws
            // the card without it (iOS `KaPostLinkPreviewPolicy.allowsImage`).
            val image = data.imageUrl
            if (key != url && image != null && !KaPostLinkPreviewPolicy.allowsImage(image, url)) data.copy(imageUrl = null) else data
        }

        synchronized(cacheLock) {
            if (!cache.containsKey(key) && cache.size >= CACHE_LIMIT) {
                val oldestKey = cache.keys.firstOrNull()
                if (oldestKey != null) {
                    cache.remove(oldestKey)
                    cacheStoredAt.remove(oldestKey)
                }
            }
            cache[key] = result
            cacheStoredAt[key] = storedAt(result, url, System.currentTimeMillis())
        }
        return result
    }

    private fun fetchAndParse(url: String): LinkPreviewData? {
        val scheme = url.substringBefore("://", missingDelimiterValue = "").lowercase()
        if (scheme != "http" && scheme != "https") return null
        // never an IP address, localhost or a local name: no fetch into the reader's own network (L1)
        if (!isPublicHostUrl(url)) return null

        // A KaPost card: the page must be on the allow-list, and so must every redirect (iOS).
        val kaPostLink = KaPostLinkPreviewPolicy.isMarkedForPreview(url)
        if (kaPostLink && !KaPostLinkPreviewPolicy.allowsPage(url)) return null
        val redirectGate = if (kaPostLink) RedirectGate(KaPostLinkPreviewPolicy::allowsRedirect) else null

        // Nextcloud public shares are media files, not pages — no Open Graph to scrape. Type
        // comes from a HEAD on the raw-file endpoint instead (see fetchNextcloudPreview).
        if (!kaPostLink) nextcloudShareEndpoints(url)?.let { return fetchNextcloudPreview(url, it) }

        // YouTube serves a cookie-consent-wall page (no Open Graph tags at all) to plain scraper
        // requests instead of the real video page, so the generic scrape below never finds
        // anything for a youtube.com/youtu.be link. YouTube's own oEmbed endpoint is built
        // exactly for this (no consent wall, no API key needed).
        val host = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull()
        if (host != null && host in youTubeHosts) {
            fetchYouTubeOEmbed(url, redirectGate)?.let { return it }
            // Fall through to the generic scrape only if oEmbed itself failed (e.g. a
            // private/deleted video) - unlikely to succeed either, but no harm trying.
        }

        // X's own page says nothing but "X" to anyone not signed in, so the card was a small box reading "X" (iOS
        // 5f571d4d, owner 2026-12-25).
        xLink(url)?.let { return fetchXPreview(url, it, kaPostLink) }

        // Instagram/Facebook serve a login wall (title/description but no post `og:image`) to a
        // plain/bot UA; Meta's crawler UA gets the full Open Graph tags. Everything else gets a
        // real browser UA (some CDNs 403 a self-identifying bot).
        val scrapeUserAgent = if (host != null && host in metaScrapeHosts) FACEBOOK_EXTERNAL_HIT_UA else BROWSER_USER_AGENT
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", scrapeUserAgent)
                .apply { if (redirectGate != null) tag(RedirectGate::class.java, redirectGate) }
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    // only a timeout, rate limit or server error is tried again in a minute; a page that's gone or
                    // refused (404, 410, 403...) is "no preview" for the usual time (iOS 1c54aa68)
                    if (isTransientFailure(null, response.code)) lastFetchTransient.set(true)
                    return if (host != null && host.contains("instagram")) instagramFallback(url, null) else null
                }
                val source = response.body?.source() ?: return null

                val buffer = Buffer()
                while (buffer.size < MAX_BODY_BYTES) {
                    val read = source.read(buffer, MAX_BODY_BYTES - buffer.size)
                    if (read == -1L) break
                }
                val html = buffer.readString(Charsets.UTF_8)
                val parsed = parseHtml(html, url)
                if (host != null && host.contains("instagram")) instagramFallback(url, parsed) else parsed
            }
        } catch (e: Exception) {
            // offline or a timeout: tried again in a minute (iOS 1c54aa68)
            if (isTransientFailure(e, null)) lastFetchTransient.set(true)
            if (host != null && host.contains("instagram")) instagramFallback(url, null) else null
        }
    }

    /**
     * Instagram stopped serving Open Graph data - title, description and above all `og:image` -
     * to anyone not logged in, whatever the User-Agent (iOS checked 2026-09-22 with a browser UA,
     * Meta's own crawler UA and Twitterbot: every post, reel and profile comes back as a bare
     * "Instagram" shell, and the oEmbed endpoint now needs a Meta API token). So an Instagram
     * link cannot show the post's picture. Rather than an empty image box, the card names what
     * the link is from the URL itself: the account, and whether it is a post, a reel, a story or
     * a profile. A scrape that did find an image is used as it is. Mirrors iOS 2010124.
     */
    private fun instagramFallback(url: String, scraped: LinkPreviewData?): LinkPreviewData {
        if (scraped?.imageUrl != null) return scraped
        val parts = runCatching { java.net.URI(url).path.orEmpty() }.getOrDefault("")
            .split('/').filter { it.isNotEmpty() }
        val first = parts.firstOrNull()?.lowercase()
        // in the app's language (iOS 3404f8b7)
        val title = when {
            first == "p" -> com.kachat.app.util.tr(com.kachat.app.R.string.s561_ig_post)
            first == "reel" || first == "reels" -> com.kachat.app.util.tr(com.kachat.app.R.string.s561_ig_reel)
            first == "stories" -> com.kachat.app.util.tr(com.kachat.app.R.string.s561_ig_story)
            first != null && first !in setOf("explore", "accounts", "direct") ->
                com.kachat.app.util.tr(com.kachat.app.R.string.s561_ig_on, "@${parts.first()}")
            else -> "Instagram"
        }
        return LinkPreviewData(
            url = url,
            title = scraped?.title?.takeIf { it != "Instagram" } ?: title,
            description = scraped?.description ?: com.kachat.app.util.tr(com.kachat.app.R.string.s561_ig_open),
            imageUrl = null,
            siteName = "Instagram",
        )
    }

    // MARK: - X (iOS 5f571d4d `fetchXPreview`)

    private val xHosts = setOf("x.com", "www.x.com", "mobile.x.com", "twitter.com", "www.twitter.com", "mobile.twitter.com")
    private val xReservedNames = setOf(
        "i", "home", "explore", "search", "hashtag", "intent", "share", "settings",
        "messages", "notifications", "jobs", "tos", "privacy", "login", "signup",
    )
    private const val X_SITE_NAME = "x.com"
    private const val X_PICTURE_RETRY_MS = 600_000L
    private const val MAX_OEMBED_BYTES = 200_000L
    /** X makes every post's picture this shape. */
    private const val X_PICTURE_ASPECT = 1200f / 630f

    /** What a link on X says by itself: whose it is, and the post's number when it's a post's. */
    internal data class XLink(val handle: String?, val postId: String?) {
        val title: String get() = handle?.let { "@$it on X" } ?: "X"
    }

    /** What X's oEmbed says of a post: who wrote it and its embed code. */
    internal data class XPost(val authorName: String?, val authorHandle: String?, val html: String?)

    /** [url] read as a link on X, or null when it isn't one. Pure. */
    internal fun xLink(url: String): XLink? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        if (parsed.host !in xHosts) return null
        val parts = parsed.pathSegments.filter { it.isNotEmpty() }
        val handle = parts.firstOrNull()?.takeIf { name ->
            name.length <= 15 && name.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' } &&
                name.lowercase() !in xReservedNames
        }
        val marker = parts.indexOfFirst { it == "status" || it == "statuses" }
        val id = if (marker < 0) null else parts.getOrNull(marker + 1)
        return XLink(handle, id?.takeIf { it.length <= 20 && it.all { digit -> digit in '0'..'9' } })
    }

    /** Only the post's number and author are asked for, never what else the link carries (`?s=20&t=...`). Pure. */
    internal fun xOEmbedUrl(handle: String?, postId: String): String =
        okhttp3.HttpUrl.Builder().scheme("https").host("publish.x.com").addPathSegment("oembed")
            .addQueryParameter("url", "https://x.com/${handle ?: "i"}/status/$postId")
            .addQueryParameter("omit_script", "1")
            .addQueryParameter("dnt", "true")
            .build().toString()

    /** Where that request may be redirected: https, on X alone. Pure. */
    internal fun isOnX(url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        return parsed.isHttps && listOf("x.com", "twitter.com").any { parsed.host == it || parsed.host.endsWith(".$it") }
    }

    /** The oEmbed answer, or null when it isn't one. Pure (Gson, so it runs in unit tests). */
    internal fun parseXPost(json: String): XPost? = runCatching {
        val root = com.google.gson.JsonParser.parseString(json).asJsonObject
        fun text(name: String): String? = root.get(name)?.takeIf { !it.isJsonNull }?.asString?.takeIf { it.isNotEmpty() }
        XPost(
            authorName = text("author_name"),
            authorHandle = text("author_url")?.toHttpUrlOrNull()?.pathSegments?.lastOrNull { it.isNotEmpty() },
            html = text("html"),
        )
    }.getOrNull()

    /** The words of a post in X's embed code: what its first paragraph holds, without the tags. Pure. */
    internal fun xPostText(html: String): String? {
        val start = html.indexOf("<p")
        if (start < 0) return null
        val open = html.indexOf('>', start + 2)
        if (open < 0) return null
        val end = html.indexOf("</p>", open + 1)
        if (end < 0) return null
        val text = StringBuilder()
        var inTag = false
        for (character in html.substring(open + 1, end).replace("<br>", "\n")) {
            when {
                character == '<' -> inTag = true
                character == '>' -> inTag = false
                !inTag -> text.append(character)
            }
        }
        // a photo's own short link says nothing here
        return text.toString().decodeHtmlEntities().split(" ")
            .filterNot { it.startsWith("pic.twitter.com/") || it.startsWith("pic.x.com/") }
            .joinToString(" ").trim().takeIf { it.isNotEmpty() }
    }

    /** A post's card: the picture has the words on it already; without it, the card says them. Pure. */
    internal fun xPostPreview(url: String, link: XLink, post: XPost, picture: String?): LinkPreviewData {
        val author = post.authorHandle ?: link.handle
        return LinkPreviewData(
            url = url,
            title = if (post.authorName != null && author != null) "${post.authorName} (@$author)" else post.authorName ?: link.title,
            description = if (picture != null) null else post.html?.let { xPostText(it) },
            imageUrl = picture,
            siteName = X_SITE_NAME,
            imageAspect = if (picture != null) X_PICTURE_ASPECT else null,
        )
    }

    /**
     * A post on X: who wrote it and what it says, from X's own open oEmbed endpoint, with the picture X makes of every
     * post for previews (its author, words and photo). Any other X link, or a post X doesn't show, is named from the link
     * itself.
     */
    private fun fetchXPreview(url: String, link: XLink, kaPostLink: Boolean): LinkPreviewData? {
        val named = LinkPreviewData(url = url, title = link.title, description = null, imageUrl = null, siteName = X_SITE_NAME)
        val id = link.postId ?: return named
        val post = try {
            val request = Request.Builder()
                .url(xOEmbedUrl(link.handle, id))
                .header("User-Agent", BROWSER_USER_AGENT)
                .tag(RedirectGate::class.java, RedirectGate { isOnX(it) })
                .build()
            client.newCall(request).execute().use { response ->
                if (isTransientFailure(null, response.code)) {
                    lastFetchTransient.set(true)
                    return null
                }
                if (!response.isSuccessful) return named
                val body = response.body ?: return named
                val source = body.source()
                // one byte past the cap is enough to know
                if (source.request(MAX_OEMBED_BYTES + 1)) throw IOException("oEmbed answer too large")
                parseXPost(source.readUtf8()) ?: return named
            }
        } catch (e: Exception) {
            // offline or a timeout: tried again in a minute, never "no preview" for a day
            lastFetchTransient.set(true)
            return null
        }
        val picture = "https://jf.x.com/images/post/$id.png"
        return xPostPreview(url, link, post, picture.takeIf { serverHasPicture(it, url, kaPostLink) })
    }

    /** Whether [picture] is there and within the cap: its answer's head is enough, the card reads the rest itself. Held to
     *  the same rules, and the same wait once refused, as the card's own read. */
    private fun serverHasPicture(picture: String, page: String, kaPostLink: Boolean): Boolean {
        val key = pictureKey(picture, "preview", kaPostLink)
        if (refusedPictures.isWaiting(key)) return false
        return try {
            val request = Request.Builder()
                .url(picture)
                .header("User-Agent", BROWSER_USER_AGENT)
                .apply {
                    if (isSameSite(picture, page)) header("Referer", page)
                    if (kaPostLink) tag(RedirectGate::class.java, RedirectGate { KaPostLinkPreviewPolicy.allowsImage(it, page) })
                }
                .build()
            client.newCall(request).execute().use { response ->
                val there = response.isSuccessful && (response.body?.contentLength() ?: 0L) <= MAX_IMAGE_BYTES
                if (!there) refusedPictures.note(key)
                there
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun fetchYouTubeOEmbed(url: String, redirectGate: RedirectGate? = null): LinkPreviewData? {
        val oEmbedUrl = "https://www.youtube.com/oembed".toHttpUrlOrNull()
            ?.newBuilder()
            ?.addQueryParameter("url", url)
            ?.addQueryParameter("format", "json")
            ?.build() ?: return null

        return try {
            val request = Request.Builder()
                .url(oEmbedUrl)
                .header("User-Agent", "Mozilla/5.0 (compatible; KaChatLinkPreview/1.0)")
                .apply { if (redirectGate != null) tag(RedirectGate::class.java, redirectGate) }
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                val json = JSONObject(body)
                val title = json.optString("title").takeIf { it.isNotEmpty() }
                // https only: a file:, data: or plain http: image never loads (iOS d7c56280)
                val thumbnailUrl = json.optString("thumbnail_url").takeIf { it.isNotEmpty() && isHttps(it) }
                if (title == null && thumbnailUrl == null) return null

                LinkPreviewData(
                    url = url,
                    title = title,
                    description = null,
                    imageUrl = thumbnailUrl,
                    siteName = "YouTube"
                )
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * The share link itself carries no file type, so HEAD the `/download` URL and branch on
     * `Content-Type`. Non-media shares return null, which renders as a plain link. The card's
     * poster is the share's `/preview` thumbnail; the full-quality fetch/stream only happens
     * when the user taps the card.
     */
    private fun fetchNextcloudPreview(url: String, endpoints: NextcloudShareEndpoints): LinkPreviewData? {
        return try {
            val request = Request.Builder().url(endpoints.downloadUrl).head().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    // A status the SERVER returned saying the share is gone, as opposed to a
                    // request that never got an answer - only the former justifies hiding the
                    // link. Anything else (403 password prompt, 5xx, a proxy error) leaves the
                    // link intact and the card simply does not render.
                    if (response.code in SHARE_GONE_STATUSES) {
                        return LinkPreviewData(
                            url = url,
                            title = null,
                            description = null,
                            imageUrl = null,
                            siteName = null,
                            nextcloudShareRevoked = true
                        )
                    }
                    return null
                }
                val contentType = (response.header("Content-Type") ?: "").lowercase()
                // Every valid share gets a kind — "file" is the generic fallback for docs,
                // archives, and anything else, so a share never renders as a bare link.
                val kind = when {
                    contentType.startsWith("image/") -> "image"
                    contentType.startsWith("video/") -> "video"
                    contentType.startsWith("audio/") -> "audio"
                    contentType.contains("pdf") -> "pdf"
                    else -> "file"
                }
                val filename = filenameFromContentDisposition(response.header("Content-Disposition"))
                val fallbackTitle = when (kind) {
                    "image" -> "Photo"
                    "video" -> "Video"
                    "audio" -> "Audio"
                    "pdf" -> "PDF"
                    else -> "File"
                }
                val host = runCatching { java.net.URI(url).host }.getOrNull()
                LinkPreviewData(
                    url = url,
                    title = filename ?: fallbackTitle,
                    description = null,
                    imageUrl = endpoints.previewUrl,
                    siteName = if (host != null) "Nextcloud · $host" else "Nextcloud",
                    nextcloudMedia = kind,
                    mediaDownloadUrl = endpoints.downloadUrl,
                    mediaByteSize = response.header("Content-Length")?.toLongOrNull()
                )
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Downloads a (public) share file to app-private cache for local rendering — the in-app PDF
     * viewer's source. Its own client without [FETCH_TIMEOUT_SECONDS]'s overall call cap: a
     * multi-MB document on a home server's uplink legitimately takes longer than a page scrape.
     * Null on any failure or if the file exceeds [maxBytes].
     */
    suspend fun downloadToCacheFile(
        context: android.content.Context,
        url: String,
        maxBytes: Long = 50_000_000L
    ): java.io.File? = withContext(Dispatchers.IO) {
        var temp: java.io.File? = null
        try {
            val dir = java.io.File(context.cacheDir, "nextcloud_previews").apply { mkdirs() }
            val file = java.io.File(dir, cacheFileName(url))
            // Only ever renamed into place whole, so one that is there is complete: opened again
            // without a second download (and kept fresh for the stale-file sweep).
            if (file.isFile && file.length() in 1..maxBytes) {
                file.setLastModified(System.currentTimeMillis())
                return@withContext file
            }
            val request = Request.Builder().url(url).build()
            downloadClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val body = response.body ?: return@withContext null
                if (body.contentLength() > maxBytes) return@withContext null
                // Written to a file of its own, so two viewers of one share (or a download cut
                // off) never leave a half file under the real name.
                val part = java.io.File.createTempFile("share-", ".part", dir).also { temp = it }
                // Counted as it comes: Content-Length can be absent, or lie.
                var total = 0L
                val withinLimit = part.outputStream().use { out ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            total += read
                            if (total > maxBytes) break
                            out.write(buffer, 0, read)
                        }
                    }
                    total <= maxBytes
                }
                if (!withinLimit || total == 0L) return@withContext null
                if (part.renameTo(file)) {
                    temp = null
                    file
                } else if (file.isFile && file.length() > 0) {
                    // another download of the same share got there first
                    file
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            null
        } finally {
            temp?.delete()
        }
    }

    /** The cache file for a share [url]: its SHA-256, so two URLs never share a file the way two
     *  equal `hashCode()`s did. */
    internal fun cacheFileName(url: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
        return "share-" + digest.joinToString("") { "%02x".format(it) } + ".bin"
    }

    /** [client]'s rules - redirects only where [isAllowedRedirect] says, and never into the
     *  reader's own network ([PublicOnlyDns]) - with a longer read timeout for whole files. */
    private val downloadClient = OkHttpClient.Builder()
        .connectTimeout(FETCH_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .withRedirectRules()
        .dns(PublicOnlyDns)
        .build()

    /** Pulls the shared file's name out of `Content-Disposition: attachment; filename="x.jpg"`
     *  (or the RFC 5987 `filename*=UTF-8''x.jpg` form) for the card title. */
    private fun filenameFromContentDisposition(header: String?): String? {
        if (header == null) return null
        Regex("""filename\*=UTF-8''([^;]+)""").find(header)?.let { match ->
            val raw = match.groupValues[1].trim()
            return runCatching { android.net.Uri.decode(raw) }.getOrDefault(raw).takeIf { it.isNotEmpty() }
        }
        Regex("""filename="([^"]+)"""").find(header)?.let { match ->
            return match.groupValues[1].takeIf { it.isNotEmpty() }
        }
        return null
    }

    internal fun parseHtml(html: String, url: String): LinkPreviewData? {
        val page = LinkPreviewPageHead(html)
        val title = page.meta["og:title"] ?: page.title
        val description = page.meta["og:description"] ?: page.meta["description"]
        // Entities decoded BEFORE the URL is used: an HTML attribute writes `&` as `&amp;`, and a
        // signed CDN link (Instagram's cdninstagram `...&oh=...&oe=...`) left as `&amp;oh=` loses
        // its signature - the CDN answers 403 and the card falls back to text only (iOS c97e78f:
        // raw 403, decoded 200).
        val imageUrl = page.meta["og:image"]?.let { resolveUrl(it.decodeHtmlEntities(), url) }
            // https only: a file:, data: or plain http: image never loads (iOS d7c56280)
            ?.takeIf { isHttps(it) && allowsPicture(it, url) }
        val siteName = page.meta["og:site_name"] ?: runCatching { java.net.URI(url).host }.getOrNull()

        if (title == null && description == null && imageUrl == null) return null

        return LinkPreviewData(
            url = url,
            title = title?.decodeHtmlEntities(),
            description = description?.decodeHtmlEntities(),
            imageUrl = imageUrl,
            siteName = siteName
        )
    }

    private fun isHttps(url: String): Boolean =
        url.substringBefore("://", missingDelimiterValue = "").equals("https", ignoreCase = true)

    private fun resolveUrl(raw: String, base: String): String {
        return try {
            java.net.URI(base).resolve(raw).toString()
        } catch (e: Exception) {
            raw
        }
    }

    private fun String.decodeHtmlEntities(): String = decodeEntities(this)

    private val namedEntities = mapOf(
        "amp" to "&", "quot" to "\"", "apos" to "'", "lt" to "<", "gt" to ">", "nbsp" to " ",
        "ndash" to "\u2013", "mdash" to "\u2014", "lsquo" to "\u2018", "rsquo" to "\u2019",
        "ldquo" to "\u201C", "rdquo" to "\u201D", "hellip" to "\u2026",
    )

    /** A page's character references as the characters they stand for, each read once (iOS 3404f8b7): every number, and the
     *  names pages use. What isn't one stays as it was. Pure. */
    internal fun decodeEntities(text: String): String {
        if ('&' !in text) return text
        val out = StringBuilder(text.length)
        var at = 0
        while (at < text.length) {
            val c = text[at]
            val end = if (c == '&') text.indexOf(';', at + 1).takeIf { it in (at + 2)..(at + 12) } else null
            val decoded = end?.let { entity(text.substring(at + 1, it)) }
            if (end == null || decoded == null) {
                out.append(c)
                at++
            } else {
                out.append(decoded)
                at = end + 1
            }
        }
        return out.toString()
    }

    private fun entity(name: String): String? {
        if (!name.startsWith("#")) return namedEntities[name]
        val isHex = name.startsWith("#x") || name.startsWith("#X")
        val digits = name.drop(if (isHex) 2 else 1)
        if (digits.isEmpty() || !digits.all { it in '0'..'9' || (isHex && it.lowercaseChar() in 'a'..'f') }) return null
        val code = digits.toIntOrNull(if (isHex) 16 else 10) ?: return null
        if (code < 32 || code > 0x10FFFF || code in 0xD800..0xDFFF) return null
        return String(Character.toChars(code))
    }
}
