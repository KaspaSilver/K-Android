package com.kachat.app.viewmodels

import com.kachat.app.models.KaPostDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 217f59ed: Repost on a plain repost's row acts on the post it reposted (`repostSubject`). iOS 1d15c7e6: a repost
 *  is drawn as X draws it, the post reposted under "Alice reposted", each post once per list (`presentingReposts`). */
class KaPostRepostSubject1209Test {
    private val none: (KaPostDraft.QuotedRef) -> KaPostDraft.QuotedRef? = { null }

    private fun ref(id: String, text: String = "", pubkey: String? = "pk-$id") =
        KaPostDraft.QuotedRef(remoteId = id, text = text, posterAddress = "kaspa:$id", timestamp = null, posterPubkey = pubkey)

    private fun post(id: String, by: String, text: String = "", quoted: KaPostDraft.QuotedRef? = null, poll: Boolean = false) =
        KaPostDraft(
            text = text, timestamp = 0L, posterAddress = by, remoteId = id, posterPubkey = "pk-$id", quoted = quoted,
            poll = if (poll) KaPostDraft.KaPostPoll(options = listOf("a", "b"), counts = listOf(0, 0), closesAtMs = 0L) else null,
        )

    @Test fun anOrdinaryPostIsItsOwnSubject() {
        assertEquals("p1" to "pk-p1", KaPostsViewModel.repostSubject(post("p1", "kaspa:a", text = "hi"), none))
    }

    @Test fun aQuoteWithWordsIsItsOwnSubject() {
        assertEquals("q1" to "pk-q1", KaPostsViewModel.repostSubject(post("q1", "kaspa:a", text = "look", quoted = ref("p1", "hi")), none))
    }

    @Test fun aPlainRepostStandsForThePostItReposted() {
        assertEquals("p1" to "pk-p1", KaPostsViewModel.repostSubject(post("r1", "kaspa:a", quoted = ref("p1", "hi")), none))
    }

    @Test fun aRepostOfARepostStandsForTheOriginalOnceFound() {
        val middle = ref("r0")
        val origin = ref("p1", "hi")
        val cached: (KaPostDraft.QuotedRef) -> KaPostDraft.QuotedRef? = { if (it.remoteId == "r0") origin else null }
        assertEquals("p1" to "pk-p1", KaPostsViewModel.repostSubject(post("r1", "kaspa:a", quoted = middle), cached))
        // not found yet: the repost it reposted
        assertEquals("r0" to "pk-r0", KaPostsViewModel.repostSubject(post("r1", "kaspa:a", quoted = middle), none))
    }

    @Test fun aPollWithNoWordsIsItsOwnSubject() {
        assertEquals("r1" to "pk-r1", KaPostsViewModel.repostSubject(post("r1", "kaspa:a", quoted = ref("p1", "hi"), poll = true), none))
    }

    private fun present(
        list: List<KaPostDraft>,
        cached: (KaPostDraft.QuotedRef) -> KaPostDraft.QuotedRef? = none,
        originals: Map<String, KaPostDraft> = emptyMap(),
        hidden: Set<String> = emptySet(),
    ) = KaPostsViewModel.presentingReposts(list, originals, cached, isHidden = { it in hidden })

    @Test fun aRepostIsDrawnAsThePostItRepostedUnderTheReposter() {
        val shown = present(listOf(post("r1", "kaspa:a", quoted = ref("p1", "hi")))).single()
        assertEquals("p1", shown.remoteId)
        assertEquals(KaPostDraft.stableId("p1"), shown.id)
        assertEquals("hi", shown.text)
        assertEquals("kaspa:p1", shown.posterAddress)
        assertEquals("kaspa:a", shown.repostedBy?.address)
        assertEquals("r1", shown.repostedBy?.repostId)
    }

    @Test fun eachPostShowsOnceWhereItLastAppeared() {
        val list = listOf(
            post("r2", "kaspa:a", quoted = ref("p1", "hi")),
            post("r1", "kaspa:A", quoted = ref("p1", "hi")),
            post("r3", "kaspa:b", quoted = ref("p1", "hi")),
            post("q1", "kaspa:a", text = "my words", quoted = ref("p1", "hi")),
            post("p1", "kaspa:c", text = "hi"),
        )
        val shown = present(list)
        // the newest repost stands for the post; the other reposts and the post itself further down go; a quote with
        // words stays a quote card
        assertEquals(listOf("p1", "q1"), shown.map { it.remoteId })
        assertEquals("kaspa:a", shown[0].repostedBy?.address)
        assertNull(shown[1].repostedBy)
    }

    @Test fun theListsOwnCopyIsUsedThenTheFetchedOne() {
        val own = post("p1", "kaspa:c", text = "hi").copy(likes = 7)
        assertEquals(7, present(listOf(post("r1", "kaspa:a", quoted = ref("p1", "hi")), own)).single().likes)
        val fetched = post("p1", "kaspa:c", text = "hi").copy(likes = 3)
        val shown = present(listOf(post("r1", "kaspa:a", quoted = ref("p1", "hi"))), originals = mapOf("p1" to fetched)).single()
        assertEquals(3, shown.likes)
        assertEquals("kaspa:a", shown.repostedBy?.address)
    }

    @Test fun aRepostOfARepostWaitsForItsPostThenFolds() {
        val origin = ref("p1", "hi")
        val cached: (KaPostDraft.QuotedRef) -> KaPostDraft.QuotedRef? = { if (it.remoteId == "r0") origin else null }
        val list = listOf(
            post("r2", "kaspa:a", quoted = ref("r0")),
            post("r1", "kaspa:b", quoted = ref("p1", "hi")),
        )
        assertEquals(listOf("r2", "p1"), present(list).map { it.remoteId })
        val folded = present(list, cached)
        assertEquals(listOf("p1"), folded.map { it.remoteId })
        assertEquals("kaspa:a", folded.single().repostedBy?.address)
    }

    @Test fun aRepostOfAHiddenAuthorsPostGoes() {
        assertTrue(present(listOf(post("r1", "kaspa:a", quoted = ref("p1", "hi"))), hidden = setOf("kaspa:p1")).isEmpty())
    }

    @Test fun aPresentedRowIsNotARepostAgainAndRepostsActOnThePost() {
        val shown = present(listOf(post("r1", "kaspa:a", quoted = ref("p1", "hi")))).single()
        assertFalse(KaPostsViewModel.isPlainRepost(shown))
        assertEquals("p1" to "pk-p1", KaPostsViewModel.repostSubject(shown, none))
        // drawing it again changes nothing
        assertEquals(listOf(shown), present(listOf(shown)))
    }
}
