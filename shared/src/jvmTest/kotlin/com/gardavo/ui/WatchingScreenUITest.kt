package com.gardavo.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.gardavo.engine.GuardConfig
import com.gardavo.engine.WatcherState
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class WatchingScreenUITest {
    @Test
    fun theHeartbeatTraceTellsScreenReadersWhetherHeartbeatsAreOnTimeLateOrMissing() = runDesktopComposeUiTest {
        var now by mutableLongStateOf(1_000L)
        setContent {
            GardavoTheme {
                WatchingScreen(WatcherState.Watching(lastHeartbeatAt = 0L), now, GuardConfig())
            }
        }

        onNodeWithContentDescription("Heartbeats arriving on time").assertExists()
        now = 3_500L
        onNodeWithContentDescription("Heartbeat late").assertExists()
        now = 5_000L
        onNodeWithContentDescription("Heartbeats missing").assertExists()
        assertTrue(onAllNodesWithText("Last heartbeat", substring = true).fetchSemanticsNodes().isEmpty())
    }
}
