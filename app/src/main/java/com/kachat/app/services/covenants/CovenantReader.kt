package com.kachat.app.services.covenants

import com.kachat.app.services.explorer.ExplorerParsing
import com.kachat.app.services.explorer.ExplorerTxKind
import com.kachat.app.services.invites.InviteContracts
import com.kachat.app.services.kachatnames.KachatNamesService

/**
 * What one of K's covenants did in a transaction, for anyone to read (iOS 77cb89a5 `CovenantReader`): spending one shows
 * its script, and nothing else makes the same one. A send to one is only the hash of a script until then, so it looks like
 * any payment, but to whoever made it ([OwnCovenants]).
 */
object CovenantReader {
    /** Ordinary signatures are never this long (hex), and nothing of K's is longer (300 since iOS 7e0a520b: an invite
     *  link's way back holds no signature). */
    private val lengths = 300 until 8_000

    /** Worth keeping for [kind]. */
    fun isLong(signatureScript: String): Boolean = signatureScript.length in lengths

    /** [outputAmounts], when given, is each output's amount in [outputs]' order. */
    fun kind(signatureScripts: List<String>, outputs: List<String>, payloadHex: String, outputAmounts: List<Long> = emptyList()): ExplorerTxKind? {
        for (script in signatureScripts) {
            if (!isLong(script)) continue
            val (tag, redeem) = lastPushes(script) ?: continue
            val gift = KaspaGift.fromRedeem(redeem)
            val entry = KaspaGift.entry(tag)
            if (gift != null && entry != null) {
                val isHome = entry == KaspaGift.Entry.TAKE_BACK || wentHome(outputs, outputAmounts, gift.senderAddress)
                return if (isHome) ExplorerTxKind.GIFT_RETURNED else ExplorerTxKind.GIFT_OPENED
            }
            WaitingPeriod.kind(redeem, tag, payloadHex)?.let { return it }
            // Inheritance Vaults (iOS 0c5a227d): a check-in, a claim, or ended early
            Inheritance.move(redeem, tag)?.let { return it }
            // Gift Requests' pots (iOS b4ca4a7b): someone new asking, and the owner taking it out
            if (GiftRequestPot.fromRedeem(redeem) != null) {
                when (GiftRequestPot.entry(tag)) {
                    GiftRequestPot.Entry.ASK -> return ExplorerTxKind.GIFT_REQUEST
                    GiftRequestPot.Entry.TAKE_OUT -> return ExplorerTxKind.GIFT_REQUEST_TAKEN_OUT
                    null -> {}
                }
            }
            // K's invites (iOS 7e0a520b)
            val invite = InviteContracts.move(redeem, tag)
            if (invite != null) {
                val (invites, move) = invite
                return when (move) {
                    InviteContracts.Move.MADE -> ExplorerTxKind.INVITE_MADE
                    InviteContracts.Move.RETURNED -> ExplorerTxKind.INVITE_RETURNED
                    InviteContracts.Move.MERGED -> ExplorerTxKind.INVITE_ADDED
                    InviteContracts.Move.OPENED -> {
                        // cancelled by whoever made it: opened to the pot
                        val pot = KachatNamesService.p2shAddress(invites.potScript)
                        if (outputs.any { it.lowercase() == pot }) ExplorerTxKind.INVITE_RETURNED else ExplorerTxKind.INVITE_OPENED
                    }
                }
            }
        }
        return null
    }

    /**
     * The giver opening their own link took it back: by its largest output, as [KaspaGiftManager.refresh] reads it, never
     * any output, since whoever opens it picks the outputs and a speck sent to the giver read as "returned". With no
     * amounts, only when every output goes to the giver (iOS 1c54aa68, audit 2026-12-10-2 L8).
     */
    internal fun wentHome(outputs: List<String>, outputAmounts: List<Long>, giver: String): Boolean {
        if (outputs.isEmpty()) return false
        fun paysGiver(address: String) = address.equals(giver, ignoreCase = true)
        if (outputAmounts.size == outputs.size) {
            val largest = outputs.indices.maxByOrNull { outputAmounts[it] } ?: return false
            return paysGiver(outputs[largest])
        }
        return outputs.all(::paysGiver)
    }

    /** What a send to the address this script was spent from was. */
    fun funding(signatureScript: String): ExplorerTxKind? = when (kind(listOf(signatureScript), emptyList(), "")) {
        ExplorerTxKind.GIFT_OPENED, ExplorerTxKind.GIFT_RETURNED -> ExplorerTxKind.GIFT_SENT
        ExplorerTxKind.WAITING_ADDED, ExplorerTxKind.WAITING_HELD -> ExplorerTxKind.WAITING_ADDED
        // a link is only ever made out of the saved ones; the pot is known by its address (iOS 7e0a520b)
        ExplorerTxKind.INVITE_OPENED, ExplorerTxKind.INVITE_RETURNED -> ExplorerTxKind.INVITE_MADE
        else -> null
    }

    /** A signature script's last two pushes: how the contract is spent, and the contract. */
    private fun lastPushes(hex: String): Pair<ByteArray, ByteArray>? {
        val bytes = ExplorerParsing.hexBytes(hex) ?: return null
        fun at(i: Int) = bytes[i].toInt() and 0xff
        var before = ByteArray(0)
        var last = ByteArray(0)
        var i = 0
        while (i < bytes.size) {
            val op = at(i)
            val count = when {
                op in 1..75 -> op.also { i += 1 }
                op == 0x4c && i + 1 < bytes.size -> at(i + 1).also { i += 2 }
                op == 0x4d && i + 2 < bytes.size -> (at(i + 1) or (at(i + 2) shl 8)).also { i += 3 }
                // small numbers (how many invites) are one byte, with nothing after it (iOS 7e0a520b)
                op == 0x00 || op in 0x51..0x60 -> 0.also { i += 1 }
                else -> return null
            }
            if (i + count > bytes.size) return null
            before = last
            last = bytes.copyOfRange(i, i + count)
            i += count
        }
        return if (before.size == 4) before to last else null
    }
}

/**
 * The addresses of this account's own gifts and waiting periods, for any thread: what goes to one is told by what it is,
 * opened or not (iOS 77cb89a5 `OwnCovenants`). Both managers keep it.
 */
object OwnCovenants {
    @Volatile private var gifts: Set<String> = emptySet()
    @Volatile private var rules: Set<String> = emptySet()
    @Volatile private var pot: String? = null

    fun setGifts(addresses: Set<String>) { gifts = addresses }
    fun setRules(addresses: Set<String>) { rules = addresses }

    /** Everyone's invite pot: the same for every account (iOS 7e0a520b). */
    fun setInvites(pot: String?) { this.pot = pot }

    fun kind(outputs: List<String>): ExplorerTxKind? {
        val gifts = gifts
        val rules = rules
        val pot = pot
        if (gifts.isEmpty() && rules.isEmpty() && pot == null) return null
        for (output in outputs) {
            val address = output.lowercase()
            if (address in gifts) return ExplorerTxKind.GIFT_SENT
            if (address in rules) return ExplorerTxKind.WAITING_ADDED
            if (address == pot) return ExplorerTxKind.INVITE_ADDED
        }
        return null
    }
}
