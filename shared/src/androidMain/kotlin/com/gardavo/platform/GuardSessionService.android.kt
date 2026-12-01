package com.gardavo.platform

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.gardavo.shared.R

/**
 * A foreground service that runs while a role screen holds the link or a session runs. Android stops a plain
 * background service soon after the app leaves the screen, and Doze can cut the network of apps that run no
 * foreground service.
 */
class GuardSessionService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        onServiceStarted(this)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (running === this) running = null
        super.onDestroy()
    }

    private fun enterForeground() {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(this), type)
    }

    private fun leaveForeground() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        private const val NOTIFICATION_ID = 1
        private const val CHANNEL_ID = "guard_session"

        private val mainThread = Handler(Looper.getMainLooper())

        // Read and written on the main thread only, where the service's own callbacks run too.
        private var linkHeld = false
        private var sessionRunning = false
        private var startPending = false
        private var running: GuardSessionService? = null

        private val wanted: Boolean
            get() = linkHeld || sessionRunning

        internal fun holdLink(context: Context) = update(context) { linkHeld = true }

        internal fun releaseLink(context: Context) = update(context) { linkHeld = false }

        internal fun startSession(context: Context) = update(context) { sessionRunning = true }

        internal fun endSession(context: Context) = update(context) { sessionRunning = false }

        internal fun refreshNotification(context: Context) = update(context) {}

        // Every change is posted, never run in place, so changes take effect in the order they were made.
        private fun update(context: Context, change: () -> Unit) {
            mainThread.post {
                change()
                val service = running
                when {
                    // A start still pending stops itself once it has entered the foreground.
                    !wanted -> {
                        running = null
                        service?.leaveForeground()
                    }

                    service != null -> service.enterForeground()

                    !startPending -> startPending = start(context)
                }
            }
        }

        private fun start(context: Context): Boolean = try {
            ContextCompat.startForegroundService(context, Intent(context, GuardSessionService::class.java))
            true
        } catch (_: IllegalStateException) {
            // Android 12 and later refuse while the app is in the background, so the session runs without the service.
            false
        }

        // A service started for the foreground must enter it before it may stop.
        private fun onServiceStarted(service: GuardSessionService) {
            startPending = false
            service.enterForeground()
            if (wanted) running = service else service.leaveForeground()
        }

        private fun notification(context: Context): Notification {
            NotificationManagerCompat.from(context).createNotificationChannel(
                NotificationChannelCompat
                    .Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                    .setName("Guard session")
                    .setDescription("Shown while Gardavo keeps the link to your other device open or a session running.")
                    .build(),
            )
            val (title, text) =
                if (sessionRunning) {
                    "Guard session running" to "Gardavo stays awake until the session ends."
                } else {
                    "Gardavo is running" to "Keeping the link to your other device open."
                }
            return NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_session_notification)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(openAppIntent(context))
                .setOngoing(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .build()
        }

        private fun openAppIntent(context: Context): PendingIntent? {
            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
            return PendingIntent.getActivity(context, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
    }
}
