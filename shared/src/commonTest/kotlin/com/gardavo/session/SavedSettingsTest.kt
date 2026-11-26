package com.gardavo.session

import com.gardavo.engine.GuardConfig
import com.gardavo.engine.TriggerReason
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SavedSettingsTest {
    @Test
    fun savedSettingsRoundTripTheEditableFieldsAndTheAppearance() {
        val settings =
            StoredSettings(
                config =
                    GuardConfig(
                        countdownMillis = 3_000L,
                        graceMillis = 15_000L,
                        missedHeartbeatThreshold = 10,
                        triggers = setOf(TriggerReason.INPUT, TriggerReason.DEVICE_CHANGED),
                    ),
                appearance = Appearance.DARK,
            )
        assertEquals(settings, decodeSettings(encodeSettings(settings)))
        for (appearance in Appearance.entries) {
            val chosen = StoredSettings(appearance = appearance)
            assertEquals(chosen, decodeSettings(encodeSettings(chosen)))
        }
    }

    @Test
    fun heartbeatIntervalComesFromTheDefaultsNotTheSavedText() {
        val defaults = GuardConfig(heartbeatMillis = 1_000L)
        val saved = StoredSettings(config = GuardConfig(heartbeatMillis = 9_000L, countdownMillis = 5_000L))
        val decoded = decodeSettings(encodeSettings(saved), defaults).config
        assertEquals(1_000L, decoded.heartbeatMillis)
        assertEquals(5_000L, decoded.countdownMillis)
    }

    @Test
    fun missingOrMalformedTextFallsBackToDefaults() {
        val defaults = StoredSettings()
        assertEquals(defaults, decodeSettings(null))
        assertEquals(defaults, decodeSettings(""))
        assertEquals(defaults, decodeSettings("not json"))
        assertEquals(defaults, decodeSettings("""{"countdownMillis":"soon"}"""))
        assertEquals(defaults, decodeSettings(savedText(triggers = """["TELEPATHY"]""")))
    }

    @Test
    fun unknownKeysAreIgnored() {
        val text = savedText(triggers = """["INPUT"]""", extra = ""","sound":"chime"""")
        assertEquals(GuardConfig(countdownMillis = 3_000L, triggers = setOf(TriggerReason.INPUT)), decodeSettings(text).config)
    }

    @Test
    fun triggersAddedAfterTheSettingsWereSavedStartOnAndSavedChoicesStay() {
        val beforeHeadphones = decodeSettings(savedText(triggers = """["INPUT","MOTION"]""", knownTriggers = null))
        assertEquals(setOf(TriggerReason.INPUT, TriggerReason.MOTION, TriggerReason.HEADPHONES_CHANGED), beforeHeadphones.config.triggers)

        val headphonesOff = StoredSettings(GuardConfig(triggers = GuardConfig.GUARD_TRIGGERS - TriggerReason.HEADPHONES_CHANGED))
        assertEquals(headphonesOff, decodeSettings(encodeSettings(headphonesOff)))
    }

    @Test
    fun missingOrUnknownAppearanceFollowsTheSystem() {
        val older = decodeSettings(savedText(triggers = """["INPUT"]"""))
        assertEquals(Appearance.SYSTEM, older.appearance)
        assertEquals(3_000L, older.config.countdownMillis)

        val newer = decodeSettings(savedText(triggers = """["INPUT"]""", extra = ""","appearance":"SEPIA""""))
        assertEquals(Appearance.SYSTEM, newer.appearance)
        assertEquals(3_000L, newer.config.countdownMillis)
    }

    @Test
    fun unusableSavedSettingsFallBackToDefaults() {
        val unusable =
            listOf(
                GuardConfig(countdownMillis = 0L),
                GuardConfig(graceMillis = -1L),
                GuardConfig(missedHeartbeatThreshold = 0),
                GuardConfig(triggers = GuardConfig.GUARD_TRIGGERS - TriggerReason.INPUT),
                GuardConfig(triggers = GuardConfig.GUARD_TRIGGERS + TriggerReason.LINK_LOST),
            )
        for (config in unusable) {
            assertFalse(isUsableSettings(config), "$config")
            val decoded = decodeSettings(encodeSettings(StoredSettings(config, Appearance.LIGHT)))
            assertEquals(StoredSettings(GuardConfig(), Appearance.LIGHT), decoded, "$config")
        }
        assertTrue(isUsableSettings(GuardConfig()))
        assertTrue(isUsableSettings(GuardConfig(triggers = setOf(TriggerReason.INPUT))))
    }

    private fun savedText(
        triggers: String,
        extra: String = "",
        knownTriggers: Set<TriggerReason>? = GuardConfig.GUARD_TRIGGERS,
    ): String {
        val known = knownTriggers?.joinToString(",", prefix = ""","knownTriggers":[""", postfix = "]") { "\"$it\"" }.orEmpty()
        return """{"countdownMillis":3000,"graceMillis":5000,"missedHeartbeatThreshold":3,"triggers":$triggers$known$extra}"""
    }
}
