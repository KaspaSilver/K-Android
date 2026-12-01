package com.kachat.app.services

import com.kachat.app.util.KaspaAddress
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 9e6d97bf `KaspaRpcTransaction.pays(to:)`: a send reveals its fresh change slot only when
 *  an output pays it. */
class RawTransactionPaysTest {

    private fun address(seed: Int, version: Byte = 0x00, size: Int = 32) =
        KaspaAddress.encode("kaspa", version, ByteArray(size) { (it + seed).toByte() })

    private fun tx(vararg outputs: Pair<String, Long>) = RawTransaction(
        inputs = emptyList(),
        outputs = outputs.map { (script, amount) -> RawOutputWithVersion(amount, ScriptPublicKeyWithVersion(script, 0)) },
    )

    @Test
    fun `a send with change pays its change address`() {
        val recipient = address(1)
        val change = address(2)
        val built = tx(KaspaAddress.getScriptPublicKey(recipient) to 100L, KaspaAddress.getScriptPublicKey(change) to 50L)
        assertTrue(built.pays(change))
        assertTrue(built.pays(recipient))
    }

    @Test
    fun `a Max send pays no change address`() {
        val recipient = address(1)
        val change = address(2)
        assertFalse(tx(KaspaAddress.getScriptPublicKey(recipient) to 100L).pays(change))
    }

    @Test
    fun `a quantum (P2SH) change address is matched by its script`() {
        val change = address(3, version = 0x08)
        val built = tx(KaspaAddress.getScriptPublicKey(address(1)) to 100L, KaspaAddress.getScriptPublicKey(change) to 7L)
        assertTrue(built.pays(change))
        assertFalse(built.pays(address(4, version = 0x08)))
    }

    @Test
    fun `script hex compares regardless of case`() {
        val change = address(5)
        assertTrue(tx(KaspaAddress.getScriptPublicKey(change).uppercase() to 1L).pays(change))
    }

    @Test
    fun `something that is not an address is paid by nothing`() {
        assertFalse(tx(KaspaAddress.getScriptPublicKey(address(1)) to 1L).pays("kaspa:notanaddress"))
        assertFalse(tx(KaspaAddress.getScriptPublicKey(address(1)) to 1L).pays(""))
    }
}
