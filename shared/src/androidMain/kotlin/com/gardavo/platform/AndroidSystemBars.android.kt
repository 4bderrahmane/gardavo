package com.gardavo.platform

import android.app.Activity
import androidx.core.view.WindowCompat

class AndroidSystemBars(
    private val activity: Activity,
) : SystemBars {
    override fun matchTheme(darkTheme: Boolean) {
        val window = activity.window
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !darkTheme
            isAppearanceLightNavigationBars = !darkTheme
        }
    }
}
