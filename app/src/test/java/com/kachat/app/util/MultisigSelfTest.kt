package com.kachat.app.util

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.kachat.app.services.ScriptPublicKey
import com.kachat.app.services.UtxoData
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.Outpoint
import org.bitcoinj.base.Base58
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * K's multisig against KasSigner's own test data (its repo's `spec/vectors/v110`, read from
 * where it's checked out beside K; see [KasSignerVectors]), as the iPhone checks it (iOS bbb15042 `MultisigSelfTest`): the groups and
 * addresses rusty-kaspa's wallet makes, and a 2-of-3 spend, each cosigner's reply and the finished
 * transaction, byte for byte. Run it after any change to these files.
 */
class MultisigSelfTest {

    private fun file(name: String): ByteArray = KasSignerVectors.file(name)

    private fun json(name: String): JsonObject = JsonParser.parseString(String(file(name), Charsets.UTF_8)).asJsonObject
    private fun JsonArray.strings(): List<String> = map { it.asString }

    private fun refusal(block: () -> Unit): MultisigGroup.GroupError? = try {
        block()
        null
    } catch (e: MultisigGroupException) {
        e.error
    }

    private fun failure(block: () -> Unit): MultisigTransaction.Failure? = try {
        block()
        null
    } catch (e: MultisigTransactionException) {
        e.failure
    }

    @Test
    fun `every group, its key order and its addresses are rusty-kaspa's`() {
        val vectors = json("groups.json")
        val accounts = vectors.getAsJsonArray("account_kpubs").strings()
        var addresses = 0
        for (entry in vectors.getAsJsonArray("groups").map { it.asJsonObject }) {
            val members = entry.getAsJsonArray("members").map { it.asInt }
            val required = entry.get("required").asInt
            val name = "$required of $members"
            if (members.size < 2) {
                // K makes no wallet of one key
                assertEquals(name, MultisigGroup.GroupError.KEY_COUNT, refusal { MultisigGroup(required, members.map { accounts[it] }) })
                continue
            }
            val group = MultisigGroup(required, members.map { accounts[it] })
            assertEquals("$name order", entry.getAsJsonArray("stored_order_kpub").strings(), group.kpubs)
            assertEquals("$name, keys in any order", group, MultisigGroup(required, members.map { accounts[it] }.reversed()))
            assertEquals("$name descriptor", group, MultisigGroup.fromDescriptor("# KasSigner multisig\n" + group.descriptor + "\n"))
            for (wallet in entry.getAsJsonArray("wallets").map { it.asJsonObject }) {
                val cosigner = wallet.get("cosigner_index").asInt
                assertEquals("$name cosigner", cosigner, group.position(accounts[wallet.get("member").asInt]))
                for ((key, chain) in listOf("receive" to MultisigPlace.RECEIVE, "change" to MultisigPlace.CHANGE)) {
                    wallet.getAsJsonArray(key).strings().forEachIndexed { index, address ->
                        val place = MultisigPlace(cosigner, chain, index)
                        assertEquals("$name $cosigner/$key/$index", address, group.address(place))
                        assertEquals(KaspaAddress.getScriptPublicKey(address), group.lockingScript(place).toHex())
                        addresses++
                    }
                }
            }
        }
        assertTrue(addresses > 50)
    }

    @Test
    fun `broken groups and keys are refused`() {
        val accounts = json("groups.json").getAsJsonArray("account_kpubs").strings()
        val one = accounts[0]
        assertEquals(MultisigGroup.GroupError.REPEATED_KEY, refusal { MultisigGroup(2, listOf(one, one)) })
        assertEquals(MultisigGroup.GroupError.THRESHOLD, refusal { MultisigGroup(3, accounts.take(2)) })
        assertEquals(MultisigGroup.GroupError.THRESHOLD, refusal { MultisigGroup(0, accounts.take(2)) })
        assertEquals(MultisigGroup.GroupError.BAD_KEY, refusal { MultisigGroup(1, listOf(one, " " + accounts[1])) })
        assertEquals(MultisigGroup.GroupError.BAD_KEY, refusal { MultisigGroup(1, listOf(one, accounts[1].dropLast(1) + "1")) })
        val good = MultisigGroup(2, accounts.take(3)).descriptor
        assertEquals(MultisigGroup.GroupError.NOT_A_DESCRIPTOR, refusal { MultisigGroup.fromDescriptor(good.replace("(2,", "(02,")) })
        assertEquals(MultisigGroup.GroupError.NOT_A_DESCRIPTOR, refusal { MultisigGroup.fromDescriptor(good.dropLast(1)) })
        assertEquals(MultisigGroup.GroupError.NOT_A_DESCRIPTOR, refusal { MultisigGroup.fromDescriptor("# KasSigner multisig") })

        assertEquals(MultisigImport.Key(one, marked = true), MultisigImport.read("[73c5da0a/45'/111111'/0']$one").getOrNull())
        assertEquals(
            MultisigGroup.GroupError.NOT_A_COSIGNER_KEY,
            (MultisigImport.read("[73c5da0a/44'/111111'/0']$one").exceptionOrNull() as MultisigGroupException).error,
        )
        assertEquals(MultisigImport.Key(one, marked = false), MultisigImport.read(byteArrayOf(0x01) + Base58.decodeChecked(one)).getOrNull())
        assertEquals(MultisigImport.Key(one, marked = false), MultisigImport.read("\n$one ").getOrNull())
        assertTrue(MultisigImport.read("hello").isFailure)
        assertTrue(MultisigImport.read(byteArrayOf(0xFF.toByte(), 0xFE.toByte())).isFailure)
    }

    @Test
    fun `a 2-of-3 spend goes round byte for byte`() {
        val request = file("multisig.request")
        val group = MultisigGroup(2, BENCH_KEYS)
        val unsigned = MultisigTransaction.read(request, group)
        assertArrayEquals("request written back", request, unsigned.kspt())
        assertTrue(unsigned.signers.isEmpty())
        assertTrue(unsigned.change > 0)
        assertEquals(1, unsigned.payments.size)
        assertEquals(421_700L, unsigned.fee)

        val a = MultisigTransaction.read(file("multisig.reply.abandon12"), group)
        val z = MultisigTransaction.read(file("multisig.reply.zoo12"), group)
        assertEquals(1, a.signers.size)
        assertEquals(1, z.signers.size)
        assertNotEquals(a.signers, z.signers)
        assertArrayEquals("reply written back", file("multisig.reply.abandon12"), a.kspt())

        val half = unsigned.adding(a)
        assertFalse(half.isComplete)
        assertEquals(MultisigTransaction.Failure.NOT_COMPLETE, failure { half.finished() })
        assertEquals(MultisigTransaction.Failure.NOTHING_NEW, failure { half.adding(a) })
        val full = half.adding(z)
        assertTrue(full.isComplete)
        assertEquals("in either order", full, unsigned.adding(z).adding(a))

        val signed = json("multisig.safe.signed.json")
        val input = signed.getAsJsonArray("inputs")[0].asJsonObject
        val finished = full.finished()
        assertEquals("finished script", input.get("signatureScript").asString, finished.inputs[0].signatureScript)
        assertEquals("id", signed.get("id").asString, unsigned.txId)
        assertEquals("id, signed or not", unsigned.txId, full.txId)
        assertEquals("id of what is sent", unsigned.txId, KaspaTransactionId.compute(finished))
        assertEquals("finished sig ops", input.get("sigOpCount").asInt, finished.inputs[0].sigOpCount)
        assertEquals("signature script length", group.signatureScriptLength, finished.inputs[0].signatureScript.length / 2)
    }

    @Test
    fun `a reply changed on the way is refused`() {
        val group = MultisigGroup(2, BENCH_KEYS)
        val unsigned = MultisigTransaction.read(file("multisig.request"), group)
        val reply = file("multisig.reply.zoo12")
        // every byte of the reply's signature, amounts and places is held to something
        for (at in 6 until reply.size) {
            reply[at] = (reply[at].toInt() xor 0x01).toByte()
            val accepted = runCatching { unsigned.adding(MultisigTransaction.read(reply, group)) }.isSuccess
            assertFalse("accepted a reply changed at byte $at", accepted)
            reply[at] = (reply[at].toInt() xor 0x01).toByte()
        }
        assertTrue("unchanged it's taken", runCatching { unsigned.adding(MultisigTransaction.read(reply, group)) }.isSuccess)
    }

    @Test
    fun `another group's request isn't this one's`() {
        val accounts = json("groups.json").getAsJsonArray("account_kpubs").strings()
        val request = file("multisig.request")
        assertEquals(MultisigTransaction.Failure.OTHER_WALLET, failure { MultisigTransaction.read(request, MultisigGroup(2, accounts.take(3).reversed().take(2) + accounts[3])) })
        // the same keys, another threshold
        assertEquals(MultisigTransaction.Failure.OTHER_WALLET, failure { MultisigTransaction.read(request, MultisigGroup(1, BENCH_KEYS)) })
        assertEquals(MultisigTransaction.Failure.NOT_A_REQUEST, failure { MultisigTransaction.read(ByteArray(40), MultisigGroup(2, BENCH_KEYS)) })
    }

    @Test
    fun `one built here from the same coins is KasSigner's request`() {
        val request = file("multisig.request")
        val group = MultisigGroup(2, BENCH_KEYS)
        val read = MultisigTransaction.read(request, group)
        val coins = read.inputs.map { input ->
            MultisigTransaction.Coin(
                UtxoEntry(
                    address = input.address,
                    outpoint = Outpoint(input.txId, input.index),
                    utxoEntry = UtxoData(amount = input.amount, scriptPublicKey = ScriptPublicKey(input.scriptHex), blockDaaScore = 1L, isCoinbase = false),
                ),
                input.place,
            )
        }
        val outputs = read.outputs.map { MultisigTransaction.NewOutput(it.address, it.amount, it.place) }
        assertArrayEquals(request, MultisigTransaction.build(group, coins, outputs).kspt())
        // a coin said to be at another place of the wallet is refused
        val moved = coins.map { MultisigTransaction.Coin(it.utxo, it.place.copy(index = it.place.index + 1)) }
        assertEquals(MultisigTransaction.Failure.OTHER_WALLET, failure { MultisigTransaction.build(group, moved, outputs) })
    }

    private fun readGroup(text: String): MultisigGroup? = (MultisigImport.read(text).getOrNull() as? MultisigImport.Group)?.group
    private fun readKey(text: String): MultisigImport.Key? = MultisigImport.read(text).getOrNull() as? MultisigImport.Key

    @Test
    fun `a pasted transaction is read, whatever the chat did to it`() {
        val request = file("multisig.request")
        val group = MultisigGroup(2, BENCH_KEYS)
        val copied = MultisigText.request(request, signatures = 1, group = group)
        val base64 = copied.substringAfter('\n')
        assertEquals("# Multisig transaction, 1 of 2 signatures", copied.substringBefore('\n'))
        val hex = request.toHex()
        for (text in listOf(
            copied, "Please sign:\n$copied\nthanks", hex, hex.uppercase(), base64, "sign $base64 please",
            // broken over lines, alone and with words around it (audit 2026-12-04 L14)
            base64.chunked(76).joinToString("\n"), "Please sign:\n" + base64.chunked(76).joinToString("\r\n") + "\nthanks a lot",
            // a word that could be more of it
            base64.chunked(64).joinToString("\n") + "\nokay", "Sign\n" + base64.chunked(64).joinToString("\n") + "\nokay",
        )) {
            assertArrayEquals(text.take(60), request, MultisigText.kspt(text))
        }
    }

    @Test
    fun `a pasted wallet or key is read with words around it`() {
        val group = MultisigGroup(2, BENCH_KEYS)
        val copied = MultisigText.wallet(group)
        assertEquals("# Multisig wallet, 2 of 3", copied.substringBefore('\n'))
        for (text in listOf(copied, "Here it is: ${group.descriptor} ok?", group.descriptor.replace(",", ",\n"))) assertEquals(text.take(40), group, readGroup(text))

        val mine = MultisigText.key(BENCH_KEYS[0])
        for (text in listOf(mine, "Mine:\n$mine\nbye", mine.replace('\'', '\u2019'), mine.replace('\'', '\u2032'))) {
            assertEquals(text.take(40), MultisigImport.Key(BENCH_KEYS[0], marked = true), readKey(text))
        }
        // a bare one stays a question
        assertEquals(MultisigImport.Key(BENCH_KEYS[0], marked = false), readKey("mine is ${BENCH_KEYS[0]}, ok?"))
        assertEquals(3, MultisigText.keys(BENCH_KEYS.joinToString("\n") { MultisigText.key(it) }).size)
        for (text in listOf("Hi", "", "4b5", "multisig", "[1] KSPT", "S1NQVAY", "# note")) {
            assertTrue(text, MultisigImport.read(text).isFailure)
            assertNull(text, MultisigText.kspt(text))
        }
        // a wallet cut short is no wallet, and not its first key either
        assertEquals(
            MultisigGroup.GroupError.NOT_A_DESCRIPTOR,
            (MultisigImport.read(group.descriptor.dropLast(5)).exceptionOrNull() as MultisigGroupException).error,
        )
    }

    /** A frame of several can hold a whole key: only the frames together are the wallet. */
    @Test
    fun `one frame of a wallet's code is never a key`() {
        val descriptor = MultisigGroup(2, BENCH_KEYS).descriptor
        for (frame in QrFrameChunker.V11.display(descriptor.toByteArray(), QrFrameChunker.V11.FORMAT_DESCRIPTOR)) {
            assertTrue(MultisigImport.read(frame).isFailure)
        }
        val big = byteArrayOf(0x1B, 4, 1, 2, 0x41) + descriptor.drop(100).toByteArray()
        assertTrue(MultisigImport.read(big).isFailure)
        assertTrue(MultisigImport.read("# KasSigner multisig\n$descriptor".toByteArray()).isSuccess)
    }

    @Test
    fun `KasSigner v1_1 frames of a request join again`() {
        val request = file("multisig.request")
        val frames = QrFrameChunker.V11.display(request, QrFrameChunker.V11.FORMAT_KSPT)
        assertTrue(frames.size > 1)
        assertTrue(frames.all { it.size <= QrFrameChunker.V11.CODE_BYTES })
        val accumulator = QrFrameChunker.Accumulator(isComplete = { KsptCodec.looksLikeKspt(it) })
        val joined = frames.reversed().mapNotNull { accumulator.addFrame(it) }.single()
        assertArrayEquals(request, joined)
        val small = ByteArray(QrFrameChunker.V11.CODE_BYTES) { it.toByte() }
        assertEquals(1, QrFrameChunker.V11.display(small, QrFrameChunker.V11.FORMAT_DESCRIPTOR).size)
    }

    companion object {
        /** The 2-of-3 the vectors are made with: the cosigner keys of BIP39's published test phrases
         *  "abandon" 12, "zoo" 12 and "abandon" 24. Never send to its addresses. */
        val BENCH_KEYS = listOf(
            "kpub2HgQUMVzkWe8YCDJDEg5zdMAiKnFE3inHgrv7VRUCxKanfXpGnPpSut8MQUHYBcSFKxDhNJKCFJTy6BSdUhXKd1VbrFdFRrJ2thq3ZJfPUU",
            "kpub2JG8myov28wfetFRquaJtuTJpL3jhYnBhu2V6ZuwHnDqPBAoyqgJKkQiba4wLfU9JcsNBBoBTm7zPtk1Nv4Nn36tUkoZWGUXjWn1aJCajdW",
            "kpub2JKepGqGb3usUsEfD7JgwbFZav8Nu2z4dBZQ42hg8JUGnCbLUb9phbpZW2TQuk2DmayefGMiVzCK7EL9hPbr2K2vVzSk8SpuUwwqTLq8y14",
        )
    }
}
