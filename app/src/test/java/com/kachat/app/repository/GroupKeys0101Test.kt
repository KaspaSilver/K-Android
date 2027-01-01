package com.kachat.app.repository

import com.google.gson.Gson
import com.kachat.app.models.ChatHistoryArchiveGroup
import com.kachat.app.services.GroupBag
import com.kachat.app.util.GroupCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 02665da9 (audit 2027-01-01): an epoch with two roots opens both's messages, and an archive's group adds to the one here. */
class GroupKeys0101Test {
    private fun root(n: Int) = "%02x".format(n).repeat(32)
    private fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private val groupId = ByteArray(32) { 7 }

    private fun bag(epoch: Long = 3, root: Int = 1, seed: String? = null, previous: Map<Long, String>? = null, version: Long? = null) = GroupBag(
        groupId = "07".repeat(32), groupSeed = seed, groupRootEpoch = root(root), blindingKey = root(9), currentEpoch = epoch,
        deviceId = "device", msgCounter = 5, previousRoots = previous, rosterVersion = version,
    )

    private fun archived(epoch: Long = 3, root: Int? = 1, previous: Map<Long, String>? = null) = ChatHistoryArchiveGroup(
        groupId = "07".repeat(32), name = "Group", isAdmin = false, adminAddress = null, adminSigningPub = null, groupSeed = "seed",
        groupRootEpoch = root?.let(::root), blindingKey = root(9), currentEpoch = epoch, previousRoots = previous, members = emptyList(),
    )

    @Test
    fun `another root of an epoch is kept once, the newest few`() {
        val bag = bag(previous = mapOf(2L to root(2)))
        assertNull(bag.withReplacedRoot("", 3))
        assertNull(bag.withReplacedRoot(root(1), 3))
        assertNull(bag.withReplacedRoot(root(2), 2))
        var kept = bag.withReplacedRoot(root(20), 3)!!
        assertEquals(listOf(root(20)), kept.replacedRoots?.get(3))
        assertNull(kept.withReplacedRoot(root(20), 3))
        for (n in 21..25) kept = kept.withReplacedRoot(root(n), 3)!!
        assertEquals((22..25).map(::root), kept.replacedRoots?.get(3))
        // the key of an earlier epoch is another epoch's to keep
        assertEquals(listOf(root(1)), kept.withReplacedRoot(root(1), 2)?.replacedRoots?.get(2))
    }

    @Test
    fun `replaced roots survive being saved, and a bag from before them reads`() {
        val gson = Gson()
        val kept = bag().withReplacedRoot(root(4), 3)!!
        assertEquals(kept, gson.fromJson(gson.toJson(kept), GroupBag::class.java))
        assertNull(gson.fromJson(gson.toJson(bag()), GroupBag::class.java).replacedRoots)
    }

    @Test
    fun `a message under either root of its epoch opens`() {
        val sender = ByteArray(32) { 3 }
        val id = ByteArray(16) { 4 }
        fun sealed(n: Int) = GroupCipher.encryptMessage("hi $n", bytes(root(n)), groupId, 3L, sender, id)
        val kept = bag().withReplacedRoot(root(4), 3)!!
        fun open(sealed: ByteArray, epoch: Long = 3) = openGroupMessage(sealed, listOf(bytes(root(1))), kept, groupId, epoch, sender, id)
        assertEquals("hi 1", open(sealed(1)))
        assertEquals("hi 4", open(sealed(4)))
        assertNull(open(sealed(5)))
        assertNull(open(sealed(4), epoch = 2))
    }

    @Test
    fun `an archive's newer keys are taken, and this phone's own kept beside them`() {
        val existing = bag(epoch = 3, root = 1, previous = mapOf(2L to root(2)))
        val next = bagFromArchive(existing, archived(epoch = 5, root = 5, previous = mapOf(4L to root(4))), isHeld = true) { "new" }!!
        assertEquals(5L, next.currentEpoch)
        assertEquals(root(5), next.groupRootEpoch)
        assertEquals(mapOf(2L to root(2), 3L to root(1), 4L to root(4)), next.previousRoots)
        assertEquals("device", next.deviceId)
        assertEquals(0L, next.msgCounter)
    }

    @Test
    fun `this phone's newer keys stay, and the archive's older ones are added`() {
        val existing = bag(epoch = 6, root = 6, version = 9)
        val archive = archived(epoch = 5, root = 5, previous = mapOf(4L to root(4)))
        assertTrue(keepsOwnGroupKeys(existing, archive))
        val next = bagFromArchive(existing, archive, isHeld = true) { "new" }!!
        assertEquals(6L, next.currentEpoch)
        assertEquals(root(6), next.groupRootEpoch)
        assertEquals(mapOf(4L to root(4), 5L to root(5)), next.previousRoots)
        assertEquals(5L, next.msgCounter)
        assertEquals(9L, next.rosterVersion)
        // keys without their group: its saved version would refuse the chain's newer members
        assertNull(bagFromArchive(existing, archive, isHeld = false) { "new" }!!.rosterVersion)
    }

    @Test
    fun `two roots for one epoch keep both`() {
        val next = bagFromArchive(bag(epoch = 3, root = 1), archived(epoch = 3, root = 8), isHeld = true) { "new" }!!
        assertEquals(root(1), next.groupRootEpoch)
        assertEquals(listOf(root(8)), next.replacedRoots?.get(3))
    }

    @Test
    fun `a group new here is made from the archive, one without keys isn't`() {
        assertFalse(keepsOwnGroupKeys(null, archived()))
        val made = bagFromArchive(null, archived(), isHeld = false) { "new" }
        assertNotNull(made)
        assertEquals("new", made?.deviceId)
        assertEquals("seed", made?.groupSeed)
        assertNull(bagFromArchive(null, archived(root = null), isHeld = false) { "new" })
    }
}
