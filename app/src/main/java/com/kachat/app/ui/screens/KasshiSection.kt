package com.kachat.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.kachat.app.R
import com.kachat.app.ui.KasshiRoute

/**
 * Kasshi in K's browser (iOS 1c54aa68 `KasshiSection`): its home page, or the page a Kasshi link tapped in K asked for
 * ([KasshiRoute], owner 2026-12-10). A link while it's open loads there, signed in as it is; another of Kasshi's hosts
 * opens it fresh. Opened from a link, its X (and Back) go back to where the link was tapped ([onCloseFromLink]), not
 * Kaspa Hub's page ([onClose]). K's own sign-in comes first only on kasshi.io itself.
 */
@Composable
fun KasshiSection(onClose: () -> Unit, onCloseFromLink: () -> Unit) {
    val opening = remember { KasshiRoute.takeStart() }
    /** The page the browser opened on (its site): a link loads in place only on that site. */
    var startUrl by remember { mutableStateOf(opening ?: KasshiRoute.HOME) }
    var fromLink by remember { mutableStateOf(opening != null) }
    /** Links loaded in place, numbered; those before this section came up aren't for it. */
    val seenBefore = remember { KasshiRoute.inPlace.value?.seq ?: 0L }
    var load by remember { mutableStateOf<KasshiRoute.InPlace?>(null) }
    LaunchedEffect(Unit) {
        KasshiRoute.inPlace.collect { next ->
            if (next == null || next.seq <= seenBefore || next == load) return@collect
            fromLink = true
            if (KasshiRoute.sameSite(startUrl, next.url)) {
                load = next
            } else {
                // another of Kasshi's hosts: a fresh browser there
                load = null
                startUrl = next.url
            }
        }
    }
    val close = { if (fromLink) onCloseFromLink() else onClose() }
    // the system Back as the X, after the page's own (a sheet over it)
    BackHandler(enabled = fromLink) { close() }
    // a Hub section with its tab bar hidden (iOS 896e8194), not a page iOS presents: the starter tips may come over it
    com.kachat.app.ui.screens.CoverDock(asSection = true)
    InAppBrowserScreen(
        url = startUrl,
        title = stringResource(R.string.kasshi),
        // It asks first which address signs you in (iOS b49a021d, owner 2026-11-27), then Kasshi's own connect and
        // sign-in go through with no more sheets: on kasshi.io itself only (iOS 1c54aa68).
        signInFirst = KasshiRoute.signsInFirst(startUrl),
        loadRequest = load,
        onClose = close,
    )
}
