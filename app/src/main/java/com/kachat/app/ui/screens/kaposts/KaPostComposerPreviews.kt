package com.kachat.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.kachat.app.R
import com.kachat.app.services.KaPostLinkPreviewPolicy

/** The links of a post being written that its cards are drawn from (iOS `InlinePreviews`). */
internal class KaPostComposerLinks(
    val own: KaChatLinkMatch?,
    val site: KaChatSiteLink.Match?,
    val web: KaPostLinkPreviewPolicy.Match?,
)

/** One of K's own links, K's site's, and a web link on the allowed list, as the post itself will draw them, whoever is
 *  writing (iOS f4e704f4 `computeInlinePreviews`: only with a username before). */
internal fun kaPostComposerPreviews(text: String): KaPostComposerLinks {
    val site = KaChatSiteLink.match(text)
    val web = if (site != null) null else KaPostLinkPreviewPolicy.firstLink(text)?.takeIf {
        KaChatLink.parse(it.url) == null && KaPostLinkPreviewPolicy.allows(it.url)
    }
    return KaPostComposerLinks(KaChatLink.findFirst(text), site, web)
}

/** A card under the composer's editor with an x that takes its link out of the post (iOS `removablePreview`). */
@Composable
internal fun KaPostComposerPreview(onRemove: () -> Unit, card: @Composable () -> Unit) {
    val removeLabel = stringResource(R.string.remove)
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 10.dp)) {
        card()
        // a preview: a cover over the card takes its taps
        Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { } })
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
                .size(28.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.6f))
                .clickable(role = Role.Button, onClick = onRemove)
                .semantics { contentDescription = removeLabel },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Close, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
        }
    }
}
