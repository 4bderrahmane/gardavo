package com.gardavo.engine

import kotlin.test.Test
import kotlin.test.assertEquals

class GuardedReducerTest {
    @Test
    fun armRequestStartsCountdownAtConfiguredDeadline() {
        val result = reduceGuarded(GuardedState.Idle, GuardedEvent.ArmRequested, 1_000L, GuardConfig(countdownMillis = 450L))
        assertEquals(GuardedState.Arming(endsAt = 1_450L), result.state)
        assertEquals(listOf(Effect.PublishGuardedState), result.effects)
    }

    @Test
    fun countdownExpiryRequestsSnapshotAndSnapshotArmsGuard() {
        val config = GuardConfig()
        val arming = GuardedState.Arming(endsAt = 1_500L)

        val beforeDeadline = reduceGuarded(arming, GuardedEvent.Tick, 1_499L, config)
        assertEquals(arming, beforeDeadline.state)
        assertEquals(emptyList(), beforeDeadline.effects)

        val atDeadline = reduceGuarded(arming, GuardedEvent.Tick, 1_500L, config)
        val awaitingSnapshot = arming.copy(snapshotRequested = true)
        assertEquals(awaitingSnapshot, atDeadline.state)
        assertEquals(listOf(Effect.RequestSnapshot), atDeadline.effects)

        val afterDeadline = reduceGuarded(arming, GuardedEvent.Tick, 1_600L, config)
        assertEquals(awaitingSnapshot, afterDeadline.state)
        assertEquals(listOf(Effect.RequestSnapshot), afterDeadline.effects)

        val baseline = DeviceSnapshot(onExternalPower = true, attachedDevices = setOf("usb-mouse"))
        val reading = GuardedEvent.SnapshotTaken(baseline)
        assertEquals(Transition<GuardedState>(arming), reduceGuarded(arming, reading, 1_499L, config))
        assertEquals(Transition<GuardedState>(arming), reduceGuarded(arming, reading, 1_501L, config))
        assertEquals(Transition<GuardedState>(awaitingSnapshot), reduceGuarded(atDeadline.state, GuardedEvent.Tick, 1_610L, config))
        val armed = reduceGuarded(atDeadline.state, reading, 1_620L, config)
        assertEquals(GuardedState.Armed(snapshot = baseline, lastHeartbeatAt = 1_620L), armed.state)
        assertEquals(
            listOf(Effect.ShowArmedScreen, Effect.PublishGuardedState, Effect.LockScreen),
            armed.effects,
        )
    }

    @Test
    fun failedBaselineCanBeRequestedAgainWhileArming() {
        val config = GuardConfig()
        val arming = GuardedState.Arming(endsAt = 100L)
        val requested = reduceGuarded(arming, GuardedEvent.Tick, 100L, config)
        val failed = reduceGuarded(requested.state, GuardedEvent.SnapshotFailed, 101L, config)
        assertEquals(Transition<GuardedState>(arming), failed)
        assertEquals(requested, reduceGuarded(failed.state, GuardedEvent.Tick, 102L, config))
    }

    @Test
    fun armedTickSendsHeartbeatWhenDue() {
        val config = GuardConfig(heartbeatMillis = 2_000L)
        val baseline = DeviceSnapshot(onExternalPower = true, attachedDevices = emptySet())
        val armed = GuardedState.Armed(snapshot = baseline, lastHeartbeatAt = 1_000L)

        val beforeDue = reduceGuarded(armed, GuardedEvent.Tick, 2_999L, config)
        assertEquals(armed, beforeDue.state)
        assertEquals(emptyList(), beforeDue.effects)

        val atDue = reduceGuarded(armed, GuardedEvent.Tick, 3_000L, config)
        assertEquals(GuardedState.Armed(snapshot = baseline, lastHeartbeatAt = 3_000L), atDue.state)
        assertEquals(listOf(Effect.SendHeartbeat), atDue.effects)

        val beforeNextDue = reduceGuarded(atDue.state, GuardedEvent.Tick, 4_999L, config)
        assertEquals(atDue.state, beforeNextDue.state)
        assertEquals(emptyList(), beforeNextDue.effects)

        val afterNextDue = reduceGuarded(atDue.state, GuardedEvent.Tick, 5_100L, config)
        assertEquals(GuardedState.Armed(snapshot = baseline, lastHeartbeatAt = 5_100L), afterNextDue.state)
        assertEquals(listOf(Effect.SendHeartbeat), afterNextDue.effects)
    }

    @Test
    fun snapshotDifferenceOrInputOrMotionStartsGraceAndReportsTrigger() {
        val config = GuardConfig(graceMillis = 5_000L)
        val baseline = DeviceSnapshot(onExternalPower = true, attachedDevices = setOf("usb-mouse"))
        val armed = GuardedState.Armed(snapshot = baseline, lastHeartbeatAt = 1_000L)

        val unchanged = reduceGuarded(armed, GuardedEvent.SnapshotTaken(baseline), 2_000L, config)
        assertEquals(armed, unchanged.state)
        assertEquals(emptyList(), unchanged.effects)

        val powerChangedSnapshot = baseline.copy(onExternalPower = false)
        val powerTriggered = reduceGuarded(armed, GuardedEvent.SnapshotTaken(powerChangedSnapshot), 2_000L, config)
        assertEquals(
            GuardedState.Suspicious(reason = TriggerReason.POWER_CHANGED, deadline = 7_000L),
            powerTriggered.state,
        )
        assertEquals(
            listOf(Effect.PublishGuardedState),
            powerTriggered.effects,
        )

        val deviceChangedSnapshot = baseline.copy(attachedDevices = emptySet())
        val deviceTriggered = reduceGuarded(armed, GuardedEvent.SnapshotTaken(deviceChangedSnapshot), 2_100L, config)
        assertEquals(
            GuardedState.Suspicious(reason = TriggerReason.DEVICE_CHANGED, deadline = 7_100L),
            deviceTriggered.state,
        )
        assertEquals(
            listOf(Effect.PublishGuardedState),
            deviceTriggered.effects,
        )

        val inputTriggered = reduceGuarded(armed, GuardedEvent.TriggerDetected(TriggerReason.INPUT), 2_200L, config)
        assertEquals(
            GuardedState.Suspicious(reason = TriggerReason.INPUT, deadline = 7_200L),
            inputTriggered.state,
        )
        assertEquals(
            listOf(Effect.PublishGuardedState),
            inputTriggered.effects,
        )

        val motionTriggered = reduceGuarded(armed, GuardedEvent.TriggerDetected(TriggerReason.MOTION), 2_300L, config)
        assertEquals(
            GuardedState.Suspicious(reason = TriggerReason.MOTION, deadline = 7_300L),
            motionTriggered.state,
        )
        assertEquals(
            listOf(Effect.PublishGuardedState),
            motionTriggered.effects,
        )
    }

    @Test
    fun disabledTriggersAreIgnoredWhileArmedAndEnabledOnesStillStartGrace() {
        val config =
            GuardConfig(
                graceMillis = 5_000L,
                triggers = setOf(TriggerReason.DEVICE_CHANGED, TriggerReason.INPUT),
            )
        val baseline = DeviceSnapshot(onExternalPower = true, attachedDevices = setOf("usb-mouse"))
        val armed = GuardedState.Armed(snapshot = baseline, lastHeartbeatAt = 1_000L)
        val ignored = Transition<GuardedState>(armed)

        val unplugged = GuardedEvent.SnapshotTaken(baseline.copy(onExternalPower = false))
        assertEquals(ignored, reduceGuarded(armed, unplugged, 2_000L, config))
        val moved = GuardedEvent.TriggerDetected(TriggerReason.MOTION)
        assertEquals(ignored, reduceGuarded(armed, moved, 2_000L, config))

        // An enabled change read together with a disabled one still triggers, under its own reason.
        val unpluggedAndRemoved =
            GuardedEvent.SnapshotTaken(DeviceSnapshot(onExternalPower = false, attachedDevices = emptySet()))
        val removed = reduceGuarded(armed, unpluggedAndRemoved, 2_100L, config)
        assertEquals(GuardedState.Suspicious(reason = TriggerReason.DEVICE_CHANGED, deadline = 7_100L), removed.state)
        assertEquals(listOf(Effect.PublishGuardedState), removed.effects)

        val touched = reduceGuarded(armed, GuardedEvent.TriggerDetected(TriggerReason.INPUT), 2_200L, config)
        assertEquals(GuardedState.Suspicious(reason = TriggerReason.INPUT, deadline = 7_200L), touched.state)

        val lost = GuardedEvent.TriggerDetected(TriggerReason.INPUT_MONITOR_LOST)
        val interrupted = reduceGuarded(armed, lost, 2_200L, config)
        assertEquals(GuardedState.Suspicious(TriggerReason.INPUT_MONITOR_LOST, deadline = 7_200L), interrupted.state)
        assertEquals(listOf(Effect.PublishGuardedState), interrupted.effects)
        assertEquals(ignored, reduceGuarded(armed, lost, 2_200L, config.copy(triggers = emptySet())))

        val inputOnly = config.copy(triggers = setOf(TriggerReason.INPUT))
        assertEquals(ignored, reduceGuarded(armed, unpluggedAndRemoved, 2_300L, inputOnly))
    }

    @Test
    fun unknownPowerReadingsDoNotReportAChargerChange() {
        val config = GuardConfig()
        val unknown = DeviceSnapshot(null, setOf("usb-mouse"))
        val armed = GuardedState.Armed(unknown, lastHeartbeatAt = 1_000L)
        val pluggedIn = unknown.copy(onExternalPower = true)
        val known = reduceGuarded(armed, GuardedEvent.SnapshotTaken(pluggedIn), 2_000L, config)
        assertEquals(Transition<GuardedState>(armed.copy(snapshot = pluggedIn)), known)
        val unreadable = reduceGuarded(known.state, GuardedEvent.SnapshotTaken(unknown), 3_000L, config)
        assertEquals(known, unreadable)

        val unplugged = unknown.copy(onExternalPower = false)
        val changed = reduceGuarded(unreadable.state, GuardedEvent.SnapshotTaken(unplugged), 4_000L, config)
        assertEquals(listOf(Effect.PublishGuardedState), changed.effects)
        val missingDevice = unknown.copy(attachedDevices = emptySet())
        val removed = reduceGuarded(known.state, GuardedEvent.SnapshotTaken(missingDevice), 4_000L, config)
        assertEquals(listOf(Effect.PublishGuardedState), removed.effects)
    }

    @Test
    fun unpluggingHeadphonesStartsGraceAndOutranksTheUsbChangeOfTheSameHeadset() {
        val config = GuardConfig(graceMillis = 5_000L)
        val baseline =
            DeviceSnapshot(
                onExternalPower = true,
                attachedDevices = setOf("usb-mouse", "usb-headset"),
                pluggedHeadphones = setOf("card 0: Headphone Jack", "usb-headset"),
            )
        val armed = GuardedState.Armed(snapshot = baseline, lastHeartbeatAt = 1_000L)

        val jackUnplugged = baseline.copy(pluggedHeadphones = setOf("usb-headset"))
        val unplugged = reduceGuarded(armed, GuardedEvent.SnapshotTaken(jackUnplugged), 2_000L, config)
        assertEquals(GuardedState.Suspicious(reason = TriggerReason.HEADPHONES_CHANGED, deadline = 7_000L), unplugged.state)
        assertEquals(listOf(Effect.PublishGuardedState), unplugged.effects)

        val headsetRemoved = baseline.copy(attachedDevices = setOf("usb-mouse"), pluggedHeadphones = setOf("card 0: Headphone Jack"))
        val removed = reduceGuarded(armed, GuardedEvent.SnapshotTaken(headsetRemoved), 2_100L, config)
        assertEquals(GuardedState.Suspicious(reason = TriggerReason.HEADPHONES_CHANGED, deadline = 7_100L), removed.state)

        val headphonesOff = config.copy(triggers = GuardConfig.GUARD_TRIGGERS - TriggerReason.HEADPHONES_CHANGED)
        val removedAsUsb = reduceGuarded(armed, GuardedEvent.SnapshotTaken(headsetRemoved), 2_200L, headphonesOff)
        assertEquals(GuardedState.Suspicious(reason = TriggerReason.DEVICE_CHANGED, deadline = 7_200L), removedAsUsb.state)
        assertEquals(
            Transition<GuardedState>(armed),
            reduceGuarded(armed, GuardedEvent.SnapshotTaken(jackUnplugged), 2_300L, headphonesOff),
        )
    }

    @Test
    fun unknownHeadphoneReadingsCompleteTheBaselineWithoutReportingAChange() {
        val config = GuardConfig()
        val unknown = DeviceSnapshot(onExternalPower = true, attachedDevices = emptySet(), pluggedHeadphones = null)
        val armed = GuardedState.Armed(unknown, lastHeartbeatAt = 1_000L)

        val nothingPlugged = unknown.copy(pluggedHeadphones = emptySet())
        val known = reduceGuarded(armed, GuardedEvent.SnapshotTaken(nothingPlugged), 2_000L, config)
        assertEquals(Transition<GuardedState>(armed.copy(snapshot = nothingPlugged)), known)
        val unreadable = reduceGuarded(known.state, GuardedEvent.SnapshotTaken(unknown), 3_000L, config)
        assertEquals(Transition(known.state), unreadable)

        val pluggedIn = unknown.copy(pluggedHeadphones = setOf("card 0: Headphone Jack"))
        val changed = reduceGuarded(unreadable.state, GuardedEvent.SnapshotTaken(pluggedIn), 4_000L, config)
        assertEquals(GuardedState.Suspicious(reason = TriggerReason.HEADPHONES_CHANGED, deadline = 9_000L), changed.state)
    }

    @Test
    fun wrongPinPreservesDeadlineAndDeadlineExpiryStartsSiren() {
        val config = GuardConfig()
        val suspicious = GuardedState.Suspicious(reason = TriggerReason.INPUT, deadline = 6_000L)

        val wrongPin = reduceGuarded(suspicious, GuardedEvent.PinEntered(correct = false), 3_500L, config)
        assertEquals(suspicious, wrongPin.state)
        assertEquals(emptyList(), wrongPin.effects)

        val beforeDeadline = reduceGuarded(suspicious, GuardedEvent.Tick, 5_999L, config)
        assertEquals(suspicious, beforeDeadline.state)
        assertEquals(emptyList(), beforeDeadline.effects)

        val atDeadline = reduceGuarded(suspicious, GuardedEvent.Tick, 6_000L, config)
        assertEquals(GuardedState.Alarm(reason = TriggerReason.INPUT), atDeadline.state)
        assertEquals(listOf(Effect.StartSiren), atDeadline.effects)

        val afterDeadline = reduceGuarded(suspicious, GuardedEvent.Tick, 6_100L, config)
        assertEquals(GuardedState.Alarm(reason = TriggerReason.INPUT), afterDeadline.state)
        assertEquals(listOf(Effect.StartSiren), afterDeadline.effects)
    }

    @Test
    fun aGuardWithItsSirenOffRaisesTheAlarmSilently() {
        val suspicious = GuardedState.Suspicious(reason = TriggerReason.POWER_CHANGED, deadline = 6_000L)

        val atDeadline = reduceGuarded(suspicious, GuardedEvent.Tick, 6_000L, GuardConfig(sirenEnabled = false))

        assertEquals(Transition<GuardedState>(GuardedState.Alarm(reason = TriggerReason.POWER_CHANGED)), atDeadline)
    }

    @Test
    fun correctPinOrRemoteDisarmReturnsToIdleAndSilencesSiren() {
        val config = GuardConfig()
        val baseline = DeviceSnapshot(onExternalPower = true, attachedDevices = emptySet())
        val activeStates =
            listOf(
                GuardedState.Arming(endsAt = 10_000L),
                GuardedState.Arming(endsAt = 1_000L, snapshotRequested = true),
                GuardedState.Armed(snapshot = baseline, lastHeartbeatAt = 1_000L),
                GuardedState.Suspicious(reason = TriggerReason.MOTION, deadline = 6_000L),
                GuardedState.Alarm(reason = TriggerReason.MOTION),
            )

        for (state in activeStates) {
            val byPin = reduceGuarded(state, GuardedEvent.PinEntered(correct = true), 4_000L, config)
            assertEquals(GuardedState.Idle, byPin.state)
            assertEquals(
                listOf(
                    Effect.StopSiren,
                    Effect.HideArmedScreen,
                    Effect.PublishGuardedState,
                ),
                byPin.effects,
            )

            val byRemote = reduceGuarded(state, GuardedEvent.DisarmReceived, 4_000L, config)
            assertEquals(GuardedState.Idle, byRemote.state)
            assertEquals(
                listOf(Effect.StopSiren, Effect.HideArmedScreen, Effect.PublishGuardedState),
                byRemote.effects,
            )
        }
    }

    @Test
    fun ignoredEventsLeaveGuardedStateUnchanged() {
        val config = GuardConfig(countdownMillis = 10_000L, graceMillis = 5_000L, heartbeatMillis = 2_000L)
        val baseline = DeviceSnapshot(onExternalPower = true, attachedDevices = setOf("usb-mouse"))
        val arming = GuardedState.Arming(endsAt = 10_000L)
        val armed = GuardedState.Armed(snapshot = baseline, lastHeartbeatAt = 1_000L)
        val suspicious = GuardedState.Suspicious(reason = TriggerReason.INPUT, deadline = 6_000L)
        val alarm = GuardedState.Alarm(reason = TriggerReason.INPUT)

        val ignoredPairs =
            listOf(
                GuardedState.Idle to GuardedEvent.SnapshotFailed,
                GuardedState.Idle to GuardedEvent.Tick,
                GuardedState.Idle to GuardedEvent.SnapshotTaken(baseline),
                GuardedState.Idle to GuardedEvent.TriggerDetected(TriggerReason.INPUT),
                GuardedState.Idle to GuardedEvent.PinEntered(correct = false),
                GuardedState.Idle to GuardedEvent.PinEntered(correct = true),
                GuardedState.Idle to GuardedEvent.DisarmReceived,
                arming to GuardedEvent.ArmRequested,
                arming to GuardedEvent.SnapshotFailed,
                arming to GuardedEvent.Tick,
                arming to GuardedEvent.TriggerDetected(TriggerReason.MOTION),
                arming to GuardedEvent.PinEntered(correct = false),
                armed to GuardedEvent.ArmRequested,
                armed to GuardedEvent.SnapshotFailed,
                armed to GuardedEvent.Tick,
                armed to GuardedEvent.SnapshotTaken(baseline),
                armed to GuardedEvent.PinEntered(correct = false),
                suspicious to GuardedEvent.ArmRequested,
                suspicious to GuardedEvent.SnapshotFailed,
                suspicious to GuardedEvent.Tick,
                suspicious to GuardedEvent.SnapshotTaken(baseline.copy(onExternalPower = false)),
                suspicious to GuardedEvent.TriggerDetected(TriggerReason.MOTION),
                suspicious to GuardedEvent.PinEntered(correct = false),
                alarm to GuardedEvent.ArmRequested,
                alarm to GuardedEvent.SnapshotFailed,
                alarm to GuardedEvent.Tick,
                alarm to GuardedEvent.SnapshotTaken(baseline.copy(onExternalPower = false)),
                alarm to GuardedEvent.TriggerDetected(TriggerReason.MOTION),
                alarm to GuardedEvent.PinEntered(correct = false),
            )

        for ((state, event) in ignoredPairs) {
            val result = reduceGuarded(state, event, 2_000L, config)
            assertEquals(state, result.state)
            assertEquals(emptyList(), result.effects)
        }
    }
}
