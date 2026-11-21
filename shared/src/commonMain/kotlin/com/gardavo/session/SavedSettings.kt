package com.gardavo.session

import com.gardavo.engine.GuardConfig
import com.gardavo.engine.TriggerReason
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal data class StoredSettings(
    val config: GuardConfig = GuardConfig(),
    val appearance: Appearance = Appearance.SYSTEM,
)

/** The fields of [GuardConfig] the owner can change. The heartbeat interval is fixed, so both devices agree on it. */
@Serializable
private data class SavedSettings(
    val countdownMillis: Long,
    val graceMillis: Long,
    val missedHeartbeatThreshold: Int,
    val triggers: Set<TriggerReason>,
    val appearance: Appearance = Appearance.SYSTEM,
)

// An appearance written by a newer version reads as the default instead of discarding the rest.
private val settingsJson =
    Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

/**
 * True when [config] is safe to run: positive timings and guard triggers only. Input stays on, because a tap on
 * the armed screen is how the owner reaches the PIN prompt.
 */
internal fun isUsableSettings(config: GuardConfig): Boolean =
    config.countdownMillis > 0L &&
        config.graceMillis > 0L &&
        config.missedHeartbeatThreshold > 0 &&
        TriggerReason.INPUT in config.triggers &&
        GuardConfig.GUARD_TRIGGERS.containsAll(config.triggers)

internal fun encodeSettings(settings: StoredSettings): String =
    settingsJson.encodeToString(
        SavedSettings.serializer(),
        SavedSettings(
            countdownMillis = settings.config.countdownMillis,
            graceMillis = settings.config.graceMillis,
            missedHeartbeatThreshold = settings.config.missedHeartbeatThreshold,
            triggers = settings.config.triggers,
            appearance = settings.appearance,
        ),
    )

/**
 * Applies saved settings to [defaults]. Missing or unreadable text gives the defaults. Guard settings that could
 * not run are replaced by [defaults] while a valid appearance is kept.
 */
internal fun decodeSettings(
    encoded: String?,
    defaults: GuardConfig = GuardConfig(),
): StoredSettings {
    val saved =
        encoded?.let { runCatching { settingsJson.decodeFromString(SavedSettings.serializer(), it) }.getOrNull() }
            ?: return StoredSettings(config = defaults)
    val restored =
        defaults.copy(
            countdownMillis = saved.countdownMillis,
            graceMillis = saved.graceMillis,
            missedHeartbeatThreshold = saved.missedHeartbeatThreshold,
            triggers = saved.triggers,
        )
    return StoredSettings(
        config = if (isUsableSettings(restored)) restored else defaults,
        appearance = saved.appearance,
    )
}
