package com.kachat.app.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 953af3a1 (audit 2026-12-21): the quantum-safe group root from the admin's words (M4), and one catch-up on return (B1). */
class GroupAudit1221Test {

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    private val root = ByteArray(32) { (it + 1).toByte() }
    private val groupId = ByteArray(32) { 0xAB.toByte() }
    private val members = listOf("kaspa:qzMember2", "KASPA:QYADMIN1", "kaspa:qxmember3")

    @Test
    fun quantumSafeRootMatchesTheSpec() {
        // HKDF-SHA256(root, salt "kachat-pq-group-root-v1", info gid || u64be(7) || SHA256(sorted lowercase joined "\n")),
        // worked out apart from this code (Python hmac/hashlib, RFC 5869)
        assertEquals(
            "0c4790af92be0dcdc4443ae6affd7d5c24cb27bde794663e312b0d52b2543791",
            hex(quantumSafeGroupRoot(root, groupId, 7L, members)),
        )
    }

    @Test
    fun quantumSafeRootIgnoresOrderAndCaseButNotTheRosterOrEpoch() {
        val one = quantumSafeGroupRoot(root, groupId, 7L, members)
        assertEquals(hex(one), hex(quantumSafeGroupRoot(root, groupId, 7L, members.reversed().map { it.uppercase() })))
        assertNotEquals(hex(one), hex(quantumSafeGroupRoot(root, groupId, 8L, members)))
        assertNotEquals(hex(one), hex(quantumSafeGroupRoot(root, groupId, 7L, members.drop(1))))
    }

    private val now = 10_000_000L

    @Test
    fun aPassThatHasNotBegunReadingCoversEveryRequest() {
        assertTrue(groupCatchUpCovers("a", null, null, "a", recent = false, active = false, nowMs = now))
        assertFalse(groupCatchUpCovers("b", null, null, "a", recent = false, active = true, nowMs = now))
    }

    @Test
    fun aPassThatBeganReadingCoversOnlyARecentRequestWhileActive() {
        val readAt = now - 5_000L
        assertFalse(groupCatchUpCovers("a", readAt, null, "a", recent = false, active = true, nowMs = now))
        assertFalse(groupCatchUpCovers("a", readAt, null, "a", recent = true, active = false, nowMs = now))
        assertTrue(groupCatchUpCovers("a", readAt, null, "a", recent = true, active = true, nowMs = now))
        assertFalse(groupCatchUpCovers("a", now - CATCH_UP_COVERS_MS, null, "a", recent = true, active = true, nowMs = now))
    }

    @Test
    fun aFinishedPassCoversARecentRequestForItsWalletOnly() {
        val last = "a" to now - 1_000L
        assertTrue(groupCatchUpCovers(null, null, last, "a", recent = true, active = true, nowMs = now))
        assertFalse(groupCatchUpCovers(null, null, last, "b", recent = true, active = true, nowMs = now))
        assertFalse(groupCatchUpCovers(null, null, last, "a", recent = false, active = true, nowMs = now))
    }

    @Test
    fun theEpochWindowTopNeverOverflows() {
        assertEquals(12L, GroupsAwaitingRoot.top(4L))
        assertEquals(Long.MAX_VALUE, GroupsAwaitingRoot.top(Long.MAX_VALUE - 3))
    }
}
