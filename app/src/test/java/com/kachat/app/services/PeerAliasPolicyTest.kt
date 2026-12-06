package com.kachat.app.services

import com.kachat.app.util.KasiaCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PeerAliasPolicyTest {

    @Test
    fun `the real alias format is accepted`() {
        assertTrue(PeerAliasPolicy.isValid("0123456789ab"))
        repeat(10) { assertTrue(PeerAliasPolicy.isValid(WalletService.generateAlias())) }
    }

    @Test
    fun `a deterministic alias is accepted`() {
        val a = ByteArray(32) { (it + 1).toByte() }
        val b = ByteArray(32) { (it + 7).toByte() }
        val bPub = com.kachat.app.util.Schnorr.publicKeyXOnly(b)
        assertTrue(PeerAliasPolicy.isValid(KasiaCipher.deriveDeterministicAlias(a, bPub, bPub)))
    }

    @Test
    fun `any plausible alias is accepted, as the iPhone's check (iOS f5def5c8)`() {
        assertTrue(PeerAliasPolicy.isValid("0123456789AB"))
        assertTrue(PeerAliasPolicy.isValid("0123456789a"))
        assertTrue(PeerAliasPolicy.isValid("0123456789abc"))
        assertTrue(PeerAliasPolicy.isValid("my-alias_2"))
        assertTrue(PeerAliasPolicy.isValid("a".repeat(32)))
    }

    @Test
    fun `anything else is refused`() {
        assertFalse(PeerAliasPolicy.isValid(null))
        assertFalse(PeerAliasPolicy.isValid(""))
        assertFalse(PeerAliasPolicy.isValid("a".repeat(33)))
        assertFalse(PeerAliasPolicy.isValid(" 0123456789ab"))
        assertFalse(PeerAliasPolicy.isValid("0123456789ab "))
        assertFalse(PeerAliasPolicy.isValid("ab".repeat(2_000)))
        assertFalse(PeerAliasPolicy.isValid("0123456789ab,0123456789ac"))
        assertFalse(PeerAliasPolicy.isValid("alias.with.dots"))
        assertFalse(PeerAliasPolicy.isValid("\u00e9t\u00e9"))
        assertFalse(PeerAliasPolicy.isValid("a/b"))
    }

    @Test
    fun `heal drops bad aliases and keeps the newest few`() {
        val ordered = (0 until 20).map { "%012x".format(it) } + "not an alias"
        val healed = PeerAliasPolicy.heal(emptyList(), ordered, PeerAliasPolicy.MAX_PER_CHAT)
        assertEquals((4 until 20).map { "%012x".format(it) }, healed)
    }

    @Test
    fun `heal keeps an old unordered store that is within the cap`() {
        val legacy = setOf("bbbbbbbbbbbb", "aaaaaaaaaaaa", "X".repeat(5_000))
        val healed = PeerAliasPolicy.heal(legacy, emptyList(), PeerAliasPolicy.MAX_PER_CHAT)
        assertEquals(listOf("aaaaaaaaaaaa", "bbbbbbbbbbbb"), healed)
    }

    @Test
    fun `heal takes old unordered aliases as older than ordered ones, and a repeat keeps its newest place`() {
        val healed = PeerAliasPolicy.heal(setOf("aaaaaaaaaaaa", "cccccccccccc"), listOf("aaaaaaaaaaaa", "bbbbbbbbbbbb"), 2)
        assertEquals(listOf("aaaaaaaaaaaa", "bbbbbbbbbbbb"), healed)
    }

    @Test
    fun `sixteen per chat, as the iPhone (iOS f5def5c8)`() {
        assertEquals(16, PeerAliasPolicy.MAX_PER_CHAT)
        val healed = PeerAliasPolicy.heal(emptyList(), listOf("000000000001", "000000000002", "000000000003"), 2)
        assertEquals(listOf("000000000002", "000000000003"), healed)
    }
}
