package com.kachat.app.ui.screens.covenants

import com.kachat.app.services.covenants.KaspaGiftState

/** What Invites' screens show when (iOS 7e0a520b InviteViews.swift). Pure, for tests. */
internal object InviteRules {
    /** What Invites has at the bottom (iOS `InvitesView.bottom`). */
    enum class Bottom { GET_USERNAME, ADD_TO_POT, INVITE }

    fun bottom(isLoaded: Boolean, hasUsername: Boolean, savedCount: Int, potIsLow: Boolean): Bottom = when {
        isLoaded && !hasUsername && savedCount == 0 -> Bottom.GET_USERNAME
        // the same thing out of one's own Kaspa, which needs no pot
        isLoaded && potIsLow -> Bottom.ADD_TO_POT
        else -> Bottom.INVITE
    }

    /** The big number: "…" until it's known, unless some are known to be there already. */
    fun readyText(isLoaded: Boolean, readyCount: Int): String = if (isLoaded || readyCount > 0) "$readyCount" else "…"

    /** What follows "Each gives someone new…" under the number (iOS `InvitesView.line`). */
    enum class ReadyMore { NOTHING, OWN_A_USERNAME, NEXT_ONE }

    fun readyMore(isLoaded: Boolean, hasUsername: Boolean, savedCount: Int, nextDate: Long?): ReadyMore = when {
        !isLoaded -> ReadyMore.NOTHING
        !hasUsername && savedCount == 0 -> ReadyMore.OWN_A_USERNAME
        nextDate == null -> ReadyMore.NOTHING
        else -> ReadyMore.NEXT_ONE
    }

    /** When a link nobody opened goes back to the pot: [linkBackDaa] is in DAA scores, ten a second (iOS `InviteText.line`). */
    fun backToPotAt(createdAt: Long, linkBackDaa: Long): Long = createdAt + linkBackDaa * 100L

    /** One's own can be cancelled while it waits, once its link is known. */
    fun canCancel(state: KaspaGiftState, hasLink: Boolean): Boolean = state is KaspaGiftState.Waiting && hasLink

    /** What an invite link's page has at the bottom (iOS `InviteOpenView`). */
    enum class OpenBottom { OPEN, SAY_HI, CLOSE }

    fun openBottom(state: KaspaGiftState, isOwn: Boolean, isOurs: Boolean, isNotNew: Boolean = false): OpenBottom = when {
        // an account holding a username isn't new (iOS fb6829bf `isNotNew`)
        state is KaspaGiftState.Waiting && !isOwn && !isNotNew -> OpenBottom.OPEN
        isOurs -> OpenBottom.SAY_HI
        else -> OpenBottom.CLOSE
    }

    /** Seconds to the next look at a link: every few while one on its way could land; a dead link isn't asked about for
     *  ever. [looks] counts the looks so far, this one included. */
    fun openWaitSeconds(state: KaspaGiftState, looks: Long): Long =
        if (state == KaspaGiftState.Unknown || state == KaspaGiftState.Empty) minOf(60L, if (looks < 10) 3L else looks * 2) else 15L
}
