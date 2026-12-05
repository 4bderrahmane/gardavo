package com.gardavo.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.gardavo.engine.GuardConfig
import com.gardavo.engine.TriggerReason
import com.gardavo.session.Appearance
import com.gardavo.transport.RelayEndpoint

private val COUNTDOWN_CHOICES_MILLIS = listOf(3_000L, 5_000L, 10_000L, 20_000L)
private val GRACE_CHOICES_MILLIS = listOf(5_000L, 10_000L, 15_000L, 30_000L)
private val LINK_LOSS_CHOICES_MILLIS = listOf(6_000L, 10_000L, 20_000L, 30_000L)

private data class TriggerOption(
    val reason: TriggerReason,
    val title: String,
    val description: String,
)

private val TRIGGER_OPTIONS =
    listOf(
        TriggerOption(TriggerReason.POWER_CHANGED, "Charger", "Plugging in or unplugging the power cable."),
        TriggerOption(TriggerReason.DEVICE_CHANGED, "USB devices", "A USB device attached or removed."),
        TriggerOption(
            TriggerReason.HEADPHONES_CHANGED,
            "Headphones",
            "Wired headphones or earphones plugged in or removed. On a computer, this needs Linux.",
        ),
        TriggerOption(
            TriggerReason.MOTION,
            "Movement",
            "The device being picked up or moved. Needs an accelerometer, which most computers lack.",
        ),
    )

@Composable
fun SettingsScreen(
    settings: GuardConfig,
    onChange: (GuardConfig) -> Unit,
    onDone: () -> Unit,
    appearance: Appearance = Appearance.SYSTEM,
    onAppearanceChange: (Appearance) -> Unit = {},
    saveError: String? = null,
    relayEndpoint: RelayEndpoint = RelayEndpoint.DEFAULT,
    onRelayChange: (RelayEndpoint) -> Boolean = { true },
) {
    var relayAddress by rememberSaveable(relayEndpoint.address) { mutableStateOf(relayEndpoint.address) }
    var relayError by rememberSaveable { mutableStateOf<String?>(null) }

    fun enteredRelay(): Result<RelayEndpoint> = runCatching {
        if (relayAddress.isBlank()) RelayEndpoint.DEFAULT else RelayEndpoint.parse(relayAddress)
    }

    fun saveAndClose(endpoint: RelayEndpoint) {
        if (endpoint == relayEndpoint || onRelayChange(endpoint)) onDone()
    }

    fun finish() {
        enteredRelay().onSuccess(::saveAndClose).onFailure { relayError = it.message }
    }

    SystemBackHandler { saveAndClose(enteredRelay().getOrDefault(relayEndpoint)) }

    ScreenColumn {
        ScreenHeader(title = "Settings", subtitle = "Saved on this device and used by every session it starts.") {
            SecondaryButton("Done", onClick = ::finish)
        }

        if (saveError != null) ErrorText(saveError)

        Section(title = "Appearance") {
            ChoiceRow(
                label = "Theme",
                choices = Appearance.entries,
                selected = appearance,
                choiceText = { it.label },
                onSelect = onAppearanceChange,
            )
        }

        Section(title = "Internet relay") {
            OutlinedTextField(
                value = relayAddress,
                onValueChange = {
                    relayAddress = it
                    relayError = null
                },
                label = { Text("Relay address") },
                placeholder = { Text(RelayEndpoint.DEFAULT.address) },
                singleLine = true,
                isError = relayError != null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { finish() }),
                colors = gardavoFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )
            relayError?.let { ErrorText(it) }
            Hint("Used when this device creates a relay code. Clear the address to use the Gardavo relay.")
        }

        Section(title = "Timing") {
            DurationChoiceRow(
                label = "Countdown before arming",
                choicesMillis = COUNTDOWN_CHOICES_MILLIS,
                selectedMillis = settings.countdownMillis,
                onSelect = { onChange(settings.copy(countdownMillis = it)) },
            )
            DurationChoiceRow(
                label = "Time to enter the PIN after a trigger",
                choicesMillis = GRACE_CHOICES_MILLIS,
                selectedMillis = settings.graceMillis,
                onSelect = { onChange(settings.copy(graceMillis = it)) },
            )
        }

        Section(title = "Triggers") {
            Hint("A tap, click, or key press on the armed screen always counts. It is how you reach the PIN prompt.")
            for (option in TRIGGER_OPTIONS) {
                ToggleRow(
                    title = option.title,
                    description = option.description,
                    checked = option.reason in settings.triggers,
                    onCheckedChange = { checked ->
                        val triggers = if (checked) settings.triggers + option.reason else settings.triggers - option.reason
                        onChange(settings.copy(triggers = triggers))
                    },
                )
            }
        }

        Section(title = "Alarm") {
            ToggleRow(
                title = "Siren on this device",
                description = "Sounds when this device is guarding and the PIN is not entered in time. The watcher alerts you either way.",
                checked = settings.sirenEnabled,
                onCheckedChange = { onChange(settings.copy(sirenEnabled = it)) },
            )
        }

        Section(title = "Watcher") {
            DurationChoiceRow(
                label = "Raise the alarm when the guard has been silent for",
                choicesMillis = LINK_LOSS_CHOICES_MILLIS,
                selectedMillis = settings.linkLossMillis,
                onSelect = { millis ->
                    val threshold = (millis / settings.heartbeatMillis).toInt().coerceAtLeast(1)
                    onChange(settings.copy(missedHeartbeatThreshold = threshold))
                },
            )
            Hint("A longer time rides out a weak Wi-Fi link, but reports a guard that went silent later.")
        }

        SecondaryButton(
            text = "Restore defaults",
            onClick = {
                if (settings != GuardConfig()) onChange(GuardConfig())
                if (appearance != Appearance.SYSTEM) onAppearanceChange(Appearance.SYSTEM)
                if (relayEndpoint != RelayEndpoint.DEFAULT) onRelayChange(RelayEndpoint.DEFAULT)
                relayAddress = RelayEndpoint.DEFAULT.address
                relayError = null
            },
            enabled = settings != GuardConfig() || appearance != Appearance.SYSTEM ||
                relayEndpoint != RelayEndpoint.DEFAULT || relayAddress != RelayEndpoint.DEFAULT.address,
        )
    }
}

private val Appearance.label: String
    get() =
        when (this) {
            Appearance.SYSTEM -> "System"
            Appearance.LIGHT -> "Light"
            Appearance.DARK -> "Dark"
        }
