package com.hidbridge.app.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionPolicyTest {
    @Test fun backoffStartsImmediatelyAndCapsWithoutGivingUp() {
        assertEquals(0L, ConnectionPolicy.retryDelayMs(0))
        assertEquals(1_500L, ConnectionPolicy.retryDelayMs(1))
        assertEquals(3_000L, ConnectionPolicy.retryDelayMs(2))
        assertEquals(6_000L, ConnectionPolicy.retryDelayMs(3))
        assertEquals(12_000L, ConnectionPolicy.retryDelayMs(4))
        assertEquals(20_000L, ConnectionPolicy.retryDelayMs(5))
        assertEquals(20_000L, ConnectionPolicy.retryDelayMs(100))
    }

    @Test fun disconnectedAndErrorRetryWhenDueButExplicitStopDoesNot() {
        assertTrue(retry(TransportState.DISCONNECTED, now = 10_000, due = 9_000))
        assertFalse(retry(TransportState.ERROR, now = 8_000, due = 9_000))
        assertTrue(retry(TransportState.ERROR, now = 10_000, due = 9_000))
        assertFalse(retry(TransportState.DISCONNECTED, desired = false))
        assertFalse(retry(TransportState.CONNECTED))
        assertFalse(retry(TransportState.SCANNING))
    }

    @Test fun stalledConnectingRetriesButPairingWaitsForUser() {
        assertFalse(retry(TransportState.CONNECTING, started = null))
        assertFalse(retry(TransportState.CONNECTING, started = 1_000, now = 10_000))
        assertTrue(retry(TransportState.CONNECTING, started = 1_000, now = 19_000))
        assertFalse(retry(TransportState.CONNECTING, started = 1_000, now = 30_000, needsUser = true))
        assertFalse(retry(TransportState.ERROR, needsUser = true))
        assertEquals(18_000L, ConnectionPolicy.connectTimeoutMs(ConnectionMode.BLUETOOTH))
        assertEquals(30_000L, ConnectionPolicy.connectTimeoutMs(ConnectionMode.WIFI))
    }

    @Test fun restoredTargetsMustBelongToTheirTransport() {
        val bt = TransportTarget("a", "Laptop", DeviceKind.LAPTOP, address = "AA:BB:CC:DD:EE:FF")
        val tv = TransportTarget("b", "TV", DeviceKind.TV, host = "192.168.1.4", port = 6466)
        val bridge = TransportTarget("bridge", "Browser", DeviceKind.LAPTOP, host = "local")
        assertTrue(ConnectionPolicy.validTarget(ConnectionMode.BLUETOOTH, bt))
        assertFalse(ConnectionPolicy.validTarget(ConnectionMode.WIFI, bt))
        assertTrue(ConnectionPolicy.validTarget(ConnectionMode.WIFI, tv))
        assertTrue(ConnectionPolicy.validTarget(ConnectionMode.WIFI, bridge))
        assertFalse(ConnectionPolicy.validTarget(ConnectionMode.BLUETOOTH, tv))
        assertFalse(ConnectionPolicy.validTarget(ConnectionMode.WIFI, tv.copy(port = 65536)))
        assertFalse(ConnectionPolicy.validTarget(ConnectionMode.WIFI, tv.copy(host = "")))
        assertFalse(ConnectionPolicy.validTarget(ConnectionMode.BLUETOOTH, bt.copy(address = "")))
    }

    private fun retry(
        state: TransportState, desired: Boolean = true, needsUser: Boolean = false,
        now: Long = 20_000, due: Long = 0, started: Long? = null
    ) = ConnectionPolicy.canRetry(state, desired, needsUser, now, due, started, 18_000)
}
