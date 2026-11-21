package com.gardavo.session

interface SettingsStore {
    /** Returns the saved settings, or null when nothing has been saved or the saved copy cannot be read. */
    fun read(): String?

    fun write(encodedSettings: String)
}

class InMemorySettingsStore(
    private var saved: String? = null,
) : SettingsStore {
    override fun read(): String? = saved

    override fun write(encodedSettings: String) {
        saved = encodedSettings
    }
}
