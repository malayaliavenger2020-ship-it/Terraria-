package com.example.service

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
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.data.firestore.WorldRepository
import com.example.data.model.TransportType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class HostSessionService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var heartbeatJob: Job? = null
    private lateinit var repository: WorldRepository

    private var activeWorldId: String? = null
    private var activeWorldName: String = "Shared World"
    private var activeEndpointHost: String = ""
    private var activeEndpointPort: Int = 7777
    private var activeTransport: TransportType = TransportType.NONE

    override fun onCreate() {
        super.onCreate()
        repository = WorldRepository(applicationContext)
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                heartbeatJob?.cancel()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE_ENDPOINT -> {
                activeEndpointHost = intent.getStringExtra(EXTRA_ENDPOINT_HOST).orEmpty()
                activeEndpointPort = intent.getIntExtra(EXTRA_ENDPOINT_PORT, 7777)
                activeTransport = TransportType.fromRaw(intent.getStringExtra(EXTRA_TRANSPORT))
                updateNotification("Host lock active • ${activeEndpointHost.ifBlank { "No IP" }}:$activeEndpointPort")
                return START_STICKY
            }
            ACTION_START -> {
                activeWorldId = intent.getStringExtra(EXTRA_WORLD_ID)
                activeWorldName = intent.getStringExtra(EXTRA_WORLD_NAME) ?: "Shared World"
                activeEndpointHost = intent.getStringExtra(EXTRA_ENDPOINT_HOST).orEmpty()
                activeEndpointPort = intent.getIntExtra(EXTRA_ENDPOINT_PORT, 7777)
                activeTransport = TransportType.fromRaw(intent.getStringExtra(EXTRA_TRANSPORT))

                val notification = buildNotification("Heartbeat active • Lease renewing every 25s")
                val startedForeground = try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        startForeground(
                            NOTIFICATION_ID,
                            notification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                        )
                    } else {
                        startForeground(NOTIFICATION_ID, notification)
                    }
                    true
                } catch (_: Exception) {
                    stopSelf()
                    false
                }
                if (!startedForeground) {
                    return START_NOT_STICKY
                }
                startHeartbeatLoop()
            }
        }
        return START_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        heartbeatJob?.cancel()
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        stopSelf(startId)
    }

    private fun startHeartbeatLoop() {
        heartbeatJob?.cancel()
        val worldId = activeWorldId ?: return
        heartbeatJob = serviceScope.launch {
            var beatCount = 0
            while (isActive) {
                val res = repository.renewHostHeartbeat(
                    worldId = worldId,
                    endpointHost = activeEndpointHost,
                    endpointPort = activeEndpointPort,
                    transportType = activeTransport,
                    connectedPlayerUids = emptyList()
                )
                beatCount++
                if (res.isSuccess) {
                    val endpointLabel = if (activeEndpointHost.isNotBlank()) {
                        "$activeEndpointHost:$activeEndpointPort"
                    } else {
                        "No LAN/VPN IP"
                    }
                    updateNotification("Lock heartbeat #$beatCount • $endpointLabel")
                } else {
                    updateNotification("Heartbeat retry pending — check connection")
                }
                delay(WorldRepository.HEARTBEAT_INTERVAL_MS)
            }
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val manager = getSystemService(NotificationManager::class.java) ?: return
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.notification_channel_host),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = getString(R.string.notification_channel_desc)
                }
                manager.createNotificationChannel(channel)
            } catch (_: Exception) {
            }
        }
    }

    private fun updateNotification(statusText: String) {
        try {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            manager.notify(NOTIFICATION_ID, buildNotification(statusText))
        } catch (_: SecurityException) {
        } catch (_: Exception) {
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, HostSessionService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_host)
            .setContentTitle("Hosting: $activeWorldName")
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.action_stop_and_save), stopIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        heartbeatJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "host_session_sync_channel"
        private const val NOTIFICATION_ID = 4146
        const val ACTION_START = "com.example.action.HOST_START"
        const val ACTION_STOP = "com.example.action.HOST_STOP"
        const val ACTION_UPDATE_ENDPOINT = "com.example.action.HOST_UPDATE_ENDPOINT"
        const val EXTRA_WORLD_ID = "extra_world_id"
        const val EXTRA_WORLD_NAME = "extra_world_name"
        const val EXTRA_ENDPOINT_HOST = "extra_endpoint_host"
        const val EXTRA_ENDPOINT_PORT = "extra_endpoint_port"
        const val EXTRA_TRANSPORT = "extra_transport"

        fun start(
            context: Context,
            worldId: String,
            worldName: String,
            endpointHost: String,
            endpointPort: Int,
            transportType: TransportType
        ) {
            val intent = Intent(context, HostSessionService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_WORLD_ID, worldId)
                putExtra(EXTRA_WORLD_NAME, worldName)
                putExtra(EXTRA_ENDPOINT_HOST, endpointHost)
                putExtra(EXTRA_ENDPOINT_PORT, endpointPort)
                putExtra(EXTRA_TRANSPORT, transportType.name)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
                // Gracefully avoid crash if OS blocks background FGS start
            }
        }

        fun updateEndpoint(
            context: Context,
            endpointHost: String,
            endpointPort: Int,
            transportType: TransportType
        ) {
            val intent = Intent(context, HostSessionService::class.java).apply {
                action = ACTION_UPDATE_ENDPOINT
                putExtra(EXTRA_ENDPOINT_HOST, endpointHost)
                putExtra(EXTRA_ENDPOINT_PORT, endpointPort)
                putExtra(EXTRA_TRANSPORT, transportType.name)
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {
                // Service may not be running while app is idle or backgrounded
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, HostSessionService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {
                // Safe no-op if service is already stopped
            }
        }
    }
}

