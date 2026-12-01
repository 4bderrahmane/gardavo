package com.gardavo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.gardavo.engine.GuardConfig
import com.gardavo.engine.WatcherState

@Composable
fun WatchingScreen(
    state: WatcherState,
    currentTimeMillis: Long,
    config: GuardConfig,
    /** Authenticated name of the guarded device, when paired through a session controller. */
    guardName: String? = null,
    /** Where the guarded device listens, when this watcher connected to it. Null when the guard connects here. */
    guardAddress: String? = null,
    peerConnected: Boolean = false,
    peerVerified: Boolean = false,
    remoteDisarmPending: Boolean = false,
    connectionError: String? = null,
    /** Why the guard refused this device when it last reconnected. */
    refusal: String? = null,
    onStartWatching: () -> Unit = {},
    onRequestDisarm: () -> Unit = {},
    onChangeCode: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    canDisarmPeer: Boolean = true,
    peerArmed: Boolean = true,
) {
    val (linkStatus, linkTone) =
        when {
            peerConnected && peerVerified -> "Connected and verified" to Tone.SUCCESS
            refusal != null -> "The guard refused this device" to Tone.DANGER
            peerConnected -> "Exchanging keys…" to Tone.NEUTRAL
            guardAddress == null -> "Disconnected. Waiting for the guard to reconnect…" to Tone.DANGER
            else -> "Disconnected. Reconnecting…" to Tone.DANGER
        }
    val subtitle =
        when {
            guardName != null && guardAddress != null -> "Guard: $guardName ($guardAddress)"
            guardName != null -> "Guard: $guardName"
            guardAddress != null -> "Guard at $guardAddress"
            else -> null
        }

    // Back must never stop a watch by accident. While one runs, the platform takes back, and only Leave ends it.
    val watchRunning = state != WatcherState.NotWatching || remoteDisarmPending
    SystemBackHandler(enabled = onBack != null && !watchRunning) { onBack?.invoke() }

    ScreenColumn {
        ScreenHeader(title = "Watcher", subtitle = subtitle) {
            if (onChangeCode != null) SecondaryButton("Change code", onClick = onChangeCode)
            if (onBack != null) SecondaryButton("Leave", onClick = onBack)
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusLine(linkStatus, linkTone)
            if (refusal != null) {
                ErrorText(refusal)
            } else if (!peerConnected && connectionError != null) {
                ErrorText(connectionError)
            }
        }

        if (remoteDisarmPending) {
            Section(title = "Disarm not confirmed") {
                Hint(
                    "The watcher is silent, but the guard has not confirmed that it disarmed. Restore the link " +
                        "or enter the PIN on the guarded device.",
                )
                PrimaryButton(text = "Resend disarm request", onClick = onRequestDisarm, tone = Tone.WARNING)
            }
        }

        when (state) {
            WatcherState.NotWatching -> {
                Section(
                    title = if (remoteDisarmPending) "Waiting for disarm confirmation" else "Waiting for the guard to arm",
                ) {
                    Hint("Heartbeat monitoring starts on its own when the guard finishes its countdown.")
                    SecondaryButton(text = "Start heartbeat timer", onClick = onStartWatching)
                }
            }

            is WatcherState.Watching -> {
                WatchingSection(
                    state = state,
                    currentTimeMillis = currentTimeMillis,
                    config = config,
                    peerArmed = peerArmed,
                    canDisarmPeer = canDisarmPeer,
                    onRequestDisarm = onRequestDisarm,
                )
            }

            is WatcherState.Alarm -> ErrorText("The alarm is on: ${state.reason.description}")
        }
    }
}

@Composable
private fun WatchingSection(
    state: WatcherState.Watching,
    currentTimeMillis: Long,
    config: GuardConfig,
    peerArmed: Boolean,
    canDisarmPeer: Boolean,
    onRequestDisarm: () -> Unit,
) {
    val linkLossMillis = config.heartbeatMillis * config.missedHeartbeatThreshold
    val sinceHeartbeatMillis = (currentTimeMillis - state.lastHeartbeatAt).coerceAtLeast(0L)
    val tone =
        when {
            sinceHeartbeatMillis <= config.heartbeatMillis * FRESH_FACTOR -> Tone.SUCCESS
            sinceHeartbeatMillis <= config.heartbeatMillis * LATE_FACTOR -> Tone.WARNING
            else -> Tone.DANGER
        }

    Section(title = if (peerArmed) "Guard is armed" else "Monitoring heartbeats manually") {
        Text(
            text = "Last heartbeat ${formatRemainingSeconds(sinceHeartbeatMillis)} ago",
            style = MaterialTheme.typography.subtitle1,
        )
        ThinProgress(
            progress = 1f - sinceHeartbeatMillis.toFloat() / linkLossMillis.coerceAtLeast(1L).toFloat(),
            color = tone.color(),
        )
        Hint(
            "A heartbeat every ${config.heartbeatMillis / 1000}s. The alarm sounds after " +
                "${linkLossMillis / 1000}s without one.",
        )
        if (canDisarmPeer) {
            PrimaryButton(text = "Disarm guard", onClick = onRequestDisarm)
        } else {
            SecondaryButton(text = "Stop monitoring", onClick = onRequestDisarm)
        }
    }
}

private const val FRESH_FACTOR = 1.4
private const val LATE_FACTOR = 2.2
