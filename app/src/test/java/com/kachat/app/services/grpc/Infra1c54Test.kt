package com.kachat.app.services.grpc

import com.kachat.app.services.PushState
import com.kachat.app.util.MediaLocationStrip
import com.kachat.app.viewmodels.PushRowStatus
import com.kachat.app.viewmodels.pushRowStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** iOS 1c54aa68's node pool, push and Nextcloud rules as ported (infra). */
class Infra1c54Test {

    @Test
    fun `plain WebSocket is allowed on this device and private networks`() {
        for (host in listOf(
            "localhost", "node.localhost", "127.0.0.1", "10.1.2.3", "172.16.0.1", "172.31.255.255",
            "192.168.1.20", "169.254.3.4", "[::1]", "::1", "fd12:3456::1", "fe80::1", "fe80::1%en0",
            "mynode", "mynode.local", "MyNode.Local.",
        )) {
            assertTrue(host, allowsPlainWebSocket(host))
        }
    }

    @Test
    fun `plain WebSocket is refused on public hosts`() {
        for (host in listOf(
            "8.8.8.8", "172.32.0.1", "172.15.0.1", "192.169.0.1", "1.2.3", "300.1.1.1",
            "2001:db8::1", "::ffff:10.0.0.1", "node.example.com", "kaspa.stream", "",
        )) {
            assertFalse(host, allowsPlainWebSocket(host))
        }
    }

    @Test
    fun `refused ws addresses are told apart from malformed ones`() {
        assertTrue(isRefusedPlainWebSocket("ws://node.example.com:17110"))
        assertTrue(isRefusedPlainWebSocket(" ws://8.8.8.8 "))
        assertFalse(isRefusedPlainWebSocket("ws://192.168.1.5:17110"))
        assertFalse(isRefusedPlainWebSocket("wss://node.example.com"))
        assertFalse(isRefusedPlainWebSocket("node.example.com:16110"))
        assertFalse(isRefusedPlainWebSocket("ws://"))
    }

    @Test
    fun `parseNodeAddress refuses a public ws node and keeps wss and local ws`() {
        assertNull(parseNodeAddress("ws://node.example.com:17110"))
        assertNotNull(parseNodeAddress("wss://node.example.com"))
        assertNotNull(parseNodeAddress("ws://10.0.0.2:17110"))
        assertNotNull(parseNodeAddress("ws://[fe80::1]:17110"))
        assertNotNull(parseNodeAddress("1.2.3.4:16110"))
    }

    @Test
    fun `an unusable pin is a WebSocket address that doesn't parse`() {
        assertTrue(isUnusableNodePin("ws://node.example.com:17110"))
        assertFalse(isUnusableNodePin("ws://192.168.0.9:17110"))
        assertFalse(isUnusableNodePin("wss://node.example.com"))
        assertFalse(isUnusableNodePin("node.kaspium.io:16110"))
    }

    @Test
    fun `push row says Registered, Failing with its reason, or Not Registered`() {
        assertEquals(PushRowStatus.State.REGISTERED, pushRowStatus(true, PushState.PushDiagnostics()).state)
        val failing = pushRowStatus(
            false,
            PushState.PushDiagnostics(lastAttemptSucceeded = false, lastError = "HTTP 500", lastAction = "register"),
        )
        assertEquals(PushRowStatus.State.FAILING, failing.state)
        assertEquals("HTTP 500", failing.reason)
        // an unregister's failure, or none yet, isn't a failing registration
        assertEquals(
            PushRowStatus.State.NOT_REGISTERED,
            pushRowStatus(false, PushState.PushDiagnostics(lastAttemptSucceeded = false, lastError = "x", lastAction = "unregister")).state,
        )
        assertEquals(PushRowStatus.State.NOT_REGISTERED, pushRowStatus(false, PushState.PushDiagnostics()).state)
    }

    @Test
    fun `resolvers are asked a batch at a time and the walk stops once enough answered`() = runBlocking {
        val asked = AtomicInteger(0)
        val running = AtomicInteger(0)
        var maxRunning = 0
        val order = (1..16).map { "r$it" }
        val found = PublicNodeResolver.resolveInBatches(order, count = 2, avoiding = setOf("node-r1")) { host ->
            asked.incrementAndGet()
            val now = running.incrementAndGet()
            synchronized(this@Infra1c54Test) { maxRunning = maxOf(maxRunning, now) }
            delay(20)
            running.decrementAndGet()
            if (host == "r6") null else "node-$host"
        }
        assertEquals(2, found.size)
        assertFalse(found.contains("node-r1"))
        assertTrue(maxRunning in 2..4)
        // the first batch of four is enough: r1 avoided, three more found, two kept
        assertEquals(4, asked.get())
    }

    @Test
    fun `resolvers keep going batch after batch when answers are missing`() = runBlocking {
        val found = PublicNodeResolver.resolveInBatches((1..10).map { "r$it" }, count = 3, avoiding = emptySet()) { host ->
            if (host in setOf("r9", "r10")) "node-$host" else null
        }
        assertEquals(setOf("node-r9", "node-r10"), found.toSet())
    }

    @Test
    fun `only JPEG, and PNG and WebP from Android 11, are written back in place`() {
        assertTrue(MediaLocationStrip.canRewrite("image/jpeg", sdk = 26))
        assertFalse(MediaLocationStrip.canRewrite("image/png", sdk = 29))
        assertTrue(MediaLocationStrip.canRewrite("image/png", sdk = 30))
        assertTrue(MediaLocationStrip.canRewrite("image/webp", sdk = 34))
        assertFalse(MediaLocationStrip.canRewrite("image/heic", sdk = 34))
    }
}
