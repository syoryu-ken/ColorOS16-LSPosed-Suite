package io.github.quickflow.tiles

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
import androidx.core.content.ContextCompat
import io.github.quickflow.R
import io.github.quickflow.model.CaffeineMode
import io.github.quickflow.ui.MainActivity

/**
 * Foreground keep-alive service backing [CaffeineTileService] so Android/ColorOS
 * does not terminate the WakeLock mid-timer.
 */
class CaffeineKeepAliveService : Service() {

    companion object {
        private const val CHANNEL_ID = "quickflow_caffeine"
        private const val NOTIF_ID = 4102
        private const val ACTION_START = "io.github.quickflow.action.CAFFEINE_START"
        private const val ACTION_STOP = "io.github.quickflow.action.CAFFEINE_STOP"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_SUBTITLE = "subtitle"

        @Volatile
        private var isRunning = false

        fun start(context: Context, mode: CaffeineMode, remainingText: String) {
            val intent = Intent(context, CaffeineKeepAliveService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TITLE, "咖啡因常亮 · ${mode.label}")
                putExtra(EXTRA_SUBTITLE, "剩余：$remainingText（锁屏后自动关闭）")
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun updateNotificationIfRunning(context: Context, mode: CaffeineMode, remainingText: String) {
            if (!isRunning || !mode.isActive) return
            runCatching {
                val nm = context.getSystemService(NotificationManager::class.java) ?: return
                ensureChannel(context, nm)
                nm.notify(
                    NOTIF_ID,
                    buildNotification(
                        context = context,
                        title = "咖啡因常亮 · ${mode.label}",
                        subtitle = "剩余：$remainingText（锁屏后自动关闭）"
                    )
                )
            }
        }

        fun stop(context: Context) {
            isRunning = false
            runCatching {
                context.stopService(Intent(context, CaffeineKeepAliveService::class.java))
            }
        }

        private fun ensureChannel(context: Context, nm: NotificationManager) {
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.caffeine_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.caffeine_channel_desc)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }

        private fun buildNotification(context: Context, title: String, subtitle: String): Notification {
            val stopIntent = Intent(context, CaffeineKeepAliveService::class.java).apply {
                action = ACTION_STOP
            }
            val stopPending = PendingIntent.getService(
                context,
                1,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val openPending = PendingIntent.getActivity(
                context,
                2,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_tile_caffeine)
                .setContentTitle(title)
                .setContentText(subtitle)
                .setOngoing(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openPending)
                .addAction(0, context.getString(R.string.action_turn_off), stopPending)
                .build()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            CaffeineController.turnOff(this)
            stopSelf()
            return START_NOT_STICKY
        }

        val nm = getSystemService(NotificationManager::class.java)
        if (nm != null) {
            ensureChannel(this, nm)
        }
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "咖啡因常亮已开启"
        val subtitle = intent?.getStringExtra(EXTRA_SUBTITLE) ?: "锁屏后自动关闭"
        val notification = buildNotification(this, title, subtitle)

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, notification)
            }
            isRunning = true
        }.onFailure {
            isRunning = false
            stopSelf()
        }

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        super.onDestroy()
    }
}
