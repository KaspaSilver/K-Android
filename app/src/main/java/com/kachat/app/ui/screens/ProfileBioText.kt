package com.kachat.app.ui.screens

import androidx.compose.foundation.text.ClickableText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.ui.KaChatLinkRules
import com.kachat.app.ui.KasshiRoute
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.UrlMatch

/**
 * A profile's bio, always whole, as on X: no More, no Show less, no sheet (iOS 0cfb9cd4 `ProfileBioText`, owner
 * 2026-12-25). Its links open when tapped, whoever's profile it is. Profile's, other people's and User Info's.
 */
@Composable
internal fun ProfileBioText(bio: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val text = remember(bio) { profileBioAnnotated(bio) }
    ClickableText(
        text = text,
        // iOS .subheadline
        style = TextStyle(color = LocalAppColors.current.textPrimary, fontSize = 15.sp, lineHeight = 20.sp),
        modifier = modifier,
        onClick = { offset ->
            text.getStringAnnotations(BIO_LINK_TAG, offset, offset).firstOrNull()?.let { link ->
                openBioLink(context, uriHandler, link.item)
            }
        },
    )
}

private const val BIO_LINK_TAG = "bio-link"

private fun profileBioAnnotated(bio: String): AnnotatedString = buildAnnotatedString {
    append(bio)
    for (link in profileBioLinks(bio)) {
        val end = link.range.last + 1
        addStyle(SpanStyle(color = KaspaTeal, textDecoration = TextDecoration.Underline), link.range.first, end)
        addStringAnnotation(BIO_LINK_TAG, link.uri, link.range.first, end)
    }
}

/**
 * Detected links in post text, the set iOS's NSDataDetector finds: http(s) URLs, www. hosts,
 * bare domains with a common top-level domain ("kaspa.org", optionally with a path), and email
 * addresses. A bare domain must not follow an @ (that is a mention, "@alice.kas") or sit inside
 * another word, hence the lookbehind.
 */
internal val POST_URL_REGEX = Regex(
    """(?i)(?:https?://|www\.)\S+""" +
        """|(?<![@\w.])[a-z0-9-]+(?:\.[a-z0-9-]+)*\.(?:com|org|net|io|fyi|xyz|app|dev|me|co|info|ai|network|finance|exchange|to|gg|tv|us|uk|de|fr|ru|cn|jp|in|eu|ch|nl|se|no|es|it|ca|au|link|site|online|tech|club|pro|money|cash|space|world|news|blog|wiki|shop|store|social|chat|zone|one|id|lol|is|be|at|pl|cz|br|mx|ar|kr|tw|hk|sg|nz|za|ie|fi|dk|pt|gr|tr|ua|il|ae|sa|edu|gov|mil|int|biz|name|mobi|tel|asia|cat|jobs|travel|xxx)\b(?:/\S*)?""" +
        """|[\w.+-]+@[a-z0-9-]+(?:\.[a-z0-9-]+)+""",
)

/** The tappable form of a detected link: scheme added to bare hosts, mailto: to emails. */
internal fun normalizedLinkUrl(raw: String): String = when {
    raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true) -> raw
    raw.contains('@') && !raw.contains('/') -> "mailto:$raw"
    else -> "https://$raw"
}

private const val OWN_SCHEMES = """(?i)(?:kachat|kaposts|kapay|kachatwallet)://"""
private val OWN_SCHEME_REGEX = Regex(OWN_SCHEMES)

/** K's own links and what a post's text links ([POST_URL_REGEX]). */
private val BIO_LINK_REGEX = Regex(OWN_SCHEMES + """\S+|""" + POST_URL_REGEX.pattern)

/** A bio's links, only those K would open: no other app's scheme looks like a link. Pure, for tests. */
internal fun profileBioLinks(bio: String): List<UrlMatch> = BIO_LINK_REGEX.findAll(bio).mapNotNull { match ->
    val raw = match.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}', '"', '\'')
    if (raw.isEmpty()) return@mapNotNull null
    val uri = if (OWN_SCHEME_REGEX.matchesAt(raw, 0)) raw else normalizedLinkUrl(raw)
    if (KaChatLink.parse(uri) == null && !KaChatLinkRules.isSafeExternalLink(uri)) return@mapNotNull null
    UrlMatch(match.range.first until match.range.first + raw.length, uri)
}.toList()

/** The bio is anyone's: its links go through K's rules, which keep K's own in K and open only the web and email outside it
 *  (iOS `KaChatLinkRouter.openAnywhere`). Not left to the shell's handler: a profile over Posts is a window of its own,
 *  which has the phone's plain one. */
private fun openBioLink(context: android.content.Context, uriHandler: androidx.compose.ui.platform.UriHandler, url: String) {
    val own = KaChatLink.parse(url)
    when {
        own != null -> openKaChatLink(context, own)
        KasshiRoute.open(url) -> {}
        KaChatLinkRules.isSafeExternalLink(url) -> try {
            uriHandler.openUri(url)
        } catch (e: Exception) {
            android.widget.Toast.makeText(context, context.getString(R.string.no_app_to_open_link), android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}
