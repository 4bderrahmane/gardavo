package com.gardavo.session

import com.gardavo.engine.GuardConfig
import com.gardavo.engine.TriggerReason
import com.gardavo.transport.RelayEndpoint
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal data class StoredSettings(
    val config: GuardConfig = GuardConfig(),
    val appearance: Appearance = Appearance.SYSTEM,
    val relayEndpoint: RelayEndpoint = RelayEndpoint.DEFAULT,
)

/** Leaves out the heartbeat interval, which is fixed so both devices agree on it. */
@Serializable
private data class SavedSettings(
    val countdownMillis: Long,
    val graceMillis: Long,
    val missedHeartbeatThreshold: Int,
    val triggers: Set<TriggerReason>,
    val appearance: Appearance = Appearance.SYSTEM,
    /** The triggers the saving version could switch on or off. Null in files written before it was saved. */
    val knownTriggers: Set<TriggerReason>? = null,
    val relayAddress: String? = null,
    val sirenEnabled: Boolean = true,
)

/** What a version that did not save [SavedSettings.knownTriggers] could switch. */
private val TRIGGERS_KNOWN_BEFORE_HEADPHONES =
    setOf(TriggerReason.POWER_CHANGED, TriggerReason.DEVICE_CHANGED, TriggerReason.INPUT, TriggerReason.MOTION)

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
internal fun isUsableSettings(config: GuardConfig): Boolean = config.countdownMillis > 0L &&
    config.graceMillis > 0L &&
    config.missedHeartbeatThreshold > 0 &&
    TriggerReason.INPUT in config.triggers &&
    GuardConfig.GUARD_TRIGGERS.containsAll(config.triggers)

internal fun encodeSettings(settings: StoredSettings): String = settingsJson.encodeToString(
    SavedSettings.serializer(),
    SavedSettings(
        countdownMillis = settings.config.countdownMillis,
        graceMillis = settings.config.graceMillis,
        missedHeartbeatThreshold = settings.config.missedHeartbeatThreshold,
        triggers = settings.config.triggers,
        appearance = settings.appearance,
        knownTriggers = GuardConfig.GUARD_TRIGGERS,
        relayAddress = settings.relayEndpoint.takeUnless { it == RelayEndpoint.DEFAULT }?.address,
        sirenEnabled = settings.config.sirenEnabled,
    ),
)

/** A trigger added after the settings were saved takes its default, so an older file does not switch it off. */
internal fun decodeSettings(encoded: String?, defaults: GuardConfig = GuardConfig()): StoredSettings {
    val saved =
        encoded?.let { text -> runCatching { settingsJson.decodeFromString(SavedSettings.serializer(), text) }.getOrNull() }
            ?: return StoredSettings(config = defaults)
    val restored =
        defaults.copy(
            countdownMillis = saved.countdownMillis,
            graceMillis = saved.graceMillis,
            missedHeartbeatThreshold = saved.missedHeartbeatThreshold,
            triggers = saved.triggers + (defaults.triggers - (saved.knownTriggers ?: TRIGGERS_KNOWN_BEFORE_HEADPHONES)),
            sirenEnabled = saved.sirenEnabled,
        )
    val relay = saved.relayAddress?.let { address -> runCatching { RelayEndpoint.parse(address) }.getOrNull() }
    return StoredSettings(
        config = if (isUsableSettings(restored)) restored else defaults,
        appearance = saved.appearance,
        relayEndpoint = relay ?: RelayEndpoint.DEFAULT,
    )
}
