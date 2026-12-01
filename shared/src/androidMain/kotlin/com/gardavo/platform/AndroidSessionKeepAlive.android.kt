package com.gardavo.platform

import android.app.Activity
import android.content.Context
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.view.WindowManager

/**
 * Runs [GuardSessionService] while a role screen holds the link or a session runs, and keeps the CPU and Wi-Fi awake
 * and the activity window on during a session.
 */
class AndroidSessionKeepAlive(
    context: Context,
    private val activity: Activity? = context as? Activity,
) : SessionKeepAlive {
    private val appContext: Context = context.applicationContext
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun holdLink() {
        GuardSessionService.holdLink(appContext)
    }

    override fun releaseLink() {
        GuardSessionService.releaseLink(appContext)
    }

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
        GuardSessionService.startSession(appContext)
    }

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
        GuardSessionService.endSession(appContext)
    }

    private companion object {
        private const val MAX_SESSION_LOCK_MILLIS = 60L * 60L * 1_000L
    }
}
