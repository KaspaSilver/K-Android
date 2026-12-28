package com.kachat.app.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.kachat.app.R
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.components.PanelMenu
import com.kachat.app.ui.components.PanelMenuOverlay
import com.kachat.app.ui.components.PanelQuestion
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// A post's panels (iOS 4b37172c `KaPostPanel`, owner 2026-12-05; half sheets before): a post's ⋮, its
// Repost choice, a link tapped in it and the composer's Save Draft / Discard. A post is drawn on many
// screens (the feeds, a post, profiles, Bookmarks, covers over sheets), so a panel growing out of one
// of its buttons is drawn over the whole window, in a window of its own: no screen holds an overlay for it.

/**
 * Draws [menu] over the whole window while it's open, growing out of its button (iOS 4b37172c
 * `KaPostPanelHost`). Composes nothing while it's closed, so a cell can hold one.
 */
@Composable
internal fun KaPostPanelHost(menu: PanelMenu) {
    if (!menu.isOpen) return
    Dialog(
        onDismissRequest = { menu.close() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        // the whole screen, as the window the button is in, so the panel lands on it
        ForceFullScreenDialogWindow()
        // the panel's own dim
        (LocalView.current.parent as? DialogWindowProvider)?.window?.setDimAmount(0f)
        PanelMenuOverlay(menu)
    }
}

/** Where a button that opens a post's panel with a tap is (iOS 4b37172c `KaPostPanelAnchor`): its place
 *  in the window, for the panel to grow from. Hold it in `remember`. */
@Stable
internal class KaPostPanelAnchor {
    internal var frame: Rect = Rect.Zero

    /** Opens [items] growing out of the button; [question] over them. Nothing while one is open. */
    fun open(
        menu: PanelMenu,
        items: List<FloatingActionItem>,
        placement: PanelMenu.Placement,
        question: PanelMenu.Question? = null,
    ) {
        if (items.isEmpty() || menu.isOpen) return
        // KaPost's own panel: not one of the app's one-at-a-time panels (iOS b4ca4a7b, audit 2026-12-05-2 M11)
        menu.open(items, null, frame, placement, question, takesTurn = false)
    }
}

/** Notes this button's place for [anchor], and moves [menu]'s open panel with it. */
internal fun Modifier.kaPostPanelAnchor(anchor: KaPostPanelAnchor, menu: PanelMenu): Modifier =
    onGloballyPositioned {
        val at = it.positionInWindow()
        anchor.frame = Rect(at.x, at.y, at.x + it.size.width, at.y + it.size.height)
        menu.follow(anchor.frame)
    }

/**
 * A post's ⋮ choices (iOS 4b37172c `overflowItems`): Edit while its window is open ([editWindowText]: how
 * long is left), Post Activity, Delete, then for someone else's post Report, Mute and Block. Each says
 * what it does under its name.
 */
internal fun kaPostOverflowItems(
    context: android.content.Context,
    editWindowText: String?,
    hasRemoteId: Boolean,
    canDelete: Boolean,
    isMine: Boolean,
    name: String,
    onEdit: () -> Unit,
    onViewEngagement: () -> Unit,
    onDelete: () -> Unit,
    onReport: () -> Unit,
    onMute: () -> Unit,
    onBlock: () -> Unit,
): List<FloatingActionItem> = buildList {
    if (editWindowText != null) {
        add(FloatingActionItem(
            context.getString(R.string.ab_edit), Icons.Default.Edit,
            hint = context.getString(R.string.kpui_edit_window_subtitle, editWindowText), showsHint = true, action = onEdit,
        ))
    }
    if (hasRemoteId) {
        add(FloatingActionItem(
            context.getString(R.string.kpui_post_activity), Icons.Outlined.BarChart,
            hint = context.getString(R.string.kpui_post_activity_subtitle), showsHint = true, action = onViewEngagement,
        ))
    }
    if (canDelete) {
        add(FloatingActionItem(
            context.getString(R.string.delete), Icons.Default.Delete,
            hint = context.getString(R.string.kaposts_delete_post_subtitle), isDestructive = true, showsHint = true, action = onDelete,
        ))
    }
    if (!isMine) {
        add(FloatingActionItem(
            context.getString(R.string.pc_report), Icons.Default.Flag,
            hint = context.getString(R.string.kpui_report_post_subtitle), startsGroup = isNotEmpty(),
            isDestructive = true, showsHint = true, action = onReport,
        ))
        // Named: "Mute alice" says who this lands on.
        add(FloatingActionItem(
            context.getString(R.string.kpui_mute_name, name), Icons.Default.VolumeOff,
            hint = context.getString(R.string.kpui_mute_subtitle), showsHint = true, action = onMute,
        ))
        add(FloatingActionItem(
            context.getString(R.string.pc_block_name, name), Icons.Default.Block,
            hint = context.getString(R.string.pc_block_subtitle), isDestructive = true, showsHint = true, action = onBlock,
        ))
    }
}

/** Repost as it is (or take it back), or quote it (iOS 4b37172c `repostItems`): the panel growing out of
 *  the Repost button. Each says what it does under its name: "Repost" and "Quote" as bare words are only
 *  obvious once you know the difference. */
internal fun kaPostRepostItems(
    context: android.content.Context,
    reposted: Boolean,
    onRepost: () -> Unit,
    onQuote: () -> Unit,
): List<FloatingActionItem> = listOf(
    FloatingActionItem(
        context.getString(if (reposted) R.string.kpui_undo_repost else R.string.kpui_repost),
        if (reposted) Icons.AutoMirrored.Filled.Undo else Icons.Default.Repeat,
        hint = context.getString(if (reposted) R.string.kpui_removes_from_profile else R.string.kpui_shares_to_followers),
        isDestructive = reposted, showsHint = true, action = onRepost,
    ),
    FloatingActionItem(
        context.getString(R.string.kpui_quote), com.kachat.app.ui.theme.IosSymbols.QuoteBubble,
        hint = context.getString(R.string.kpui_adds_your_own_words), showsHint = true, action = onQuote,
    ),
)

/** Closing the composer with something written: keep it in Drafts, or throw it away (iOS 4b37172c
 *  `closeChoices`). Cancel, last, keeps writing (iOS f4e704f4, owner 2026-12-25). */
internal fun kaPostComposerCloseItems(
    context: android.content.Context,
    onSaveDraft: () -> Unit,
    onDiscard: () -> Unit,
): List<FloatingActionItem> = listOf(
    FloatingActionItem(
        context.getString(R.string.kpui_save_draft), com.kachat.app.ui.theme.IosSymbols.SquareAndArrowDown,
        hint = context.getString(R.string.kpui_save_draft_subtitle), showsHint = true, action = onSaveDraft,
    ),
    FloatingActionItem(
        context.getString(R.string.kpui_discard), Icons.Default.Delete,
        hint = context.getString(R.string.kpui_discard_subtitle), isDestructive = true, showsHint = true, action = onDiscard,
    ),
    FloatingActionItem(context.getString(R.string.cancel), Icons.Default.Close),
)

/** Log Out, asked in the app's panel in the middle of the screen (iOS 4b37172c, owner 2026-12-05; a half
 *  sheet before). [onDone] runs first, whichever is picked. */
@Composable
internal fun KaPostLogOutQuestion(onLogOut: () -> Unit, onDone: () -> Unit) {
    PanelQuestion(
        question = PanelMenu.Question(
            stringResource(R.string.log_out),
            com.kachat.app.services.accountString(R.string.signs_out_of_this_account_wallet_and),
        ),
        choices = listOf(
            FloatingActionItem(stringResource(R.string.log_out), Icons.AutoMirrored.Outlined.Logout, isDestructive = true, action = onLogOut),
            FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close, hint = stringResource(R.string.leave_everything_as_it_is)),
        ),
        onDone = onDone,
        // KaPost's own panel: not one of the app's one-at-a-time panels (iOS b4ca4a7b, audit 2026-12-05-2 M11)
        alwaysShows = true,
    )
}

/**
 * A link tapped in a post: where it goes, then Open or Copy, in the app's panel in the middle of the
 * screen (iOS 4b37172c `askAboutLink`, owner 2026-12-05; a half sheet before). Deciding whether to open
 * a link is reading it.
 */
@Composable
internal fun KaPostLinkQuestion(url: String, onOpen: () -> Unit, onCopy: () -> Unit, onDone: () -> Unit) {
    // Read as a browser reads it, so a user name or a "\\" never passes for the site (iOS 7d1617b9).
    val host = remember(url) { url.toHttpUrlOrNull()?.host ?: android.net.Uri.parse(url).host ?: "" }
    val choices = buildList {
        add(FloatingActionItem(stringResource(R.string.open_link), Icons.Default.Public, hint = stringResource(R.string.opens_in_your_browser), action = onOpen))
        // Not for a Nextcloud share: the link is the address of someone's file, and its card
        // refuses to hand it out too (LinkActionsSheet's rule).
        if (com.kachat.app.services.LinkPreviewService.nextcloudShareEndpoints(url) == null) {
            add(FloatingActionItem(stringResource(R.string.copy_link), Icons.Default.ContentCopy, hint = stringResource(R.string.copy_link_subtitle), action = onCopy))
        }
        add(FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close))
    }
    PanelQuestion(
        question = PanelMenu.Question(host, remember(url) { kaPostShownLink(url) }),
        choices = choices,
        onDone = onDone,
        // KaPost's own panel: not one of the app's one-at-a-time panels (iOS b4ca4a7b, audit 2026-12-05-2 M11)
        alwaysShows = true,
    )
}

/** A link as a post's panel shows it (iOS 4b37172c `KaPostPanel.shownLink`): whole up to 240 characters,
 *  then its first 150 and last 80 with the middle cut out. Pure, for tests. */
internal fun kaPostShownLink(url: String): String =
    if (url.length > 240) url.take(150) + "…" + url.takeLast(80) else url
