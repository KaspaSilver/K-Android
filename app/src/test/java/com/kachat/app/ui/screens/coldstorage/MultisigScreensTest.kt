package com.kachat.app.ui.screens.coldstorage

import com.kachat.app.services.MultisigDraft
import com.kachat.app.util.MultisigPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The keys of a multisig wallet being made, and the order its screen lists addresses in (iOS bbb15042). */
class MultisigScreensTest {
    private val full = MultisigSetupKeys("mine", listOf("ana", "bob"))

    private fun MultisigSetupKeys.scanned(key: String) = adding(key, 3, isPasted = false, isOwn = false)
    private fun MultisigSetupKeys.pasted(key: String, isOwn: Boolean = false) = adding(key, 3, isPasted = true, isOwn = isOwn)

    @Test
    fun `the first key scanned is this person's, the others follow`() {
        val keys = MultisigSetupKeys().scanned("mine").scanned("ana").pasted("bob")
        assertEquals(full, keys)
        assertEquals(listOf("mine", "ana", "bob"), keys.all)
        assertEquals("ana", keys.at(1))
        assertNull(keys.at(3))
    }

    /** Audit 2026-12-03 L5. */
    @Test
    fun `taking this person's key out leaves its own place empty`() {
        val without = full.removing(0)
        assertNull(without.mine)
        assertEquals(listOf("ana", "bob"), without.others)
        assertEquals(full, without.scanned("mine"))
    }

    @Test
    fun `taking a cosigner's key out keeps the others`() {
        assertEquals(MultisigSetupKeys("mine", listOf("bob")), full.removing(1))
        assertEquals(MultisigSetupKeys("mine", listOf("ana")), full.removing(2))
    }

    @Test
    fun `fewer keys than already added drops the last ones`() {
        assertEquals(MultisigSetupKeys("mine", listOf("ana")), full.limited(2))
        assertEquals(full, full.limited(5))
    }

    @Test
    fun `a pasted key is someone else's, unless K knows it or only this person's is missing`() {
        assertEquals(MultisigSetupKeys(null, listOf("ana")), MultisigSetupKeys().pasted("ana"))
        assertEquals(MultisigSetupKeys("mine"), MultisigSetupKeys().pasted("mine", isOwn = true))
        assertEquals(full, MultisigSetupKeys().pasted("ana").pasted("bob").pasted("mine"))
        // full: nothing more
        assertEquals(full, full.pasted("eve"))
        assertEquals(full, full.scanned("eve"))
    }

    @Test
    fun `what's kept of a wallet being made is every key so far`() {
        assertEquals(MultisigDraft(2, 3, "mine", listOf("ana", "bob")), full.draft(2, 3))
        assertNull(MultisigSetupKeys().draft(2, 3))
    }

    @Test
    fun `unused addresses come first, the newest on top, then the used ones by number`() {
        fun row(cosigner: Int, chain: Int, index: Int, sompi: Long? = 0L) =
            MultisigShownAddress(MultisigPlace(cosigner, chain, index), "$cosigner/$chain/$index", sompi)
        val rows = listOf(row(0, 0, 0), row(0, 0, 2), row(1, 1, 3, 5L), row(0, 1, 0, 1L), row(0, 0, 1, 9L), row(0, 0, 3, null))
        assertEquals(
            listOf("0/0/3", "0/0/2", "0/0/0", "0/0/1", "0/1/0", "1/1/3"),
            MultisigShownAddress.sorted(rows) { (it.sompi ?: 0L) > 0L }.map { it.address },
        )
    }
}
