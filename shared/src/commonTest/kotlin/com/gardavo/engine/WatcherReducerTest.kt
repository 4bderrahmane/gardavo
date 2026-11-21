package com.gardavo.engine

import kotlin.test.Test
import kotlin.test.assertEquals

class WatcherReducerTest {
    @Test
    fun idleWatcherIgnoresClockTicks() {
        val result = reduceWatcher(WatcherState.NotWatching, WatcherEvent.Tick, 30_000L, GuardConfig())
        assertEquals(WatcherState.NotWatching, result.state)
        assertEquals(emptyList(), result.effects)
    }

    @Test
    fun startingWatchSeedsHeartbeatTime() {
        val config = GuardConfig()

        val byWatchStarted = reduceWatcher(WatcherState.NotWatching, WatcherEvent.WatchStarted, 5_000L, config)
        assertEquals(WatcherState.Watching(lastHeartbeatAt = 5_000L), byWatchStarted.state)
        assertEquals(emptyList(), byWatchStarted.effects)

        val byArmReceived = reduceWatcher(WatcherState.NotWatching, WatcherEvent.ArmReceived, 6_500L, config)
        assertEquals(WatcherState.Watching(lastHeartbeatAt = 6_500L), byArmReceived.state)
        assertEquals(emptyList(), byArmReceived.effects)
    }

    @Test
    fun receivingHeartbeatRefreshesDeadline() {
        val config = GuardConfig()
        val watching = WatcherState.Watching(lastHeartbeatAt = 1_000L)

        val refreshedByHeartbeat = reduceWatcher(watching, WatcherEvent.HeartbeatReceived, 2_800L, config)
        assertEquals(WatcherState.Watching(lastHeartbeatAt = 2_800L), refreshedByHeartbeat.state)
        assertEquals(emptyList(), refreshedByHeartbeat.effects)

        val refreshedByArm = reduceWatcher(watching, WatcherEvent.ArmReceived, 3_200L, config)
        assertEquals(WatcherState.Watching(lastHeartbeatAt = 3_200L), refreshedByArm.state)
        assertEquals(emptyList(), refreshedByArm.effects)
    }

    @Test
    fun threeMissedHeartbeatsStartLinkLostAlarmAtThreshold() {
        val config = GuardConfig(heartbeatMillis = 2_000L, missedHeartbeatThreshold = 3)
        val watching = WatcherState.Watching(lastHeartbeatAt = 1_000L)

        val beforeThreshold = reduceWatcher(watching, WatcherEvent.Tick, 6_999L, config)
        assertEquals(watching, beforeThreshold.state)
        assertEquals(emptyList(), beforeThreshold.effects)

        val atThreshold = reduceWatcher(watching, WatcherEvent.Tick, 7_000L, config)
        assertEquals(WatcherState.Alarm(reason = TriggerReason.LINK_LOST), atThreshold.state)
        assertEquals(listOf(Effect.StartSiren), atThreshold.effects)

        val afterThreshold = reduceWatcher(watching, WatcherEvent.Tick, 8_500L, config)
        assertEquals(WatcherState.Alarm(reason = TriggerReason.LINK_LOST), afterThreshold.state)
        assertEquals(listOf(Effect.StartSiren), afterThreshold.effects)
    }

    @Test
    fun configuredLinkLossTimeMovesTheLinkLostDeadline() {
        val config = GuardConfig(heartbeatMillis = 2_000L, missedHeartbeatThreshold = 10)
        val watching = WatcherState.Watching(lastHeartbeatAt = 1_000L)
        assertEquals(20_000L, config.linkLossMillis)

        assertEquals(Transition<WatcherState>(watching), reduceWatcher(watching, WatcherEvent.Tick, 20_999L, config))
        val atDeadline = reduceWatcher(watching, WatcherEvent.Tick, 21_000L, config)
        assertEquals(WatcherState.Alarm(reason = TriggerReason.LINK_LOST), atDeadline.state)
        assertEquals(listOf(Effect.StartSiren), atDeadline.effects)
    }

    @Test
    fun triggerMessageImmediatelyStartsAlarm() {
        val config = GuardConfig()
        val watching = WatcherState.Watching(lastHeartbeatAt = 1_000L)

        for (reason in TriggerReason.entries) {
            val result = reduceWatcher(watching, WatcherEvent.TriggerReceived(reason), 1_500L, config)
            assertEquals(WatcherState.Alarm(reason = reason), result.state)
            assertEquals(listOf(Effect.StartSiren), result.effects)
        }
    }

    @Test
    fun disarmButtonSendsDisarmAndStopsSiren() {
        val config = GuardConfig()
        val activeStates =
            listOf(
                WatcherState.Watching(lastHeartbeatAt = 1_000L),
                WatcherState.Alarm(reason = TriggerReason.INPUT),
            )

        for (state in activeStates) {
            val requested = reduceWatcher(state, WatcherEvent.DisarmRequested, 4_000L, config)
            assertEquals(WatcherState.NotWatching, requested.state)
            assertEquals(
                listOf(Effect.RequestRemoteDisarm, Effect.StopSiren),
                requested.effects,
            )

            val received = reduceWatcher(state, WatcherEvent.DisarmReceived, 4_000L, config)
            assertEquals(WatcherState.NotWatching, received.state)
            assertEquals(listOf(Effect.StopSiren), received.effects)
        }
    }

    @Test
    fun ignoredEventsLeaveWatcherStateUnchanged() {
        val config = GuardConfig(heartbeatMillis = 2_000L, missedHeartbeatThreshold = 3)
        val watching = WatcherState.Watching(lastHeartbeatAt = 1_000L)
        val alarm = WatcherState.Alarm(reason = TriggerReason.POWER_CHANGED)

        val ignoredPairs =
            listOf(
                WatcherState.NotWatching to WatcherEvent.Tick,
                WatcherState.NotWatching to WatcherEvent.HeartbeatReceived,
                WatcherState.NotWatching to WatcherEvent.TriggerReceived(TriggerReason.INPUT),
                WatcherState.NotWatching to WatcherEvent.DisarmRequested,
                WatcherState.NotWatching to WatcherEvent.DisarmReceived,
                watching to WatcherEvent.WatchStarted,
                watching to WatcherEvent.Tick,
                alarm to WatcherEvent.WatchStarted,
                alarm to WatcherEvent.Tick,
                alarm to WatcherEvent.ArmReceived,
                alarm to WatcherEvent.HeartbeatReceived,
                alarm to WatcherEvent.TriggerReceived(TriggerReason.MOTION),
            )

        for ((state, event) in ignoredPairs) {
            val result = reduceWatcher(state, event, 2_000L, config)
            assertEquals(state, result.state)
            assertEquals(emptyList(), result.effects)
        }
    }
}
