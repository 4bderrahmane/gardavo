package com.gardavo.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.gardavo.engine.GuardConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class NarrowLayoutUiTest {
    @Test
    fun headerActionsMoveAboveATitleThatWouldNotFitBesideThemOnAPhone() =
        runAtWidth(PHONE_WIDTH) {
            setScaledContent { SetUpHeader(withBack = false, title = WATCH_TITLE) }

            val title = onNodeWithText(WATCH_TITLE, useUnmergedTree = true)
            assertEquals(1, title.lineCount())
            assertTrue(title.getBoundsInRoot().top >= onNodeWithContentDescription(SETTINGS_LABEL).getBoundsInRoot().bottom)
        }

    @Test
    fun headerActionsStayBesideTheTitleOnAWideScreen() =
        runAtWidth(DESKTOP_WIDTH) {
            setScaledContent { SetUpHeader(withBack = false) }

            val title = onNodeWithText(SET_UP_TITLE, useUnmergedTree = true).getBoundsInRoot()
            val settings = onNodeWithContentDescription(SETTINGS_LABEL).getBoundsInRoot()
            assertTrue(title.top < settings.bottom && settings.top < title.bottom)
            assertTrue(title.right <= settings.left)
        }

    @Test
    fun theBackArrowSitsAboveTheTitleSoTitleAndSubtitleShareAnEdge() {
        for (width in listOf(PHONE_WIDTH, DESKTOP_WIDTH)) {
            runAtWidth(width) {
                setScaledContent { SetUpHeader(withBack = true) }

                val title = onNodeWithText(SET_UP_TITLE, useUnmergedTree = true).getBoundsInRoot()
                val subtitle = onNodeWithText(SET_UP_SUBTITLE, useUnmergedTree = true).getBoundsInRoot()
                val back = onNodeWithContentDescription(BACK_LABEL).getBoundsInRoot()
                val settings = onNodeWithContentDescription(SETTINGS_LABEL).getBoundsInRoot()
                assertTrue(title.top >= back.bottom, "at $width")
                assertTrue(back.top < settings.bottom && settings.top < back.bottom, "at $width")
                assertTrue(back.right <= settings.left, "at $width")
                assertEquals(title.left, subtitle.left, "at $width")
            }
        }
    }

    @Test
    fun aShortTitleKeepsItsActionsBesideItOnAPhone() =
        runAtWidth(PHONE_WIDTH) {
            setScaledContent { SettingsScreen(settings = GuardConfig(), onChange = {}, onDone = {}) }

            val title = onNodeWithText("Settings", useUnmergedTree = true).getBoundsInRoot()
            val done = onNodeWithText("Done").getBoundsInRoot()
            assertTrue(title.top < done.bottom && done.top < title.bottom)
        }

    @Test
    fun choiceLabelsStayOnOneLineAtLargeFontSizesOnAPhone() {
        for (fontScale in listOf(1f, 1.3f, 2f)) {
            runAtWidth(PHONE_WIDTH) {
                setScaledContent(fontScale) { SettingsScreen(settings = GuardConfig(), onChange = {}, onDone = {}) }

                for (label in listOf("System", "Light", "Dark", "3s", "20s", "30s")) {
                    val nodes = onAllNodesWithText(label, useUnmergedTree = true).fetchSemanticsNodes()
                    assertTrue(nodes.isNotEmpty(), label)
                    nodes.forEach { assertEquals(1, it.lineCount(), "$label at $fontScale") }
                }
            }
        }
    }

    @Composable
    private fun SetUpHeader(
        withBack: Boolean,
        title: String = SET_UP_TITLE,
    ) {
        ScreenColumn {
            ScreenHeader(title = title, subtitle = SET_UP_SUBTITLE, onBack = if (withBack) ({}) else null) {
                SettingsButton(onClick = {})
            }
        }
    }

    private fun runAtWidth(
        width: Int,
        block: ComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(width, WINDOW_HEIGHT) { block() }

    /** The test window has a density of 1, so its pixels are the dp a phone of the same width would have. */
    private fun ComposeUiTest.setScaledContent(
        fontScale: Float = 1f,
        content: @Composable () -> Unit,
    ) = setContent {
        CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
            GardavoTheme(darkTheme = false) { content() }
        }
    }

    private fun SemanticsNodeInteraction.lineCount(): Int = fetchSemanticsNode().lineCount()

    private fun SemanticsNode.lineCount(): Int {
        val layouts = mutableListOf<TextLayoutResult>()
        config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        return layouts.single().lineCount
    }

    private companion object {
        const val SET_UP_TITLE = "Set up the guard"
        const val SET_UP_SUBTITLE = "This device stays here and is watched."
        const val WATCH_TITLE = "Watch the other device"
        const val PHONE_WIDTH = 360
        const val DESKTOP_WIDTH = 800
        const val WINDOW_HEIGHT = 1600
    }
}
