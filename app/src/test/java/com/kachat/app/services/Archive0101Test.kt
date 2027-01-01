package com.kachat.app.services

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.kachat.app.models.ChatArchiveSides
import com.kachat.app.models.ChatHistoryArchiveEdit
import com.kachat.app.models.ChatHistoryArchiveGroup
import com.kachat.app.models.MessageEditEntity
import com.kachat.app.models.ReactionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 02665da9: an exported archive is quantum-safe (version 2), and carries edits and reactions. */
class Archive0101Test {
    private val address = "kaspa:me"
    private val key = ByteArray(32) { 1 }

    @Test
    fun `what K writes is version 2, and only its own key opens it`() {
        val sealed = BackupCrypto.encrypt("""{"schemaVersion":1}""", key, address)
        assertEquals(2, BackupCrypto.envelopeVersion(sealed))
        assertTrue(BackupCrypto.isEnvelope(sealed))
        assertFalse(sealed.contains("schemaVersion"))
        assertEquals("""{"schemaVersion":1}""", BackupCrypto.decrypt(sealed, key))
        assertThrows(Exception::class.java) { BackupCrypto.decrypt(sealed, ByteArray(32) { 2 }) }
        // a fresh nonce each time
        assertFalse(sealed == BackupCrypto.encrypt("""{"schemaVersion":1}""", key, address))
    }

    @Test
    fun `a version 1 file still opens, an unknown version doesn't`() {
        val sealed = JsonParser.parseString(BackupCrypto.encrypt("old", key, address)).asJsonObject
        sealed.addProperty("kachatEncryptedBackup", 1)
        assertEquals("old", BackupCrypto.decrypt(sealed.toString(), key))
        sealed.addProperty("kachatEncryptedBackup", 3)
        assertThrows(Exception::class.java) { BackupCrypto.decrypt(sealed.toString(), key) }
    }

    @Test
    fun `only edits and reactions that went out are exported`() {
        fun edit(id: String, status: String) = MessageEditEntity(id, address, address, "new words", "e$id", 5L, contactId = "kaspa:you", deliveryStatus = status)
        fun reaction(id: String, status: String) = ReactionEntity(id, address, address, "x", "r$id", 6L, contactId = "kaspa:you", deliveryStatus = status)
        assertEquals(listOf("a"), ChatArchiveSides.edits(listOf(edit("a", "sent"), edit("b", "failed"), edit("c", "pending")))?.map { it.targetTxId })
        assertEquals(listOf("a"), ChatArchiveSides.reactions(listOf(reaction("a", "sent"), reaction("b", "failed")))?.map { it.targetTxId })
        assertNull(ChatArchiveSides.edits(emptyList()))
        assertNull(ChatArchiveSides.reactions(listOf(reaction("b", "failed"))))
    }

    @Test
    fun `an archive's edit takes the place of an older one only`() {
        val edit = ChatHistoryArchiveEdit("a", "words", "e", 10L)
        fun held(at: Long) = MessageEditEntity("a", address, address, "mine", "h", at)
        assertTrue(ChatArchiveSides.isNewer(edit, null))
        assertTrue(ChatArchiveSides.isNewer(edit, held(9L)))
        assertFalse(ChatArchiveSides.isNewer(edit, held(10L)))
        assertFalse(ChatArchiveSides.isNewer(edit, held(11L)))
    }

    @Test
    fun `an older archive's group, without them, still reads`() {
        val group = Gson().fromJson(
            """{"groupId":"g","name":"n","isAdmin":false,"currentEpoch":1,"members":[]}""", ChatHistoryArchiveGroup::class.java
        )
        assertNull(group.edits)
        assertNull(group.reactions)
    }
}
