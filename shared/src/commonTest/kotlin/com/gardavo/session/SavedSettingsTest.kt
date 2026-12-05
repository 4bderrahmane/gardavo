package com.gardavo.session

import com.gardavo.engine.GuardConfig
import com.gardavo.engine.TriggerReason
import com.gardavo.transport.RelayEndpoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SavedSettingsTest {
    @Test
    fun savedPreferencesRoundTrip() {
        val settings =
            StoredSettings(
                config = GuardConfig(
                    countdownMillis = 3_000L,
                    graceMillis = 15_000L,
                    missedHeartbeatThreshold = 10,
                    triggers = setOf(TriggerReason.INPUT, TriggerReason.DEVICE_CHANGED),
                    sirenEnabled = false,
                ),
                appearance = Appearance.DARK,
                relayEndpoint = RelayEndpoint.parse("wss://relay.example.org:8443"),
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
    fun settingsSavedBeforeTheSirenSwitchKeepTheSirenOn() {
        assertTrue(decodeSettings(savedText(triggers = """["INPUT"]""")).config.sirenEnabled)
        assertFalse(decodeSettings(savedText(triggers = """["INPUT"]""", extra = ""","sirenEnabled":false""")).config.sirenEnabled)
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
    fun missingOrInvalidRelayAddressUsesTheBuiltInRelayAndKeepsOtherSettings() {
        val expected =
            StoredSettings(
                config = GuardConfig(countdownMillis = 3_000L, triggers = setOf(TriggerReason.INPUT)),
                appearance = Appearance.DARK,
            )
        for (relay in listOf("", ""","relayAddress":"ws://relay.example.org"""")) {
            val text = savedText(triggers = """["INPUT"]""", extra = ""","appearance":"DARK"""" + relay)
            assertEquals(expected, decodeSettings(text))
        }
        assertEquals("wss://relay.4bderrahmane.com", expected.relayEndpoint.address)
        assertFalse("relayAddress" in encodeSettings(expected))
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
