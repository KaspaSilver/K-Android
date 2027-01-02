package com.kachat.app.services

import com.kachat.app.models.PendingGroupInvite
import com.kachat.app.util.GroupCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Audit 2026-12-05 M4: held group invites stay small. */
class GroupInviteLimitsTest {

    private val member = "kaspa:qypr5w2t6s0hzvxtnjxpg9myp4e8s3k6sqk7fz0v5gcf4yquffsj6kgqgl0lmyk"

    private fun root(
        epoch: Long,
        groupId: String = "aa".repeat(32),
        name: String = "Friends",
        members: List<String> = List(5) { member },
    ) = GroupCipher.GroupRootPayload(
        groupId = groupId,
        epoch = epoch,
        groupRootEpoch = "11".repeat(32),
        blindingKey = "22".repeat(32),
        adminSigningPub = "33".repeat(32),
        members = members,
        name = name,
        sig = "44".repeat(64),
    )

    private fun invite(vararg roots: GroupCipher.GroupRootPayload, invitedAt: Long = 1L, rejected: Boolean? = null) =
        PendingGroupInvite(adminAddress = member, invitedAt = invitedAt, roots = roots.toList(), rejected = rejected)

    @Test
    fun `a root the app itself could make fits`() {
        assertTrue(GroupInviteLimits.rootFits(root(1, members = List(50) { member }, name = "N".repeat(200))))
    }

    @Test
    fun `an oversized name or members list does not fit`() {
        assertFalse(GroupInviteLimits.rootFits(root(1, name = "N".repeat(GroupInviteLimits.MAX_FIELD_BYTES + 1))))
        assertFalse(GroupInviteLimits.rootFits(root(1, members = List(GroupInviteLimits.MAX_MEMBERS + 1) { member })))
        assertFalse(GroupInviteLimits.rootFits(root(1, members = listOf("k".repeat(GroupInviteLimits.MAX_FIELD_BYTES + 1)))))
    }

    @Test
    fun `the iPhone's limits - 8 roots, 128 members, 256 bytes a field (iOS f5def5c8)`() {
        assertEquals(8, GroupInviteLimits.MAX_ROOTS_PER_INVITE)
        assertEquals(128, GroupInviteLimits.MAX_MEMBERS)
        assertEquals(256, GroupInviteLimits.MAX_FIELD_BYTES)
        assertTrue(GroupInviteLimits.rootFits(root(1, members = List(128) { member }, name = "N".repeat(256))))
    }

    @Test
    fun `a field is measured in bytes, and every key field counts`() {
        // 100 characters of 3 bytes each: 300 bytes
        assertFalse(GroupInviteLimits.rootFits(root(1, name = "\u20ac".repeat(100))))
        assertFalse(GroupInviteLimits.rootFits(root(1, groupId = "a".repeat(257))))
        assertFalse(GroupInviteLimits.rootFits(root(1).copy(sig = "4".repeat(257))))
        assertFalse(GroupInviteLimits.rootFits(root(1).copy(rosterSig = "5".repeat(257))))
        assertTrue(GroupInviteLimits.rootFits(root(1).copy(rosterSig = "55".repeat(64))))
    }

    @Test
    fun `only the newest roots by epoch are kept, oldest first`() {
        val kept = GroupInviteLimits.keptRoots((1L..20L).shuffled(java.util.Random(7)).map { root(it) })
        assertEquals((13L..20L).toList(), kept.map { it.epoch })
    }

    @Test
    fun `an honest store comes back unchanged and as the same instances`() {
        val invites = listOf(invite(root(1), root(2)), invite(root(1, groupId = "bb".repeat(32)), invitedAt = 5L))
        val trimmed = GroupInviteLimits.trim(invites)
        assertFalse(GroupInviteLimits.changed(invites, trimmed))
        assertSame(invites[0], trimmed[0])
        assertSame(invites[1], trimmed[1])
    }

    @Test
    fun `a grown invite is cut back to its newest roots`() {
        val poisoned = invite(*(1L..1_000L).map { root(it) }.toTypedArray())
        val trimmed = GroupInviteLimits.trim(listOf(poisoned))
        assertTrue(GroupInviteLimits.changed(listOf(poisoned), trimmed))
        assertEquals((993L..1_000L).toList(), trimmed.single().roots.map { it.epoch })
    }

    @Test
    fun `an invite left with no root that fits goes`() {
        val bad = invite(root(1, name = "N".repeat(5_000)))
        val good = invite(root(1, groupId = "bb".repeat(32)))
        assertEquals(listOf(good), GroupInviteLimits.trim(listOf(bad, good)))
    }

    @Test
    fun `past the size budget the oldest held invites go, but a declined one stays`() {
        val old = invite(root(1, groupId = "01".repeat(32)), invitedAt = 1L)
        val declined = invite(root(1, groupId = "02".repeat(32)), invitedAt = 0L, rejected = true)
        val newer = invite(root(1, groupId = "03".repeat(32)), invitedAt = 3L)
        val newest = invite(root(1, groupId = "04".repeat(32)), invitedAt = 4L)
        val one = GroupInviteLimits.estimatedChars(newest.roots.single())
        val trimmed = GroupInviteLimits.trim(listOf(old, declined, newer, newest), maxTotalChars = one * 2)
        assertEquals(listOf(declined, newer, newest), trimmed)
    }

    /** Strangers can't use up the room of people you know (iOS e0b9b90f, audit 2027-01-02 M3). */
    @Test
    fun `strangers' invites have limits of their own`() {
        val knows = { address: String -> address.startsWith("friend") }
        val strangers = (1..10).flatMap { s -> List(5) { "stranger$s" } }
        assertTrue(GroupInviteLimits.canHold("new", strangers.dropLast(1), knows))
        assertFalse("fifty strangers' in all", GroupInviteLimits.canHold("new", strangers, knows))
        assertFalse("five from one", GroupInviteLimits.canHold("new", List(5) { "new" }, knows))
        assertTrue(GroupInviteLimits.canHold("friend", strangers + List(49) { "friend" }, knows))
        assertFalse(GroupInviteLimits.canHold("friend", List(50) { "friend" }, knows))
        assertFalse(GroupInviteLimits.canHold("friend", List(200) { "friend$it" }, knows))
        assertTrue("friends' don't count against strangers", GroupInviteLimits.canHold("new", List(100) { "friend$it" }, knows))
    }
}
