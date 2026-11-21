package com.gardavo.session

import com.gardavo.engine.GuardConfig
import com.gardavo.engine.TriggerReason
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopSettingsStoreTest {
    @Test
    fun settingsAreTheSameAfterTheStoreIsReopened() =
        withTemporaryDirectory { directory ->
            val settings =
                StoredSettings(
                    config = GuardConfig(countdownMillis = 20_000L, triggers = setOf(TriggerReason.INPUT)),
                    appearance = Appearance.DARK,
                )
            val firstLaunch = DesktopSettingsStore(directory)
            assertNull(firstLaunch.read())

            firstLaunch.write(encodeSettings(StoredSettings()))
            firstLaunch.write(encodeSettings(settings))

            assertEquals(settings, decodeSettings(DesktopSettingsStore(directory).read()))
            assertEquals(listOf("settings.json"), Files.list(directory).use { files -> files.map { it.fileName.toString() }.toList() })
        }

    @Test
    fun firstSaveCreatesTheConfigurationDirectory() =
        withTemporaryDirectory { parent ->
            val directory = parent.resolve("gardavo")
            DesktopSettingsStore(directory).write("{}")
            assertTrue(Files.isRegularFile(directory.resolve("settings.json")))
        }

    private fun withTemporaryDirectory(block: (Path) -> Unit) {
        val directory = Files.createTempDirectory("gardavo-settings-test")
        try {
            block(directory)
        } finally {
            directory.toFile().deleteRecursively()
        }
    }
}
