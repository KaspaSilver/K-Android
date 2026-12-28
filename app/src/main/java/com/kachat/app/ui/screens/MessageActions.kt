package com.kachat.app.ui.screens

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Translate
import com.kachat.app.R
import com.kachat.app.ui.components.FloatingActionItem

/**
 * The choices a held message's menu is made of ([com.kachat.app.ui.components.MessageHold], iOS
 * `MessageAction`): worded once, so a Reply reads the same on a photo, a voice note and a line of text.
 * The second line is for TalkBack.
 */
internal object MessageActions {
    fun reply(context: Context, action: () -> Unit) = FloatingActionItem(
        context.getString(R.string.reply), com.kachat.app.ui.theme.IosSymbols.ArrowshapeTurnUpLeft,
        context.getString(R.string.quotes_this_message_above_your_reply), action = action,
    )

    fun edit(context: Context, action: () -> Unit) = FloatingActionItem(
        context.getString(R.string.ab_edit), com.kachat.app.ui.theme.IosSymbols.Pencil,
        context.getString(R.string.changes_the_text_everyone_sees_the_new), action = action,
    )

    fun copyMessage(context: Context, action: () -> Unit) = FloatingActionItem(
        context.getString(R.string.copy_message), com.kachat.app.ui.theme.IosSymbols.DocOnDoc,
        context.getString(R.string.copies_the_text_to_your_clipboard), action = action,
    )

    fun openLink(context: Context, action: () -> Unit) = FloatingActionItem(
        context.getString(R.string.open_link), Icons.Outlined.Explore,
        context.getString(R.string.kpui_opens_in_browser), action = action,
    )

    fun copyLink(context: Context, action: () -> Unit) = FloatingActionItem(
        context.getString(R.string.copy_link), Icons.Default.Link,
        context.getString(R.string.copy_link_subtitle), action = action,
    )

    /** A link into K itself, from its card. */
    fun openInK(context: Context, action: () -> Unit) = FloatingActionItem(
        context.getString(R.string.open_in_kachat), Icons.AutoMirrored.Filled.OpenInNew,
        context.getString(R.string.opens_it_right_here_in_the_app), action = action,
    )

    /** A message sealed the quantum-safe way: says so, and opens how it works (iOS `MessageAction.quantumSafe`). */
    fun quantumSafe(context: Context, action: () -> Unit) = FloatingActionItem(
        context.getString(R.string.qs56_quantum_safe), com.kachat.app.ui.theme.IosSymbols.LockShield,
        context.getString(R.string.qs56_sealed_subtitle), action = action,
    )

    fun explorer(context: Context, action: () -> Unit) = FloatingActionItem(
        context.getString(R.string.view_in_explorer), Icons.Outlined.Explore,
        context.getString(R.string.payment_explorer_subtitle), action = action,
    )

    fun reactions(context: Context, count: Int, action: () -> Unit) = FloatingActionItem(
        context.getString(R.string.reactions, count), Icons.Default.Favorite,
        context.getString(R.string.who_reacted_and_with_what), action = action,
    )

    fun savePhoto(context: Context, action: () -> Unit) = FloatingActionItem(
        context.getString(R.string.save_photo), Icons.Default.Download,
        context.getString(R.string.rel5_saves_photo_to_gallery), action = action,
    )

    fun retry(context: Context, action: () -> Unit) = FloatingActionItem(
        context.getString(R.string.retry_send), Icons.Default.Refresh,
        context.getString(R.string.sends_this_message_again), action = action,
    )

    fun select(context: Context, action: () -> Unit) = FloatingActionItem(
        context.getString(R.string.message_action_select), com.kachat.app.ui.theme.IosSymbols.CheckmarkCircle,
        context.getString(R.string.message_action_select_subtitle), action = action,
    )

    fun report(context: Context, action: () -> Unit) = FloatingActionItem(
        context.getString(R.string.pc_report), Icons.Default.Flag,
        context.getString(R.string.pc_report_subtitle), action = action,
    )

    fun deleteForEveryone(context: Context, action: () -> Unit) = FloatingActionItem(
        context.getString(R.string.r55_delete_for_everyone), com.kachat.app.ui.theme.IosSymbols.Trash,
        context.getString(R.string.r55_delete_for_everyone_subtitle), isDestructive = true, action = action,
    )

    fun translate(context: Context, language: String, action: () -> Unit) = FloatingActionItem(
        context.getString(R.string.pc_translate), Icons.Default.Translate,
        context.getString(R.string.kpui_shows_message_in, language), action = action,
    )

    fun showOriginal(context: Context, action: () -> Unit) = FloatingActionItem(
        context.getString(R.string.pc_show_original), com.kachat.app.ui.theme.IosSymbols.ArrowUturnBackward,
        context.getString(R.string.pc_translation_show_original_subtitle), action = action,
    )

    fun showTranslation(context: Context, action: () -> Unit) = FloatingActionItem(
        context.getString(R.string.pc_show_translation), Icons.Default.Translate,
        context.getString(R.string.pc_translation_show_translation_subtitle), action = action,
    )

    /**
     * A link held in a message's text (iOS 345a03c3, a sheet of its own before): Open Link, Copy Link and,
     * where there's one, Reply; the message is still the one lifted, to read it by. Not Copy Link for a
     * Nextcloud share: the link is the address of someone's file, which its preview card won't hand out either.
     */
    fun forLink(context: Context, url: String, open: () -> Unit, copy: () -> Unit, reply: (() -> Unit)? = null): List<FloatingActionItem> =
        listOfNotNull(
            openLink(context, open),
            if (com.kachat.app.services.LinkPreviewService.nextcloudShareEndpoints(url) == null) copyLink(context, copy) else null,
            reply?.let { MessageActions.reply(context, it) },
        )
}
