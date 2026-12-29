package com.kachat.app

import com.kachat.app.models.KaPostDraft
import com.kachat.app.services.AddressBookManager
import com.kachat.app.services.KaPostsScheduledStore
import com.kachat.app.services.TextBeforeEdit
import com.kachat.app.services.kachatnames.Builder
import com.kachat.app.services.kachatnames.KachatNames.Codec
import com.kachat.app.services.kachatnames.Env
import com.kachat.app.services.kachatnames.KachatNames
import com.kachat.app.services.kachatnames.Mass
import com.kachat.app.services.kachatnames.Outpoint
import com.kachat.app.services.kachatnames.Tx
import com.kachat.app.services.kachatnames.TxInput
import com.kachat.app.services.kachatnames.TxOutput
import com.kachat.app.services.kachatnames.UtxoEntry
import com.kachat.app.ui.components.PanelFit
import com.kachat.app.ui.openChatRoutes
import com.kachat.app.ui.screens.KaPostDraftStore
import com.kachat.app.ui.screens.SharedTextLimit
import com.kachat.app.ui.screens.StarterTipsRules
import com.kachat.app.ui.screens.PublicChatRoutes
import com.kachat.app.ui.screens.tokens.BuyKaspaOffer
import com.kachat.app.ui.screens.tokens.isTrestlyCardPurchasePath
import com.kachat.app.util.GroupCipher
import com.kachat.app.viewmodels.KaPostsViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iPhone 38e3570e, "Fix the December 28 audit's findings": the rules it brought, one by one. */
class Ios38e3PortTest {

    // Removed from a group (M10)

    private val adminKey = ByteArray(32) { 7 }
    private val adminPub = com.kachat.app.util.Schnorr.publicKeyXOnly(adminKey)
    private val groupId = ByteArray(32) { it.toByte() }
    private val member = "kaspa:QZmember"

    @Test
    fun `a removal notice is signed by the admin for one member of one group`() {
        val signed = GroupCipher.buildSignedRemovedPayload(groupId, 4, member, adminPub, adminKey)
        assertEquals("kaspa:qzmember", signed.member)
        val read = GroupCipher.removedPayloadFromJson(GroupCipher.removedPayloadToJson(signed))
        assertEquals(signed, read)
        assertTrue(GroupCipher.verifyRemovedPayload(read!!))
        assertFalse(GroupCipher.verifyRemovedPayload(signed.copy(member = "kaspa:qzother")))
        assertFalse(GroupCipher.verifyRemovedPayload(signed.copy(epoch = 5)))
        assertFalse(GroupCipher.verifyRemovedPayload(signed.copy(groupId = signed.groupId.dropLast(2))))
        assertFalse(GroupCipher.verifyRemovedPayload(signed.copy(sig = "zz")))
        assertNull(GroupCipher.removedPayloadFromJson("""{"type":"gctl_removed","v":1}"""))
    }

    // Username fees (M5)

    private val script = Codec.p2pkScript(ByteArray(32) { 2 })
    private fun commit(value: Long): Pair<Tx, List<UtxoEntry>> = Tx(
        inputs = listOf(TxInput(Outpoint(ByteArray(32) { 1 }, 0), ByteArray(66), 0, 10)),
        outputs = listOf(TxOutput(value = value, script = script)),
        lockTime = 0,
        payload = ByteArray(0),
    ) to listOf(UtxoEntry(amount = 100 * KachatNames.SOMPI_PER_KAS, script = script, blockDaaScore = 1))

    @Test
    fun `a small commit pays for its storage mass on a busy network only`() {
        val (tx, entries) = commit(20_000_000L)
        // a quiet network: as before
        assertEquals(Mass.networkFee(tx, KachatNames.MIN_FEERATE), Mass.networkFee(tx, entries, KachatNames.MIN_FEERATE))
        val busy = KachatNames.MIN_FEERATE * 2
        assertTrue(Mass.networkFee(tx, entries, busy) > Mass.networkFee(tx, busy))
        // storage alone never brings it past half a Kaspa
        assertEquals(Mass.MAX_STORAGE_FEE, Mass.networkFee(tx, entries, KachatNames.MIN_FEERATE * 50))
    }

    @Test
    fun `a registration never starts far behind the network, whatever the phone's clock says`() {
        val median = 1_800_000_000_000L
        fun env(wall: Long) = Env(me = ByteArray(32) { 2 }, blockDaa = 1, blockTimeMs = median, wallMs = wall)
        // the usual case: the median lags by ~2 min
        assertEquals(median - 48_000, Builder.registerNow(env(median + 132_000)))
        // a clock ahead stays under the median
        assertEquals(median - 1_000, Builder.registerNow(env(median + 86_400_000)))
        // one days slow used to shorten the year paid for
        assertEquals(median - 600_000, Builder.registerNow(env(median - 3 * 86_400_000L)))
    }

    // Posts

    private fun post(remoteId: String?, likes: Int = 0, replies: Int = 0, comments: List<KaPostDraft> = emptyList(), parent: String? = null) =
        KaPostDraft(text = "x", timestamp = 1, posterAddress = "kaspa:qa", remoteId = remoteId, likes = likes, remoteReplyCount = replies, comments = comments, parentRemoteId = parent)

    @Test
    fun `a post made this session takes the reload's counts`() {
        val mine = post("tx1")
        val unsent = post(null)
        val updated = KaPostsViewModel.refreshedFrom(listOf(post("tx1", likes = 4, replies = 2)), listOf(mine, unsent)) { false }
        assertNotNull(updated)
        assertEquals(4, updated!![0].likes)
        assertEquals(2, updated[0].remoteReplyCount)
        assertEquals(mine.id, updated[0].id)
        assertEquals(unsent, updated[1])
        // nothing said about it: nothing to redraw
        assertNull(KaPostsViewModel.refreshedFrom(listOf(post("tx9", likes = 4)), listOf(mine)) { false })
        // a vote of ours still going out keeps its count
        assertEquals(0, KaPostsViewModel.refreshedFrom(listOf(post("tx1", likes = 4, replies = 2)), listOf(mine)) { true }!![0].likes)
    }

    @Test
    fun `a deleted reply lowers its post's count when the count had it`() {
        val reply = post("r1", parent = "tx1")
        assertEquals(1, KaPostsViewModel.withoutOneReply(post("tx1", replies = 2, comments = listOf(reply))).remoteReplyCount)
        // the count hadn't caught up with the replies on screen: it's right without this one
        assertEquals(1, KaPostsViewModel.withoutOneReply(post("tx1", replies = 1, comments = listOf(reply, post("r2")))).remoteReplyCount)
        assertEquals(0, KaPostsViewModel.withoutOneReply(post("tx1")).remoteReplyCount)
    }

    @Test
    fun `a poll's draft keeps its options and hours, and older drafts still read`() {
        val read = KaPostDraftStore.parse(
            """[{"id":"a","text":"Which?","threadSegments":[],"pollOptions":["one",""],"pollHours":72,"savedAt":5},{"id":"b","text":"plain","threadSegments":[],"savedAt":4}]""",
        ).items
        assertEquals(listOf("one", ""), read[0].pollOptions)
        assertEquals(72, read[0].pollHours)
        assertNull(read[1].pollOptions)
        assertNull(read[1].pollHours)
    }

    @Test
    fun `a rejected scheduled post nothing is known about is looked at again for an hour`() {
        val at = 1_000_000L
        assertTrue(KaPostsScheduledStore.looksAgain(null, at, at + 3_599_999))
        assertFalse(KaPostsScheduledStore.looksAgain(null, at, at + 3_600_000))
        assertFalse(KaPostsScheduledStore.looksAgain(false, at, at))
        assertFalse(KaPostsScheduledStore.looksAgain(true, at, at))
    }

    // The action panel (M15)

    @Test
    fun `names take two lines at large text only when every choice still fits`() {
        val room = PanelFit.height(5, 0, 44f, 7f) + 60f
        assertEquals(PanelFit.Fit(7f, scrolls = false, nameLines = 2), PanelFit.of(5, 0, 44f, room, wholeNames = 60f))
        assertEquals(PanelFit.Fit(7f, scrolls = false), PanelFit.of(5, 0, 44f, room, wholeNames = 61f))
        assertEquals(PanelFit.Fit(7f, scrolls = false), PanelFit.of(5, 0, 44f, room))
    }

    // Nothing over an open chat, nor while typing

    @Test
    fun `the opening questions wait for an open chat and for typing`() {
        fun free(chatOpen: Boolean, typing: Boolean) = StarterTipsRules.screenIsFree(
            windowFocused = true, panelUp = false, accountMenuUp = false, presentedRoute = false, presentedCover = false, chatOpen = chatOpen, typing = typing,
        )
        assertTrue(free(chatOpen = false, typing = false))
        assertFalse(free(chatOpen = true, typing = false))
        assertFalse(free(chatOpen = false, typing = true))
        assertEquals(setOf("chat/{contactId}?paymentMode={paymentMode}", "group_chat/{groupId}", PublicChatRoutes.ROOM), openChatRoutes)
    }

    // Other screens

    @Test
    fun `testnet keeps Buy Kaspa only while mainnet has one of K's own`() {
        assertFalse(BuyKaspaOffer.offersBuying(isTestnet = true, nativeExchanges = false, cardOffered = false, cryptoOffered = false))
        assertTrue(BuyKaspaOffer.offersBuying(isTestnet = true, nativeExchanges = true, cardOffered = false, cryptoOffered = false))
        assertFalse(BuyKaspaOffer.offersBuying(isTestnet = false, nativeExchanges = true, cardOffered = false, cryptoOffered = false))
        assertTrue(BuyKaspaOffer.offersBuying(isTestnet = false, nativeExchanges = false, cardOffered = false, cryptoOffered = true))
    }

    @Test
    fun `Trestly's card purchase is known under any language`() {
        for (path in listOf("/buy", "/buy/", "/Buy/x", "/de/buy", "/pt/buy/usd", "/buy-api/session", "/de/buy-api")) assertTrue(path, isTrestlyCardPurchasePath(path))
        for (path in listOf(null, "", "/", "/de", "/swap", "/buyers", "/pool/buy", "/de/swap/buy")) assertFalse("$path", isTrestlyCardPurchasePath(path))
    }

    @Test
    fun `adding a saved address again keeps its note`() {
        assertEquals("rent", AddressBookManager.noteToSave(opened = false, typed = " ", saved = "rent"))
        assertEquals("new", AddressBookManager.noteToSave(opened = false, typed = "new", saved = "rent"))
        assertEquals("", AddressBookManager.noteToSave(opened = true, typed = "", saved = "rent"))
        assertEquals("", AddressBookManager.noteToSave(opened = false, typed = "", saved = null))
    }

    @Test
    fun `shared text is cut at 2,000 characters, never through one`() {
        assertNull(SharedTextLimit.cut("a".repeat(2_000)))
        assertEquals(2_000, SharedTextLimit.cut("a".repeat(2_001))!!.length)
        // each of these is two UTF-16 units and one character
        val faces = "\uD83D\uDE00"
        assertNull(SharedTextLimit.cut(faces.repeat(1_500)))
        assertEquals(faces.repeat(2_000), SharedTextLimit.cut(faces.repeat(2_100)))
    }

    @Test
    fun `what was typed before an edit comes back once, to its own chat`() {
        TextBeforeEdit.keep("half a word", "me", "chat1")
        assertEquals("", TextBeforeEdit.take("me", "chat2"))
        assertEquals("", TextBeforeEdit.take("other", "chat1"))
        assertEquals("half a word", TextBeforeEdit.take("me", "chat1"))
        assertEquals("", TextBeforeEdit.take("me", "chat1"))
    }
}
