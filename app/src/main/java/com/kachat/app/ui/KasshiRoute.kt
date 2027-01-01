package com.kachat.app.ui

import com.kachat.app.services.KaChatSiteWallet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A Kasshi link tapped anywhere in K (a chat, a post, a card) opens Kasshi in K's own browser on that page, asking first
 * which address signs in, so the person's wallet works there (iOS 1c54aa68 `KasshiRoute`, owner 2026-12-10). Never the
 * phone's browser. The shell ([MainShell]) puts Kasshi on screen and takes its X back to the tab the link was tapped on;
 * [com.kachat.app.ui.screens.KasshiSection] takes the page.
 */
object KasshiRoute {
    const val HOME = "https://kasshi.io"

    /** A page waiting longer than this is dropped, so a route that never opened doesn't show up later in Kaspa Hub's own
     *  Kasshi. */
    private const val FRESH_MS = 30_000L

    private data class Pending(val url: String, val at: Long)

    /** The page a link asked for, until the shell takes it. */
    @Volatile private var pending: Pending? = null

    /** The page the shell opened Kasshi on, until Kasshi's section takes it. */
    @Volatile private var start: Pending? = null

    /** The tab the last link was tapped on (null: Kaspa Hub itself). Set by the shell. */
    @Volatile var returnTab: AppTab? = null

    /** The Hub section the last link was tapped in (on Kaspa Hub): Kasshi's X opens it again, not the Hub's page
     *  (iOS audit 2026-12-10-7 Links). Set by the shell. */
    @Volatile var returnSection: AppTab? = null

    private val _opens = MutableStateFlow(0L)
    /** Bumped for every link staged ([open]): the shell puts Kasshi on screen. */
    val opens: StateFlow<Long> = _opens.asStateFlow()

    /** A link for the Kasshi already on screen, numbered so the same link tapped again loads again. */
    data class InPlace(val seq: Long, val url: String)

    private val _inPlace = MutableStateFlow<InPlace?>(null)
    val inPlace: StateFlow<InPlace?> = _inPlace.asStateFlow()

    /**
     * The https page for a link to a site K's wallet bridge serves ([KaChatSiteWallet.isAllowed]: kasshi.io and its
     * subdomains, never "kasshi.io.evil.com"); null for anything else. No user or password, no other port. An http link
     * (what a text detector makes of "kasshi.io/...") goes over https. Pure.
     */
    fun pageUrl(url: String): String? {
        val uri = try { java.net.URI(url.trim()) } catch (e: Exception) { return null }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "https" && scheme != "http") return null
        if (uri.rawUserInfo != null) return null
        val host = uri.host?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        if (!KaChatSiteWallet.isAllowed(host)) return null
        if (uri.port != -1 && uri.port != (if (scheme == "https") 443 else 80)) return null
        return "https://" + host + (uri.rawPath ?: "") +
            (uri.rawQuery?.let { "?$it" } ?: "") + (uri.rawFragment?.let { "#$it" } ?: "")
    }

    /** Stages Kasshi on the link's page; false when it isn't a Kasshi link. */
    fun open(url: String, now: Long = System.currentTimeMillis()): Boolean {
        // a chat-only account has no Kaspa Hub: the site opens in the phone's browser, as any other link (iOS 5.7)
        if (com.kachat.app.services.ChatOnly.isOn) return false
        val page = pageUrl(url) ?: return false
        pending = Pending(page, now)
        _opens.value = _opens.value + 1
        return true
    }

    /** The waiting page, taken (null when there's none, or it's over 30 s old). */
    fun take(now: Long = System.currentTimeMillis()): String? {
        val waiting = pending
        pending = null
        return waiting?.takeIf { now - it.at < FRESH_MS }?.url
    }

    /** The shell opens Kasshi on [page]: its section takes it as it comes up. */
    fun startOn(page: String, now: Long = System.currentTimeMillis()) {
        start = Pending(page, now)
    }

    /** The page Kasshi's section opens on, taken; null for its home page. */
    fun takeStart(now: Long = System.currentTimeMillis()): String? {
        val waiting = start
        start = null
        return waiting?.takeIf { now - it.at < FRESH_MS }?.url
    }

    /** The Kasshi on screen loads [page]. */
    fun loadInOpen(page: String) {
        _inPlace.value = InPlace((_inPlace.value?.seq ?: 0L) + 1, page)
    }

    /** Both on one of Kasshi's hosts the browser keeps to (its host or a subdomain, "www." aside). Pure. */
    fun sameSite(a: String, b: String): Boolean {
        val first = hostOf(a)?.removePrefix("www.") ?: return false
        val second = hostOf(b) ?: return false
        return second == first || second.endsWith(".$first")
    }

    /** K's own sign-in comes first only on kasshi.io itself: another subdomain's own connect raises the usual Connect
     *  sheet (iOS audit 2026-12-10-7 Links). Pure. */
    fun signsInFirst(page: String): Boolean = hostOf(page) in KaChatSiteWallet.SIGN_IN_HOSTS

    private fun hostOf(url: String): String? =
        try { java.net.URI(url).host?.lowercase() } catch (e: Exception) { null }

    /** Log Out or a switch: nothing waits for the next account. */
    fun clearForSignOut() {
        pending = null
        start = null
        returnTab = null
        returnSection = null
    }
}

/**
 * K's root link rules (iOS 1c54aa68 `KaChatLinkRouter.isSafeExternalLink`, `ownSchemes`). Pure.
 */
object KaChatLinkRules {
    /** K's own schemes (KaPost's, KaPay's and KaPlay's since they retired): opened in K, never handed to the phone. */
    val OWN_SCHEMES: Set<String> = setOf("kachat", "kaposts", "kapay", "kachatwallet", "kachatchess", "kachatarcade")

    fun scheme(url: String): String = url.trim().substringBefore(':', missingDelimiterValue = "").lowercase()

    /** One of K's own schemes. `kachat://share` is the share extension's alone, never content's: false for it. */
    fun isOwnLink(url: String): Boolean {
        val scheme = scheme(url)
        if (scheme !in OWN_SCHEMES) return false
        return !(scheme == "kachat" && isShareLink(url))
    }

    /** `kachat://share...`: refused from content. */
    fun isShareLink(url: String): Boolean {
        val trimmed = url.trim()
        if (scheme(trimmed) != "kachat") return false
        val host = trimmed.substringAfter(':').trimStart('/').takeWhile { it !in "/?#" }
        return host.equals("share", ignoreCase = true)
    }

    /** What may leave K for the phone: a web link naming no user, and email. Every other scheme (a profile's `tel:` or
     *  `intent:` link) stays inert. */
    fun isSafeExternalLink(url: String): Boolean = when (scheme(url)) {
        "http", "https" -> com.kachat.app.ui.screens.KaChatLink.namesNoUser(url)
        "mailto" -> true
        else -> false
    }
}
