package com.hidbridge.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.hidbridge.app.transport.ConnectionMode
import com.hidbridge.app.transport.TransportState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Keeps Bluetooth HID and the Wi-Fi socket/bridge alive while the UI is in the background. */
class ConnectionService : Service() {

    companion object {
        private const val TAG = "ConnectionService"
        private const val CHANNEL = "controlak_connection"
        private const val NOTIFICATION_ID = 4201
        private const val ACTION_DISCONNECT = "com.hidbridge.app.DISCONNECT_ALL"
        @Volatile private var running = false
        @Volatile private var requested = false
        @Volatile private var retryAfter = 0L

        @Synchronized
        fun sync(context: Context, needed: Boolean) {
            if (!needed) {
                if (running || requested) {
                    requested = false
                    context.stopService(Intent(context, ConnectionService::class.java))
                }
                return
            }
            if (running || requested || android.os.SystemClock.elapsedRealtime() < retryAfter) return
            requested = true
            try {
                ContextCompat.startForegroundService(context, Intent(context, ConnectionService::class.java))
            } catch (e: Exception) {
                requested = false
                retryAfter = android.os.SystemClock.elapsedRealtime() + 5_000
                // Android may reject a background start on some OEMs; the saved
                // session is still restored immediately when the user returns.
                Log.w(TAG, "foreground service start failed: ${e.message}")
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observer: Job? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        requested = true
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT) {
            (application as HidBridgeApp).connections.disconnectAll()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val controller = (application as HidBridgeApp).connections
        controller.restore()
        val notification = notification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            } else startForeground(NOTIFICATION_ID, notification)
        } catch (e: Exception) {
            Log.w(TAG, "foreground notification unavailable: ${e.message}")
            running = false
            requested = false
            retryAfter = android.os.SystemClock.elapsedRealtime() + 5_000
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (observer == null) observer = scope.launch {
            combine(controller.mode, controller.bluetooth.state, controller.wifi.state) { mode, bt, wf ->
                Triple(mode, bt, wf)
            }.collect { (mode, bt, wf) ->
                if (running) {
                    try { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(mode, bt, wf)) }
                    catch (e: SecurityException) { Log.w(TAG, "notification denied", e) }
                }
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Do not disconnect here. Android may still kill the process after a
        // swipe; the saved session and START_STICKY restore it when allowed.
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        running = false
        requested = false
        observer?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL, getString(R.string.service_channel), NotificationManager.IMPORTANCE_LOW)
        channel.description = getString(R.string.service_channel_desc)
        channel.setShowBadge(false)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun notification(
        mode: ConnectionMode = (application as HidBridgeApp).connections.mode.value,
        bt: TransportState = (application as HidBridgeApp).connections.bluetooth.state.value,
        wf: TransportState = (application as HidBridgeApp).connections.wifi.state.value
    ): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val disconnect = PendingIntent.getService(
            this, 1, Intent(this, ConnectionService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val active = if (mode == ConnectionMode.BLUETOOTH) bt else wf
        val connected = bt == TransportState.CONNECTED || wf == TransportState.CONNECTED
        val text = when {
            connected -> getString(R.string.service_connected)
            active == TransportState.CONNECTING -> getString(R.string.service_reconnecting)
            else -> getString(R.string.service_running)
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, getString(R.string.service_disconnect), disconnect)
            .build()
    }
}
