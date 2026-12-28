package com.kachat.app.services

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 9eb1c52b `AddressActivityService.everUsed`: the Kaspa REST API counts every address asked about. */
class AskedAddressesTest {
    private val day = AskedAddresses.UNUSED_GOOD_FOR_MS
    private var now = 1_800_000_000_000L
    private val saved = HashMap<String, Map<String, Long>>()
    private val asked = ArrayList<List<String>>()
    private val used = HashSet<String>()

    private fun a(i: Int) = "kaspa:qq" + "%040d".format(i)
    private fun phone() = AskedAddresses({ saved[it].orEmpty() }, { owner, said -> saved[owner] = HashMap(said) }, { now })

    private fun AskedAddresses.look(
        range: IntRange, owner: String? = "me", partSize: Int = 100, asksAgain: Boolean = false, failsAt: Int = -1,
    ) = runBlocking {
        asked.clear()
        everUsed(range.map(::a), owner, partSize, asksAgain) { part ->
            if (asked.size == failsAt) return@everUsed null
            asked += part
            part.filter { it in used }.associateWith { 0L }
        }
    }

    @Test
    fun `the second look asks the server nothing`() {
        used += a(7)
        val phone = phone()
        val first = phone.look(0..249)!!
        assertEquals(setOf(a(7)), first.used)
        assertFalse(first.isFromMemory)
        assertEquals(listOf(100, 100, 50), asked.map { it.size })
        val second = phone.look(0..249)!!
        assertEquals(setOf(a(7)), second.used)
        assertTrue(second.isFromMemory)
        assertTrue(asked.isEmpty())
        // nor after K was closed: it's kept for the account
        assertEquals(setOf(a(7)), phone().look(0..249)!!.used)
        assertTrue(asked.isEmpty())
        // another account's phone memory is its own
        assertFalse(phone().look(0..9, owner = "you")!!.isFromMemory)
    }

    @Test
    fun `used is for good, never used for a day`() {
        used += a(1)
        phone().look(0..1)
        now += day - 1
        phone().look(0..1)
        assertTrue(asked.isEmpty())
        now += 1
        val later = phone().look(0..1)!!
        assertEquals(listOf(listOf(a(0))), asked)
        assertEquals(setOf(a(1)), later.used)
        assertFalse(later.isFromMemory)
        // a clock set back: a time still to come says nothing
        now -= 2 * day
        phone().look(0..1)
        assertEquals(listOf(listOf(a(0))), asked)
    }

    @Test
    fun `a refusal halfway keeps the part that was answered`() {
        used += a(3)
        assertNull(phone().look(0..249, failsAt = 1))
        val again = phone().look(0..249)!!
        assertEquals(listOf(100, 50), asked.map { it.size })
        assertEquals(setOf(a(3)), again.used)
        assertTrue(again.isFromMemory)
    }

    @Test
    fun `an import asks again about what was never used`() {
        used += a(0)
        val phone = phone()
        phone.look(0..2)
        used += a(1)
        val import = phone.look(0..2, asksAgain = true)!!
        assertEquals(listOf(listOf(a(1), a(2))), asked)
        assertEquals(setOf(a(0), a(1)), import.used)
        assertFalse(import.isFromMemory)
    }

    @Test
    fun `without an account it is remembered only while K runs`() {
        val phone = phone()
        phone.look(0..2, owner = null)
        assertTrue(saved.isEmpty())
        assertTrue(phone.look(0..2, owner = null)!!.isFromMemory)
    }

    @Test
    fun `what is saved reads back, and odd lines are left out`() {
        val said = mapOf("abc" to 0L, "def" to 1_800_000_000_000L)
        assertEquals(said, AskedAddresses.decode(AskedAddresses.encode(said)))
        assertEquals(mapOf("abc" to 0L), AskedAddresses.decode("abc 0\nbroken\nx y"))
        assertTrue(AskedAddresses.decode(null).isEmpty())
        assertTrue(AskedAddresses.decode("").isEmpty())
    }

    @Test
    fun `mainnet goes a hundred at a time, one after another`() {
        assertEquals(100, AddressActivityService.batchSize(isTestnet = false))
        assertEquals(1, AddressActivityService.concurrency(isTestnet = false))
        assertEquals(250, AddressActivityService.batchSize(isTestnet = true))
        assertEquals(2, AddressActivityService.concurrency(isTestnet = true))
    }
}
