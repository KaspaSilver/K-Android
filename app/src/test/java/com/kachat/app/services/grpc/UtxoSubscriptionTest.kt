package com.kachat.app.services.grpc

import com.kachat.app.services.AddressActivityNotifier
import io.grpc.Server
import io.grpc.inprocess.InProcessChannelBuilder
import io.grpc.inprocess.InProcessServerBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import protowire.Messages
import protowire.RPCGrpcKt
import protowire.Rpc
import java.util.concurrent.CopyOnWriteArrayList

/** A node's word that coins moved (iOS `subscribeUtxosChanged`), over a real in-process stream. */
class UtxoSubscriptionTest {
    private val name = InProcessServerBuilder.generateName()
    private lateinit var server: Server
    private val asked = CopyOnWriteArrayList<Rpc.NotifyUtxosChangedRequestMessage>()
    private val pushes = Channel<Rpc.UtxosChangedNotificationMessage>(Channel.UNLIMITED)

    private fun connection(refuse: Boolean = false): KaspadConnection {
        server = InProcessServerBuilder.forName(name).directExecutor().addService(object : RPCGrpcKt.RPCCoroutineImplBase() {
            override fun messageStream(requests: Flow<Messages.KaspadRequest>): Flow<Messages.KaspadResponse> = channelFlow {
                launch { for (n in pushes) send(Messages.KaspadResponse.newBuilder().setUtxosChangedNotification(n).build()) }
                requests.collect { req ->
                    asked += req.notifyUtxosChangedRequest
                    val answer = Rpc.NotifyUtxosChangedResponseMessage.newBuilder()
                    if (refuse) answer.setError(Rpc.RPCError.newBuilder().setMessage("no utxo index"))
                    send(Messages.KaspadResponse.newBuilder().setId(req.id).setNotifyUtxosChangedResponse(answer).build())
                }
            }
        }).build().start()
        return KaspadConnection(CoroutineScope(SupervisorJob() + Dispatchers.Default), InProcessChannelBuilder.forName(name).directExecutor().build())
    }

    @After
    fun tearDown() {
        if (::server.isInitialized) server.shutdownNow()
    }

    private fun entry(address: String, tx: String = "t1", coinbase: Boolean = false) = Rpc.RpcUtxosByAddressesEntry.newBuilder().setAddress(address)
        .setOutpoint(Rpc.RpcOutpoint.newBuilder().setTransactionId(tx))
        .setUtxoEntry(Rpc.RpcUtxoEntry.newBuilder().setIsCoinbase(coinbase))

    @Test
    fun `asks for our addresses, hears what moved, and stops`() = runBlocking {
        val conn = connection()
        val changes = conn.subscribeToUtxosChanged(listOf("kaspatest:a", "kaspatest:b"))
        assertTrue(conn.hasUtxoSubscriber)
        assertEquals(Rpc.RpcNotifyCommand.NOTIFY_START, asked.single().command)
        assertEquals(listOf("kaspatest:a", "kaspatest:b"), asked.single().addressesList.toList())

        val heard = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { changes.first() }
        pushes.send(Rpc.UtxosChangedNotificationMessage.newBuilder().addAdded(entry("kaspatest:a")).addAdded(entry("kaspatest:a", "reward", coinbase = true)).addRemoved(entry("kaspatest:b")).build())
        assertEquals(UtxoChange(setOf("kaspatest:a"), setOf("kaspatest:b"), mapOf("t1" to setOf("kaspatest:a"))), withTimeout(5_000) { heard.await() })

        conn.unsubscribeFromUtxosChanged(listOf("kaspatest:a", "kaspatest:b"))
        assertFalse(conn.hasUtxoSubscriber)
        assertEquals(Rpc.RpcNotifyCommand.NOTIFY_STOP, asked.last().command)
        assertEquals(2, asked.last().addressesCount)
        conn.close()
    }

    @Test
    fun `never asks for every coin on the network`() = runBlocking {
        val conn = connection()
        assertTrue(runCatching { conn.subscribeToUtxosChanged(emptyList()) }.isFailure)
        conn.unsubscribeFromUtxosChanged(emptyList())
        assertTrue(asked.isEmpty())
        conn.close()
    }

    @Test
    fun `a node that refuses fails the subscribe`() = runBlocking {
        val conn = connection(refuse = true)
        assertEquals("no utxo index", runCatching { conn.subscribeToUtxosChanged(listOf("kaspatest:a")) }.exceptionOrNull()?.message)
        conn.close()
    }

    @Test
    fun `names each payment to one of ours, not block rewards or our own change`() {
        val change = UtxoChange(
            added = setOf("a", "b", "c", "stranger"),
            removed = setOf("c"),
            payments = mapOf("t1" to setOf("a", "b", "stranger"), "t2" to setOf("c"), "t3" to setOf("stranger")),
        )
        assertEquals(mapOf("t1" to setOf("a", "b")), AddressActivityNotifier.livePayments(change, setOf("a", "b", "c")))
        assertTrue(AddressActivityNotifier.livePayments(UtxoChange(setOf("a"), emptySet()), setOf("a")).isEmpty())
    }
}
