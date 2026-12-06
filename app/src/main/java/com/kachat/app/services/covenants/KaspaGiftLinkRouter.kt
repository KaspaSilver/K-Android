package com.kachat.app.services.covenants

import com.kachat.app.services.invites.InviteLink
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A gift link tapped or scanned anywhere, in K or outside it (iOS bbb15042 `KaspaGiftLinkRouter`):
 * kept until K is ready to show it (a new account's first minutes included), in memory only, since
 * it opens the gift. Whoever shows it takes it out. An invite has the same link (iOS 7e0a520b).
 */
object KaspaGiftLinkRouter {
    /** iOS 7e0a520b `KaspaGiftLinkRouter.Link`. Never printed: the link is what opens it. */
    sealed class Link {
        data class Gift(val link: KaspaGiftLink) : Link()
        data class Invite(val link: InviteLink) : Link()
        /** Someone's gift request link (iOS b4ca4a7b `.ask`): someone new asks them for a gift. */
        data class Ask(val link: GiftAskLink) : Link()
    }

    val pending: MutableStateFlow<Link?> = MutableStateFlow(null)
}
