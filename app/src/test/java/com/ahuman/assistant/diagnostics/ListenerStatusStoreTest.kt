package com.ahuman.assistant.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenerStatusStoreTest {

    private var now = 1_000L
    private val store = ListenerStatusStore(clock = { now })

    @Test
    fun startsDisconnected() {
        assertFalse(store.connected.value)
        assertFalse(store.status.value.connected)
    }

    @Test
    fun connectedCallbackIsTheSourceOfTruth() {
        now = 2_000L
        store.onConnected()
        assertTrue(store.connected.value)
        assertTrue(store.status.value.connected)
        assertEquals(2_000L, store.status.value.connectedAtMs)
        assertEquals(2_000L, store.status.value.lastCallbackAtMs)
    }

    @Test
    fun disconnectClearsConnected() {
        store.onConnected()
        now = 3_000L
        store.onDisconnected()
        assertFalse(store.connected.value)
        assertFalse(store.status.value.connected)
        assertEquals(3_000L, store.status.value.disconnectedAtMs)
    }

    @Test
    fun postedCallbackPromotesStaleDisconnectedState() {
        // e.g. a transient disconnect callback was missed or arrived out of order
        store.onDisconnected()
        assertFalse(store.connected.value)
        now = 4_000L
        store.onCallback()
        assertTrue(store.connected.value)
        assertTrue(store.status.value.connected)
        assertEquals(4_000L, store.status.value.lastCallbackAtMs)
    }

    @Test
    fun repeatedCallbacksKeepOriginalConnectedAt() {
        now = 5_000L
        store.onConnected()
        now = 6_000L
        store.onCallback()
        assertEquals(5_000L, store.status.value.connectedAtMs)
        assertEquals(6_000L, store.status.value.lastCallbackAtMs)
    }
}
