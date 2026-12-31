package dev.openfreellm.router.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import dev.openfreellm.router.FreeLlmApiApp
import dev.openfreellm.router.MainActivity
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest

class GatewayForegroundService : Service() {

    companion object {
        const val ACTION_START = "dev.openfreellm.router.action.START_GATEWAY"
        const val ACTION_STOP = "dev.openfreellm.router.action.STOP_GATEWAY"
        private const val CHANNEL_ID = "openfreellm_gateway_channel"
        private const val NOTIFICATION_ID = 3001

        fun start(context: Context) {
            val intent = Intent(context, GatewayForegroundService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, GatewayForegroundService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as FreeLlmApiApp
        if (intent?.action == ACTION_STOP) {
            app.gatewayServer.stop()
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val settings = app.store.settings.value
        if (settings.gatewayWakeLock) {
            acquireWakeLock()
        }
        app.gatewayServer.start(settings.gatewayPort, settings.gatewayBindLan)
        startForeground(NOTIFICATION_ID, buildNotification("Listening on :${settings.gatewayPort}/v1", 0))

        serviceScope.launch {
            app.gatewayServer.state.collectLatest { st ->
                if (!st.running) return@collectLatest
                val mgr = getSystemService(NotificationManager::class.java)
                val info = "http://${st.host}:${st.port}/v1 · ${st.requestsServed} req" +
                    (st.lastRoutedVia?.let { " · $it" } ?: "")
                mgr.notify(NOTIFICATION_ID, buildNotification(info, st.requestsServed))
            }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        val app = application as FreeLlmApiApp
        app.gatewayServer.stop()
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FreeLLMAPI::GatewayWakeLock").apply {
            setReferenceCounted(false)
            acquire(8 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Local AI Gateway",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps FreeLLMAPI's local /v1 OpenAI & Anthropic gateway running"
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun buildNotification(subtitle: String, requests: Int): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, GatewayForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentTitle("FreeLLMAPI Gateway Active")
            .setContentText(subtitle)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopIntent)
            .setNumber(requests)
            .build()
    }
}
