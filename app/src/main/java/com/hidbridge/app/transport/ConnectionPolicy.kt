package com.hidbridge.app.transport

/** Retry rules shared by the application-scoped connection controller. */
object ConnectionPolicy {
    private const val INITIAL_DELAY_MS = 1_500L
    private const val MAX_DELAY_MS = 20_000L
    const val BLUETOOTH_CONNECT_TIMEOUT_MS = 18_000L
    const val WIFI_CONNECT_TIMEOUT_MS = 30_000L

    /** The first attempt is immediate; subsequent failures back off, without giving up. */
    fun retryDelayMs(failures: Int): Long {
        if (failures <= 0) return 0L
        var delay = INITIAL_DELAY_MS
        repeat((failures - 1).coerceIn(0, 5)) { delay = (delay * 2).coerceAtMost(MAX_DELAY_MS) }
        return delay
    }

    fun connectTimeoutMs(mode: ConnectionMode): Long = when (mode) {
        ConnectionMode.BLUETOOTH -> BLUETOOTH_CONNECT_TIMEOUT_MS
        ConnectionMode.WIFI -> WIFI_CONNECT_TIMEOUT_MS
    }

    fun canRetry(
        state: TransportState,
        desired: Boolean,
        needsUser: Boolean,
        now: Long,
        nextRetryAt: Long,
        attemptStartedAt: Long?,
        timeout: Long
    ): Boolean {
        if (!desired || needsUser) return false
        if (state == TransportState.CONNECTED || state == TransportState.SCANNING) return false
        if (state == TransportState.CONNECTING) {
            return attemptStartedAt != null && now - attemptStartedAt >= timeout
        }
        return now >= nextRetryAt
    }

    fun validTarget(mode: ConnectionMode, target: TransportTarget): Boolean = when (mode) {
        ConnectionMode.BLUETOOTH -> !target.address.isNullOrBlank() && target.host == null
        ConnectionMode.WIFI -> target.address == null && !target.host.isNullOrBlank() &&
            (target.port == null || target.port in 1..65535)
    }
}

enum class ConnectionMode { BLUETOOTH, WIFI }
