package com.kachat.app.util

import com.kachat.app.R

/**
 * One place that turns a caught exception into a sentence a person can act on. Port of iOS's
 * `UserFacingError` (d887c98): about forty call sites read `e.message ?: "<fallback>"`, which shows
 * the fallback only when the exception happens to have no message — so the sentence people
 * actually saw was usually the technical one underneath, "Unable to resolve host …" or a Gson
 * parse trace.
 *
 * It differs from iOS on purpose in one respect. iOS ends with `error.localizedDescription`, which
 * Foundation writes as prose; Java's `getMessage()` is written for a log. So an unrecognised
 * exception here returns the CALLER's [fallback] rather than its own message — the call sites
 * already pass a good one ("Consolidation failed", "Transfer failed") and it was only ever being
 * used when the message was null.
 *
 * Exceptions the app throws itself ([IllegalArgumentException], [IllegalStateException] and
 * [PortfolioAddressImportError]-style app types) keep their message: those strings were written
 * for the person reading them, and dropping them would lose the specific reason.
 */
object UserFacingError {

    fun message(error: Throwable?, fallback: String): String {
        // The caller's fallback is English at the call site; show it in the app's language when
        // it's one of the known sentences (release audit 2026-11-27 L2).
        val fallback = translated(fallback)
        if (error == null) return fallback
        // a node's own words, with two transaction ids in them (iOS 47463893, 2026-12-17: a payment too cheap for a busy
        // network waited an hour), wherever in the chain of causes they are
        generateSequence(error) { it.cause?.takeIf { cause -> cause !== it } }.take(8)
            .firstNotNullOfOrNull { it.message?.let(::earlierPaymentWaiting) }?.let { return it }
        return when (error) {
            is kotlinx.coroutines.CancellationException -> text(R.string.rel_wallet_cancelled, "Cancelled.")

            // The app's own `require`/`check`/`throw` - authored for the reader.
            is IllegalArgumentException, is IllegalStateException ->
                error.message?.trim()?.stripKnownPrefixes()?.takeIf { it.isNotEmpty() }?.let(::translated) ?: fallback

            is java.net.UnknownHostException,
            is java.net.ConnectException,
            is java.net.NoRouteToHostException,
            is java.net.PortUnreachableException ->
                text(R.string.rel_wallet_err_cant_reach, "Couldn't reach the server. Check the address in Settings and your connection.")

            is java.net.SocketTimeoutException, is java.io.InterruptedIOException ->
                text(R.string.rel_wallet_err_timed_out, "The connection timed out. Check your connection and try again.")

            is javax.net.ssl.SSLException ->
                text(R.string.rel_wallet_err_secure, "Couldn't make a secure connection to the server.")

            is com.google.gson.JsonParseException, is com.google.gson.JsonIOException ->
                text(R.string.rel_wallet_err_unreadable, "The server sent something the app couldn't read. Try again; if it keeps happening, update the app.")

            is retrofit2.HttpException ->
                try { tr(R.string.rel5_server_error_code, error.code()) } catch (e: Exception) {
                    "The server returned an error (${error.code()}). Try again in a moment."
                }

            is io.grpc.StatusRuntimeException, is io.grpc.StatusException ->
                text(R.string.rel_wallet_err_node, "The Kaspa node returned an error. The app will try another node; try again in a moment.")

            // Keystore and crypto failures: the underlying text names providers and algorithms and
            // tells the reader nothing they can act on.
            is java.security.GeneralSecurityException -> fallback

            // Anything else IO-shaped is a network problem in this app - OkHttp wraps most of them.
            // The app's own IO sentences ("The indexer isn't answering") say which, translated
            // (iOS 5d9bb760 `KasiaError.networkError` through `message(_:)`, audit 2026-12-01 M11).
            is java.io.IOException ->
                // and the ones with numbers, Nextcloud's "returned HTTP 500" among them (iOS
                // 46bde0ad, audit 2026-12-01-2 M9)
                error.message?.trim()?.takeIf { KNOWN_SENTENCES.containsKey(it) || filledIn(it) != null }?.let(::translated)
                    ?: text(R.string.rel_wallet_err_network, "A network error occurred. Check your connection and try again.")

            else -> {
                val appAuthored = error.javaClass.name.startsWith("com.kachat.app")
                if (appAuthored) {
                    error.message?.trim()?.stripKnownPrefixes()?.takeIf { it.isNotEmpty() }?.let(::translated) ?: fallback
                } else {
                    fallback
                }
            }
        }
    }

    /** The same treatment for a reason that is already a string. */
    fun message(text: String?, fallback: String): String =
        text?.trim()?.stripKnownPrefixes()?.takeIf { it.isNotEmpty() }?.let(::translated) ?: translated(fallback)

    /** The app's own common error sentences, in English as the send paths throw them (they match
     *  on that text), and their translations (iOS 01f71184 `UserFacingError`: "the app's own
     *  common error sentences have translations"). */
    internal val KNOWN_SENTENCES: Map<String, Int> = mapOf(
        "Cancelled." to R.string.rel_wallet_cancelled,
        "No internet connection. Check your connection and try again." to R.string.rel_wallet_err_no_internet,
        "The connection timed out. Check your connection and try again." to R.string.rel_wallet_err_timed_out,
        "Couldn't reach the server. Check the address in Settings and your connection." to R.string.rel_wallet_err_cant_reach,
        "Couldn't make a secure connection to the server." to R.string.rel_wallet_err_secure,
        "A network error occurred. Check your connection and try again." to R.string.rel_wallet_err_network,
        "The server sent something the app couldn't read. Try again; if it keeps happening, update the app." to R.string.rel_wallet_err_unreadable,
        "The Kaspa node returned an error. The app will try another node; try again in a moment." to R.string.rel_wallet_err_node,
        "An unknown error occurred." to R.string.rel_wallet_err_unknown,
        "Something went wrong. Please try again." to R.string.kp_9a3ea0598e7f,
        "No spendable UTXOs available" to R.string.rel_wallet_err_no_spendable_available,
        "No spendable UTXOs" to R.string.no_spendable_utxos,
        // only the REST API answered a coin read (iOS 7d3fc478, audit 2026-12-07-4 L14)
        "No Kaspa node answered. Try again in a moment." to R.string.a7db734_no_node_answered,
        "Could not get private key" to R.string.rel_wallet_err_no_private_key,
        "Insufficient funds for payment" to R.string.rel_wallet_err_insufficient_payment,
        "Insufficient funds after fee" to R.string.rel_wallet_err_insufficient_after_fee,
        "Insufficient funds for handshake" to R.string.rel_wallet_err_insufficient_handshake,
        "Insufficient funds for self-stash fee" to R.string.rel_wallet_err_insufficient_self_stash,
        "Balance too low to cover fee" to R.string.balance_too_low_to_cover_fee,
        "Missing group secrets - try rejoining this group." to R.string.rel_wallet_err_group_secrets,
        "Missing admin group secrets." to R.string.rel_wallet_err_admin_secrets,
        "No spendable UTXOs at this address" to R.string.rel_wallet_no_spendable_at_address,
        "Insufficient funds to cover that amount plus the network fee" to R.string.rel_wallet_insufficient_plus_fee,
        // The fallbacks the call sites pass (release audit 2026-11-27 L2), and sentences the app
        // throws that the reader sees as they are.
        "Recording failed. Please try again." to R.string.recording_failed_please_try_again,
        "Audio file is empty" to R.string.rel5_audio_file_empty,
        "Failed to send" to R.string.failed_to_send,
        "Something went wrong" to R.string.something_went_wrong,
        "Couldn't load the coins." to R.string.couldnt_load_the_coins,
        "Please try again" to R.string.please_try_again,
        "Export failed" to R.string.export_failed,
        "Import failed" to R.string.import_failed,
        "Not a valid kpub" to R.string.cold_not_a_valid_kpub,
        "Could not load this folder." to R.string.rel5_fb_could_not_load_folder,
        "Failed to build transaction" to R.string.rel5_fb_failed_build_tx,
        "Edit failed" to R.string.rel5_fb_edit_failed,
        "Couldn't read the signed transaction" to R.string.rel5_fb_cant_read_signed_tx,
        "Reaction failed" to R.string.rel5_fb_reaction_failed,
        "Failed to update group photo" to R.string.rel5_fb_update_group_photo,
        "Failed to resend invites" to R.string.rel5_fb_resend_invites,
        "Failed to resend invite" to R.string.rel5_fb_resend_invite,
        "Failed to rename group" to R.string.rel5_fb_rename_group,
        "Failed to create group" to R.string.rel5_fb_create_group,
        "Could not schedule this post" to R.string.rel5_fb_schedule_post,
        "Could not load more" to R.string.rel5_fb_load_more,
        "Could not create a share link." to R.string.rel5_fb_share_link,
        "Could not connect" to R.string.rel5_fb_connect,
        "Broadcast failed" to R.string.rel5_fb_broadcast_failed,
        "Backup failed" to R.string.rel5_fb_backup_failed,
        "Invalid Kaspa address format." to R.string.rel5_invalid_address_format,
        "Enter a valid amount." to R.string.rel5_enter_valid_amount,
        // The thrown sentences a person can read, given keys on iOS (iOS 5d9bb760, audit
        // 2026-12-01 M11): the ones Android throws in English.
        "Amount must be greater than zero" to R.string.ui_err_amount_greater_than_zero,
        "Selected UTXOs are no longer available - please reselect" to R.string.selected_utxos_are_no_longer_available_please,
        "Only the group admin can change membership." to R.string.ui_err_admin_membership,
        "Only the group admin can change the group photo." to R.string.ui_err_admin_group_photo,
        "Only the group admin can rename the group." to R.string.ui_err_admin_rename,
        "Only the group admin can resend invites." to R.string.ui_err_admin_resend_invites,
        "Unknown group." to R.string.ui_err_unknown_group,
        "Invalid channel name" to R.string.ui_err_invalid_channel_name,
        "The Kaspa REST API is busy" to R.string.ui_err_rest_api_busy,
        "The indexer isn't answering" to R.string.ui_err_indexer_not_answering,
        "Too much history to read from the chain" to R.string.ui_err_too_much_history,
        // Nextcloud and the backup envelope (iOS 46bde0ad `NextcloudError`, audit 2026-12-01-2 M9)
        "That doesn't look like a valid server URL." to R.string.net46_nc_invalid_server_url,
        "Sign in to a K account before connecting Nextcloud." to R.string.net46_nc_sign_in_first,
        "Nextcloud rejected the username or app password." to R.string.nextcloud_rejected_the_username_or_app_password,
        "Nextcloud is off while Testnet is on." to R.string.nextcloud_off_on_testnet,
        "Unexpected response from the Nextcloud server." to R.string.net46_nc_unexpected_response,
        "No K backup was found on this Nextcloud server." to R.string.net46_nc_no_backup_found,
        "Nextcloud has the backup file locked (HTTP 423): another device or sync is reading or writing it right now. Try again in a minute. If it keeps happening, the lock is stale on the server - clear it with occ (maintenance mode on, empty the file locks, off)." to R.string.net46_nc_backup_locked,
        "Could not decrypt the backup. It may belong to a different account." to R.string.net46_backup_decrypt_failed,
        // a refused share link and a full account (iOS 1c54aa68 `NextcloudError.sharingDisabled`, `.quotaExceeded`)
        "Your Nextcloud server doesn't allow public links, so the file can't be shared in a chat. Ask its admin to turn link sharing on." to R.string.a1c54_infra_nc_sharing_disabled,
        "Your Nextcloud storage is full. Free up space there and try again." to R.string.a1c54_infra_nc_quota_exceeded,
    )

    /** [sentence] in the app's language when it's one of [KNOWN_SENTENCES] or [filledIn]'s
     *  sentences with numbers; any other text as is. */
    fun translated(sentence: String): String {
        earlierPaymentWaiting(sentence)?.let { return it }
        filledIn(sentence)?.let { return it }
        val id = KNOWN_SENTENCES[sentence] ?: return sentence
        return text(id, sentence)
    }

    /**
     * The error sentences built with numbers in them, which can't be keys as they are: matched
     * here and rebuilt from a format string (iOS 5d9bb760 `UserFacingError.filledIn`, audit
     * 2026-12-01 M11). The thrown English stays as it is, since send paths match on it
     * ("insufficient funds"). Null for any other text.
     */
    internal fun filledIn(text: String): String? {
        fun numbers(pattern: String): List<String>? =
            Regex(pattern).matchEntire(text)?.groupValues?.drop(1)
        fun format(id: Int, english: String, vararg args: Any): String =
            try { tr(id, *args) } catch (e: Exception) { String.format(java.util.Locale.US, english, *args) }
        fun notEnough(have: Long, need: Long): String =
            KaspaUnit.label(format(R.string.ui_err_not_enough_kaspa,
                "Not enough Kaspa: you have %1${'$'}s KAS and this needs %2${'$'}s KAS.",
                KaspaUnit.plain(have), KaspaUnit.plain(need)))

        // Coin selection, in sompi: iOS's wording, and the media parts' check (ChatViewModel,
        // GroupRepository), which names the need first.
        numbers("""Insufficient funds\. Have (\d+), need (\d+)""")?.let { n ->
            val have = n[0].toLongOrNull(); val need = n[1].toLongOrNull()
            if (have != null && need != null) return notEnough(have, need)
        }
        numbers("""Insufficient funds: Needed (\d+), have (\d+)""")?.let { n ->
            val need = n[0].toLongOrNull(); val have = n[1].toLongOrNull()
            if (have != null && need != null) return notEnough(have, need)
        }
        numbers("""This send needs more than (\d+) inputs\. .*""")?.let { n ->
            n[0].toIntOrNull()?.let { max ->
                return format(R.string.ui_err_send_needs_more_inputs,
                    "This send needs more than %1${'$'}d inputs. Compound (consolidate) this address's UTXOs first, then try again.", max)
            }
        }
        numbers("""Too many inputs selected \((\d+)\)\. Kaspa transactions are limited to about (\d+) inputs.*""")?.let { n ->
            val selected = n[0].toIntOrNull(); val max = n[1].toIntOrNull()
            if (selected != null && max != null) {
                return format(R.string.ui_err_too_many_inputs,
                    "Too many inputs selected (%1${'$'}d). Kaspa transactions are limited to about %2${'$'}d inputs - select fewer, or compound this address first.",
                    selected, max)
            }
        }
        // GroupRepository
        numbers("""Renamed, but (\d+) member\(s\) may not have received the update yet\.""")?.let { n ->
            n[0].toIntOrNull()?.let { count ->
                return format(R.string.ui_err_renamed_members, "Renamed, but %1${'$'}d member(s) may not have received the update yet.", count)
            }
        }
        numbers("""Epoch rotated, but (\d+) member\(s\) may not have received the update yet\.""")?.let { n ->
            n[0].toIntOrNull()?.let { count ->
                return format(R.string.ui_err_group_key_members, "The group key changed, but %1${'$'}d member(s) may not have received it yet.", count)
            }
        }
        numbers("""(\d+) invite\(s\) still could not be sent\.""")?.let { n ->
            n[0].toIntOrNull()?.let { count ->
                return format(R.string.ui_err_invites_not_sent, "%1${'$'}d invite(s) still could not be sent.", count)
            }
        }
        // NextcloudService (iOS 46bde0ad `NextcloudError`, audit 2026-12-01-2 M9)
        numbers("""Nextcloud returned HTTP (\d+)\.""")?.let { n ->
            n[0].toIntOrNull()?.let { code ->
                return format(R.string.net46_nc_http_error, "Nextcloud returned HTTP %1${'$'}d.", code)
            }
        }
        numbers("""The backup download stopped early \((\d+) of (\d+) bytes\)\. Nothing on the server was changed, so trying again is safe\.""")?.let { n ->
            val received = n[0].toLongOrNull(); val expected = n[1].toLongOrNull()
            if (received != null && expected != null) {
                return format(R.string.net46_nc_download_stopped,
                    "The backup download stopped early (%1${'$'}d of %2${'$'}d bytes). Nothing on the server was changed, so trying again is safe.",
                    received, expected)
            }
        }
        numbers("""The backup upload was cut off: the server stored (\d+) of (\d+) bytes\. Something between this device and Nextcloud is ending large uploads early\.""")?.let { n ->
            val stored = n[0].toLongOrNull(); val sent = n[1].toLongOrNull()
            if (stored != null && sent != null) {
                return format(R.string.net46_nc_upload_cut_off,
                    "The backup upload was cut off: the server stored %1${'$'}d of %2${'$'}d bytes. Something between this device and Nextcloud is ending large uploads early.",
                    stored, sent)
            }
        }
        return null
    }

    /** A node refusing a payment whose coins an earlier one still waiting in its mempool spent: said plainly (iOS
     *  47463893 `UserFacingError.message`). Null for any other text. */
    internal fun earlierPaymentWaiting(text: String): String? {
        if (!text.contains("already spent by transaction") || !text.contains("mempool")) return null
        return text(
            R.string.posts56_err_earlier_payment_waiting,
            "An earlier payment from this address is still waiting for the network, so it can't pay again yet. Try again later, or pay from another address.",
        )
    }

    /** A string resource, or [english] where resources can't be read (a unit test). */
    private fun text(id: Int, english: String): String =
        try { tr(id) } catch (e: Exception) { english }

    private fun String.stripKnownPrefixes(): String {
        var cleaned = this
        for (prefix in listOf("Network error: ", "API error: ", "Keychain error: ", "Encryption error: ")) {
            if (cleaned.startsWith(prefix)) cleaned = cleaned.removePrefix(prefix)
        }
        return cleaned.trim()
    }
}
