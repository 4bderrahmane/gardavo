package com.gardavo.ui

import androidx.compose.runtime.Composable
import com.gardavo.engine.GuardConfig
import com.gardavo.engine.TriggerReason
import com.gardavo.session.Appearance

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
) {
    SystemBackHandler(onBack = onDone)

    ScreenColumn {
        ScreenHeader(title = "Settings", subtitle = "Saved on this device and used by every session it starts.") {
            SecondaryButton("Done", onClick = onDone)
        }

        Section(title = "Appearance") {
            ChoiceRow(
                label = "Theme",
                choices = Appearance.entries,
                selected = appearance,
                choiceText = { it.label },
                onSelect = onAppearanceChange,
            )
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

        if (saveError != null) ErrorText(saveError)

        SecondaryButton(
            text = "Restore defaults",
            onClick = {
                onChange(GuardConfig())
                onAppearanceChange(Appearance.SYSTEM)
            },
            enabled = settings != GuardConfig() || appearance != Appearance.SYSTEM,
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
