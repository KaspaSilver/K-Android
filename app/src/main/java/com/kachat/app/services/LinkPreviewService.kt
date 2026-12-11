package com.kachat.app.services

import android.content.Context
import coil.ImageLoader
import coil.imageLoader
import kotlinx.coroutines.Dispatchers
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
    val nextcloudShareRevoked: Boolean = false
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
     * address is refused, as if it didn't resolve. Android only. The person's own Nextcloud may be
     * there ([ownNextcloudHost]).
     */
    private object PublicOnlyDns : okhttp3.Dns {
        override fun lookup(hostname: String): List<java.net.InetAddress> {
            if (isOwnNextcloud(hostname)) return okhttp3.Dns.SYSTEM.lookup(hostname)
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

    /** The connected Nextcloud's host, set by [NextcloudService]; null with none. A link to the
     *  person's own network is never opened by itself, but for their own Nextcloud there (iOS
     *  345a03c3, audit 2026-12-03 L8). */
    @Volatile
    var ownNextcloudHost: () -> String? = { null }

    private fun isOwnNextcloud(host: String): Boolean = ownNextcloudHost()?.equals(host, ignoreCase = true) == true

    /**
     * Whether a request may go to [host] at all: OkHttp never asks [PublicOnlyDns] about an IP
     * literal, so one on a local network is refused here, whatever named it (a page's picture, a
     * profile's; audit 2026-12-03 L8). Names are left to the DNS.
     */
    internal fun mayConnectTo(host: String): Boolean {
        if (!isIpLiteral(host) || isOwnNextcloud(host)) return true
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
            .components { add(PixelCapDecoderFactory()) }
            .build()
            .also { previewLoader = it }
    }

    /** [previewImageLoader] with the original file's higher cap, for the full-screen photo viewer. */
    fun fullImageLoader(context: Context): ImageLoader = fullLoader ?: synchronized(this) {
        fullLoader ?: context.applicationContext.imageLoader.newBuilder()
            // downloadClient: the public-only DNS and the redirect rules are already on it
            .okHttpClient(downloadClient.newBuilder().addInterceptor(CappedBodyInterceptor(MAX_FULL_IMAGE_BYTES)).build())
            .components { add(PixelCapDecoderFactory()) }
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
                throw IOException("Response is larger than $limit bytes")
            }
            val capped = object : ForwardingSource(body.source()) {
                private var total = 0L
                override fun read(sink: Buffer, byteCount: Long): Long {
                    val read = super.read(sink, byteCount)
                    if (read > 0) {
                        total += read
                        if (total > limit) throw IOException("Response is larger than $limit bytes")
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

    /** iOS `seedNextcloudPreview`: a share link's card from what is known of the file - its kind ("image", "video",
     *  "audio", "pdf", "file"), name and size - with the share's own preview and download addresses. */
    fun seedNextcloudShare(url: String, kind: String, title: String, byteSize: Long) {
        val endpoints = nextcloudShareEndpoints(url) ?: return
        val host = url.toHttpUrlOrNull()?.host
        seed(
            LinkPreviewData(
                url = url,
                title = title,
                description = null,
                imageUrl = endpoints.previewUrl,
                siteName = if (host != null) "Nextcloud · $host" else "Nextcloud",
                nextcloudMedia = kind,
                mediaDownloadUrl = endpoints.downloadUrl,
                mediaByteSize = byteSize,
            )
        )
    }

    suspend fun fetchPreview(url: String): LinkPreviewData? {
        // a gift's link opens it: never fetched or kept here, one K can't read included (iOS bbb15042)
        if (com.kachat.app.ui.screens.KaChatLink.isGiftAddress(url)) return null
        // A KaPost link is cached apart from the same link in a chat, since it's fetched under
        // stricter rules (iOS `cacheKey(for:)`).
        val key = if (KaPostLinkPreviewPolicy.isMarkedForPreview(url)) "kapost|$url" else url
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

        val (fetched, transient) = withContext(Dispatchers.IO) {
            lastFetchTransient.set(false)
            val parsed = fetchAndParse(url)
            parsed to (lastFetchTransient.get() == true)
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
            cacheStoredAt[key] = System.currentTimeMillis()
        }
        return result
    }

    private fun fetchAndParse(url: String): LinkPreviewData? {
        val scheme = url.substringBefore("://", missingDelimiterValue = "").lowercase()
        if (scheme != "http" && scheme != "https") return null
        // never an IP address, localhost or a local name: no fetch into the reader's own network (L1),
        // but for their own Nextcloud there (iOS 345a03c3, audit 2026-12-03 L8)
        if (!isPublicHostUrl(url) && !(hostOf(url)?.let { isOwnNextcloud(it) } ?: false)) return null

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
        val (title, description) = when {
            first == "p" -> "Instagram post" to "Open in Instagram to see the post."
            first == "reel" || first == "reels" -> "Instagram reel" to "Open in Instagram to watch the reel."
            first == "stories" -> "Instagram story" to "Open in Instagram to see the story."
            first != null && first !in setOf("explore", "accounts", "direct") ->
                "@${parts.first()} on Instagram" to "Open in Instagram to see the profile."
            else -> "Instagram" to "Open in Instagram."
        }
        return LinkPreviewData(
            url = url,
            title = scraped?.title?.takeIf { it != "Instagram" } ?: title,
            description = scraped?.description ?: description,
            imageUrl = null,
            siteName = "Instagram",
        )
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

    private fun String.decodeHtmlEntities(): String {
        return this
            .replace("&amp;", "&")
            .replace("&#38;", "&")
            .replace("&#x26;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
    }
}
