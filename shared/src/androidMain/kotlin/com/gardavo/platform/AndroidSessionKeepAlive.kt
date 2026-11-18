package com.gardavo.platform

import android.app.Activity
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import android.view.WindowManager

/** Keeps the CPU and Wi-Fi awake during a session and the activity window awake while visible. */
class AndroidSessionKeepAlive(
    context: Context,
    private val activity: Activity? = context as? Activity,
) : SessionKeepAlive {
    private val appContext: Context = context.applicationContext
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    /** Starts the service and acquires the session locks. */
    @Synchronized
    override fun acquire() {
        if (wakeLock == null) {
            val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            wakeLock =
                powerManager
                    ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Gardavo::SessionWakeLock")
                    ?.apply {
                        setReferenceCounted(false)
                        runCatching { acquire(MAX_SESSION_LOCK_MILLIS) }
                    }
        }
        if (wifiLock == null) {
            val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            // Guard sessions need Wi-Fi with the screen off. The low-latency lock requires API 29
            // and has screen-on restrictions on Android 10 through 13.
            @Suppress("DEPRECATION")
            wifiLock =
                wifiManager
                    ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Gardavo::SessionWifiLock")
                    ?.apply {
                        setReferenceCounted(false)
                        runCatching { acquire() }
                    }
        }
        activity?.runOnUiThread {
            activity.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        runCatching {
            appContext.startService(Intent(appContext, GuardSessionService::class.java))
        }
    }

    /** Stops the service and restores the device's usual sleep policy. */
    @Synchronized
    override fun release() {
        wakeLock?.let { lock ->
            if (lock.isHeld) {
                runCatching { lock.release() }
            }
        }
        wakeLock = null

        wifiLock?.let { lock ->
            if (lock.isHeld) {
                runCatching { lock.release() }
            }
        }
        wifiLock = null

        activity?.runOnUiThread {
            activity.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        runCatching {
            appContext.stopService(Intent(appContext, GuardSessionService::class.java))
        }
    }

    private companion object {
        private const val MAX_SESSION_LOCK_MILLIS = 60L * 60L * 1_000L
    }
}

/** Started service for an active guard or watch session. */
class GuardSessionService : Service() {
    /** Sessions start and stop the service by intent, so it needs no binder. */
    override fun onBind(intent: Intent?): IBinder? = null

    /** Asks Android to restart the service if it kills the process. */
    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int = START_STICKY
}
