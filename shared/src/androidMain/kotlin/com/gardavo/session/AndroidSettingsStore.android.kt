package com.gardavo.session

import android.content.Context
import android.content.SharedPreferences

class AndroidSettingsStore(
    context: Context,
) : SettingsStore {
    private val preferences: SharedPreferences = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    override fun read(): String? = preferences.getString(KEY, null)

    /** Saves [encodedSettings] in the background, so a change on the main thread does not wait for the disk. */
    override fun write(encodedSettings: String) {
        preferences.edit().putString(KEY, encodedSettings).apply()
    }

    private companion object {
        const val PREFERENCES_NAME = "gardavo_settings"
        const val KEY = "settings"
    }
}
