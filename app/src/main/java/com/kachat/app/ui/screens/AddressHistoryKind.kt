package com.kachat.app.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Icon as MaterialIcon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.kachat.app.R
import com.kachat.app.services.explorer.ExplorerTxKind
import com.kachat.app.ui.screens.chess.chessTabIconModifier
import com.kachat.app.ui.screens.chess.chessTabIconPainter
import com.kachat.app.ui.screens.explorer.icon
import com.kachat.app.ui.theme.LocalAppColors

/**
 * What a row of an address's history is (iOS e36493c5 `AddressHistoryKind`, owner 2026-12-03: by what it
 * was, as the Explorer names them; everything that only paid its fee read "Transaction" before). A payment
 * is Sent, Received or Moved; a message, a post, a swap and the rest go by their kind, with its icon. Make
 * one with [rememberAddressHistoryKind].
 */
class AddressHistoryKind internal constructor(
    val title: String,
    val color: Color,
    private val kind: ExplorerTxKind,
    private val symbol: AddressHistoryRules.Symbol,
) {
    /** 24 across, its glyph in the card's own colour. */
    @Composable
    fun Icon() {
        val glyph = LocalAppColors.current.surface
        Box(Modifier.size(24.dp).background(color, CircleShape), contentAlignment = Alignment.Center) {
            when (symbol) {
                AddressHistoryRules.Symbol.UP ->
                    MaterialIcon(Icons.Filled.ArrowUpward, contentDescription = null, tint = glyph, modifier = Modifier.size(16.dp))
                AddressHistoryRules.Symbol.DOWN ->
                    MaterialIcon(Icons.Filled.ArrowDownward, contentDescription = null, tint = glyph, modifier = Modifier.size(16.dp))
                AddressHistoryRules.Symbol.MOVED ->
                    MaterialIcon(Icons.Filled.SwapHoriz, contentDescription = null, tint = glyph, modifier = Modifier.size(17.dp))
                AddressHistoryRules.Symbol.KIND ->
                    if (kind == ExplorerTxKind.CHESS_MOVE) {
                        // chess' own icon, as in the Explorer
                        MaterialIcon(chessTabIconPainter(), contentDescription = null, tint = glyph, modifier = chessTabIconModifier(12.dp))
                    } else {
                        MaterialIcon(kind.icon(), contentDescription = null, tint = glyph, modifier = Modifier.size(14.dp))
                    }
            }
        }
    }
}

/**
 * The row's kind. [kind] null: not read. [isOutgoing] null: nothing left the address but the fee. [tint]
 * is the colour of what came in, went out or moved.
 */
@Composable
fun rememberAddressHistoryKind(
    kind: ExplorerTxKind?,
    isOutgoing: Boolean?,
    isMoved: Boolean,
    tint: Color,
): AddressHistoryKind {
    val read = kind ?: ExplorerTxKind.OTHER
    val colors = LocalAppColors.current
    return AddressHistoryKind(
        title = stringResource(AddressHistoryRules.title(read, isOutgoing, isMoved)),
        color = when {
            isOutgoing != null -> tint
            AddressHistoryRules.isPlain(read) -> colors.textSecondary
            else -> colors.accent
        },
        kind = read,
        symbol = AddressHistoryRules.symbol(read, isOutgoing, isMoved),
    )
}

/** What [AddressHistoryKind] says and draws. Pure, for tests. */
internal object AddressHistoryRules {
    enum class Symbol { UP, DOWN, MOVED, KIND }

    /** A payment, or someone else's payload: told by where the Kaspa went. A send that waited reaches whoever it was for as
     *  any payment does (iOS 77cb89a5). */
    fun isPlain(kind: ExplorerTxKind): Boolean =
        kind == ExplorerTxKind.PAYMENT || kind == ExplorerTxKind.OTHER || kind == ExplorerTxKind.WAITING_SENT

    @StringRes
    fun title(kind: ExplorerTxKind, isOutgoing: Boolean?, isMoved: Boolean): Int = when (kind) {
        ExplorerTxKind.KACHAT_MESSAGE, ExplorerTxKind.PAYMENT_NOTICE -> R.string.panelsbb_kind_message
        ExplorerTxKind.HANDSHAKE -> R.string.ex_kind_handshake
        ExplorerTxKind.KAPOST -> R.string.panelsbb_kind_post
        ExplorerTxKind.PUBLIC_CHAT -> R.string.panelsbb_kind_public_chat
        ExplorerTxKind.KACHAT_NAME -> R.string.nc_username
        ExplorerTxKind.KUSDT_TRANSFER -> R.string.panelsbb_kind_kusdt
        ExplorerTxKind.KUSDT_SWAP -> R.string.panelsbb_kind_swap
        ExplorerTxKind.CHESS_MOVE -> R.string.panelsbb_kind_chess
        ExplorerTxKind.ARCADE_STAMP -> R.string.panelsbb_kind_arcade
        ExplorerTxKind.COINBASE -> R.string.panelsbb_kind_mining
        ExplorerTxKind.GIFT_SENT -> R.string.panelsbb_kind_gift_sent
        ExplorerTxKind.GIFT_OPENED -> R.string.panelsbb_kind_gift_opened
        ExplorerTxKind.GIFT_RETURNED -> R.string.panelsbb_kind_gift_returned
        // Timed Vault and Inheritance Vault (iOS 47463893; "Waiting Period" before)
        ExplorerTxKind.WAITING_ADDED, ExplorerTxKind.WAITING_HELD, ExplorerTxKind.WAITING_CANCELLED,
        ExplorerTxKind.WAITING_ESCAPED, ExplorerTxKind.WAITING_BACK -> R.string.ex56_history_timed_vault
        ExplorerTxKind.INHERITANCE_CHECKED_IN, ExplorerTxKind.INHERITANCE_CLAIMED, ExplorerTxKind.INHERITANCE_ENDED -> R.string.ex56_history_inheritance_vault
        // iOS 7e0a520b
        ExplorerTxKind.INVITE_ADDED -> R.string.inv7e_history_invite_added
        ExplorerTxKind.INVITE_MADE, ExplorerTxKind.INVITE_RETURNED -> R.string.inv7e_invites
        ExplorerTxKind.INVITE_OPENED -> R.string.inv7e_history_invite_opened
        // iOS b4ca4a7b
        ExplorerTxKind.GIFT_REQUEST -> R.string.ntfb4_gift_request
        ExplorerTxKind.GIFT_REQUEST_TAKEN_OUT -> R.string.grcoreb4_taken_out_of_a_request_pot
        ExplorerTxKind.PAYMENT, ExplorerTxKind.OTHER, ExplorerTxKind.WAITING_SENT -> when {
            isOutgoing == null -> if (kind == ExplorerTxKind.OTHER) R.string.transaction else R.string.history_moved
            isMoved -> R.string.history_moved
            isOutgoing -> R.string.sent
            else -> R.string.payment_received
        }
    }

    fun symbol(kind: ExplorerTxKind, isOutgoing: Boolean?, isMoved: Boolean): Symbol = when {
        !isPlain(kind) -> Symbol.KIND
        isMoved || (isOutgoing == null && kind == ExplorerTxKind.PAYMENT) -> Symbol.MOVED
        isOutgoing == true -> Symbol.UP
        else -> Symbol.DOWN
    }
}
