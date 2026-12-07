package com.kachat.app.viewmodels

import com.kachat.app.models.KaPostDraft
import com.kachat.app.services.KaPostsLiveChainFeed
import com.kachat.app.services.KaPostsService
import com.kachat.app.services.publicchats.PublicChatLink
import com.kachat.app.services.publicchats.PublicChatSettings
import com.kachat.app.ui.screens.KaPostComposerDrafts
import com.kachat.app.util.KaPostsProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** Posts, rooms and KAS price items from iOS bf7867f7 and 65001a63 (the 2026-12-07 audits). */
class Ios65a0PostsRoomsPriceTest {

    // KAS price: the flipped big number falls back to the chart's newest point (iOS bf7867f7)

    @Test
    fun `flipped price is the live one, else the series' newest point`() {
        val series = listOf(1_000L to 0.0000010, 2_000L to 0.0000012)
        assertEquals(0.0000015, PortfolioViewModel.alternatePriceOrNewestPoint(0.0000015, series)!!, 0.0)
        assertEquals(0.0000012, PortfolioViewModel.alternatePriceOrNewestPoint(null, series)!!, 0.0)
        assertNull(PortfolioViewModel.alternatePriceOrNewestPoint(null, emptyList()))
    }

    // Rooms: each room's own indexer per account (audit 2026-12-07 L3)

    @Test
    fun `room indexer overrides are keyed per account and network`() {
        assertEquals("broadcast_indexer_overrides_kaspa:qabc", PublicChatSettings.walletOverridesKeyName("kaspa:QABC", testnet = false))
        assertEquals(
            "broadcast_indexer_overrides.testnet_kaspatest:qabc",
            PublicChatSettings.walletOverridesKeyName("kaspatest:qabc", testnet = true),
        )
        assertNotEquals(
            PublicChatSettings.walletOverridesKeyName("kaspa:qa", false),
            PublicChatSettings.walletOverridesKeyName("kaspa:qb", false),
        )
    }

    @Test
    fun `room overrides encode and parse back`() {
        val map = mapOf("kaspa" to "https://a.example", "rust" to "https://b.example")
        assertEquals(map, PublicChatSettings.parseOverrides(PublicChatSettings.encodeOverrides(map)))
    }

    // Rooms: Create goes through the link's own gate (audit 2026-12-07 M10)

    @Test
    fun `create takes hash names as the room its share link names and refuses what a link can't carry`() {
        assertEquals("foo", PublicChatLink.normalizeAndValidateChannel("#foo"))
        assertNull(PublicChatLink.normalizeAndValidateChannel("a/b"))
        assertNull(PublicChatLink.normalizeAndValidateChannel("who@where"))
        assertNull(PublicChatLink.normalizeAndValidateChannel("say\"hi\""))
    }

    // Posts: live edits and the open post's pin (iOS 65001a63)

    private val t0 = 1_700_000_000_000L

    private fun post(
        text: String = "first",
        editedAt: Long? = null,
        likes: Int = 0,
        status: KaPostDraft.Delivery = KaPostDraft.Delivery.SENT,
        pendingDeletion: Boolean = false,
        comments: List<KaPostDraft> = emptyList(),
    ) = KaPostDraft(
        id = "p1", text = text, timestamp = t0, posterAddress = "kaspa:qa", remoteId = "tx1",
        editedAt = editedAt, likes = likes, deliveryStatus = status, pendingDeletion = pendingDeletion, comments = comments,
    )

    private fun edit(text: String, at: Long) = KaPostsLiveChainFeed.LiveEdit(KaPostsProtocol.b64(text), listOf("02ab"), at)

    @Test
    fun `a live edit lands inside the window and only when newer`() {
        val edited = KaPostsViewModel.applyLiveEdit(edit("second", t0 + 60_000), post())!!
        assertEquals("second", edited.text)
        assertEquals(t0 + 60_000, edited.editedAt)
        assertEquals(listOf("02ab"), edited.mentionedPubkeys)
        // past the window, before the post, or no newer than the text shown
        assertNull(KaPostsViewModel.applyLiveEdit(edit("late", t0 + KaPostsService.EDIT_WINDOW_MS + 1), post()))
        assertNull(KaPostsViewModel.applyLiveEdit(edit("early", t0 - 1), post()))
        assertNull(KaPostsViewModel.applyLiveEdit(edit("old", t0 + 10), post(editedAt = t0 + 20)))
    }

    @Test
    fun `a pin takes fresh counts and a newer edit but keeps its replies`() {
        val reply = post().copy(id = "r1", remoteId = "tx2")
        val pin = post(likes = 1, comments = listOf(reply))
        val fresh = post(text = "edited", editedAt = t0 + 5, likes = 7).copy(reposts = 3, bookmarkedByMe = true)
        val refreshed = KaPostsViewModel.refreshedPin(pin, fresh, voting = false)
        assertEquals(7, refreshed.likes)
        assertEquals(3, refreshed.reposts)
        assertEquals(true, refreshed.bookmarkedByMe)
        assertEquals("edited", refreshed.text)
        assertEquals(listOf(reply), refreshed.comments)
        // a vote still going out keeps its counts
        assertEquals(1, KaPostsViewModel.refreshedPin(pin, fresh, voting = true).likes)
        // an older edit leaves the text
        assertEquals("first", KaPostsViewModel.refreshedPin(post(editedAt = t0 + 9), fresh, voting = false).text)
    }

    @Test
    fun `a pin not sent or being deleted is left as it is`() {
        val fresh = post(likes = 9)
        val pending = post(status = KaPostDraft.Delivery.PENDING)
        assertSame(pending, KaPostsViewModel.refreshedPin(pending, fresh, voting = false))
        val deleting = post(pendingDeletion = true)
        assertSame(deleting, KaPostsViewModel.refreshedPin(deleting, fresh, voting = false))
    }

    // Posts: a route keeps every composer's draft, once (audit 2026-12-07 M13)

    @Test
    fun `every composer keeps its draft once per route`() {
        var first = 0
        var second = 0
        val a = KaPostComposerDrafts.Keeper { first++ }
        val b = KaPostComposerDrafts.Keeper { second++ }
        KaPostComposerDrafts.register(a)
        KaPostComposerDrafts.register(b)
        KaPostComposerDrafts.keepAll()
        // Posts' and Profile's screens both hear the route: the second finds none left
        KaPostComposerDrafts.keepAll()
        assertEquals(1, first)
        assertEquals(1, second)
        // one closed meanwhile is never called
        val c = KaPostComposerDrafts.Keeper { first++ }
        KaPostComposerDrafts.register(c)
        KaPostComposerDrafts.unregister(c)
        KaPostComposerDrafts.keepAll()
        assertEquals(1, first)
    }
}
