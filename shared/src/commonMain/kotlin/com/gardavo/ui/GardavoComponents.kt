package com.gardavo.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Icon
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Switch
import androidx.compose.material.SwitchDefaults
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.TextFieldColors
import androidx.compose.material.TextFieldDefaults
import androidx.compose.material.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal enum class Tone {
    NEUTRAL,
    SUCCESS,
    WARNING,
    DANGER,
}

@Composable
internal fun Tone.color(): Color =
    when (this) {
        Tone.NEUTRAL -> GardavoTheme.colors.text
        Tone.SUCCESS -> GardavoTheme.colors.success
        Tone.WARNING -> GardavoTheme.colors.warning
        Tone.DANGER -> GardavoTheme.colors.danger
    }

@Composable
internal fun ScreenColumn(
    modifier: Modifier = Modifier,
    centered: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val minHeight = if (constraints.hasBoundedHeight) maxHeight else 0.dp
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = minHeight)
                    .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = if (centered) Arrangement.Center else Arrangement.Top,
        ) {
            Column(
                modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(24.dp),
                content = content,
            )
        }
    }
}

@Composable
internal fun ScreenHeader(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        TitleRow(title = title, style = MaterialTheme.typography.h4, onBack = onBack, actions = actions)
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.body2,
                color = GardavoTheme.colors.textSecondary,
            )
        }
    }
}

/**
 * A screen title with an optional back arrow and its action buttons. The back arrow always sits in a bar above
 * the title, at its start, so the title and the subtitle below it share one left edge. Without a back arrow,
 * the actions sit beside the title while it fits there on one line and otherwise join the bar above it, so a
 * narrow screen never squeezes the title into a column.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TitleRow(
    title: String,
    style: TextStyle,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Layout(
        contents =
            listOf(
                { if (onBack != null) IconActionButton(icon = BackArrowIcon, label = BACK_LABEL, onClick = onBack) },
                { Text(text = title, style = style, modifier = Modifier.semantics { heading() }) },
                {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) { actions() }
                },
            ),
        modifier = Modifier.fillMaxWidth(),
    ) { (backMeasurables, titleMeasurables, actionMeasurables), constraints ->
        val width = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val gap = TITLE_ACTIONS_GAP.roundToPx()
        val back = backMeasurables.firstOrNull()?.measure(loose)
        val backSpace = back?.let { it.width + gap } ?: 0
        val actions = actionMeasurables.single().measure(loose.copy(maxWidth = (width - backSpace).coerceAtLeast(0)))
        val barHeight = maxOf(back?.height ?: 0, actions.height)
        val titleMeasurable = titleMeasurables.single()
        val besideWidth = if (actions.width == 0) width else width - gap - actions.width
        val fitsBeside =
            barHeight == 0 || (back == null && titleMeasurable.maxIntrinsicWidth(Constraints.Infinity) <= besideWidth)

        if (fitsBeside) {
            val titlePlaceable = titleMeasurable.measure(loose.copy(maxWidth = besideWidth.coerceAtLeast(0)))
            val height = maxOf(titlePlaceable.height, actions.height)
            layout(width, height) {
                titlePlaceable.place(0, (height - titlePlaceable.height) / 2)
                actions.place(width - actions.width, (height - actions.height) / 2)
            }
        } else {
            val titlePlaceable = titleMeasurable.measure(loose)
            val titleTop = barHeight + TITLE_BELOW_ACTIONS_GAP.roundToPx()
            layout(width, titleTop + titlePlaceable.height) {
                back?.let { it.place(0, (barHeight - it.height) / 2) }
                actions.place(width - actions.width, (barHeight - actions.height) / 2)
                titlePlaceable.place(0, titleTop)
            }
        }
    }
}

private val TITLE_ACTIONS_GAP = 12.dp
private val TITLE_BELOW_ACTIONS_GAP = 16.dp

internal const val BACK_LABEL = "Back"
internal const val SETTINGS_LABEL = "Settings"

/** A square bordered button that shows only [icon]. [label] names it for screen readers and tests. */
@Composable
internal fun IconActionButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = GardavoTheme.colors
    val shape = MaterialTheme.shapes.small
    Box(
        modifier =
            modifier
                .minimumInteractiveComponentSize()
                .size(40.dp)
                .clip(shape)
                .border(1.dp, colors.border, shape)
                .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = icon, contentDescription = label, modifier = Modifier.size(20.dp), tint = colors.text)
    }
}

@Composable
internal fun SettingsButton(onClick: () -> Unit) {
    IconActionButton(icon = GearIcon, label = SETTINGS_LABEL, onClick = onClick)
}

@Composable
internal fun Section(
    modifier: Modifier = Modifier,
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .border(1.dp, GardavoTheme.colors.border, MaterialTheme.shapes.medium)
                .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (title != null) {
            Text(text = title, style = MaterialTheme.typography.h6)
        }
        content()
    }
}

@Composable
internal fun Hint(
    text: String,
    modifier: Modifier = Modifier,
    textAlign: TextAlign? = null,
) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.body2,
        color = GardavoTheme.colors.textSecondary,
        textAlign = textAlign,
    )
}

@Composable
internal fun StatusLine(
    text: String,
    tone: Tone,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(tone)
        Text(
            text = text,
            style = MaterialTheme.typography.body2,
            color = if (tone == Tone.DANGER || tone == Tone.WARNING) tone.color() else GardavoTheme.colors.text,
        )
    }
}

@Composable
internal fun StatusDot(tone: Tone) {
    val color = if (tone == Tone.NEUTRAL) GardavoTheme.colors.textMuted else tone.color()
    Spacer(
        modifier =
            Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color),
    )
}

@Composable
internal fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: Tone = Tone.NEUTRAL,
    enabled: Boolean = true,
) {
    val colors = GardavoTheme.colors
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = MaterialTheme.shapes.small,
        elevation = ButtonDefaults.elevation(defaultElevation = 0.dp, pressedElevation = 0.dp),
        colors =
            ButtonDefaults.buttonColors(
                backgroundColor = tone.color(),
                contentColor = if (tone == Tone.NEUTRAL) colors.background else colors.onDanger,
                disabledBackgroundColor = colors.border,
                disabledContentColor = colors.textMuted,
            ),
    ) {
        Text(text)
    }
}

@Composable
internal fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = GardavoTheme.colors
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 40.dp),
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, colors.border),
        colors =
            ButtonDefaults.outlinedButtonColors(
                backgroundColor = Color.Transparent,
                contentColor = colors.text,
                disabledContentColor = colors.textMuted,
            ),
    ) {
        Text(text)
    }
}

/** Borderless text button. Only for toggles inside a text field, where the field already frames it. */
@Composable
internal fun QuietButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TextButton(
        onClick = onClick,
        modifier = modifier,
        colors = ButtonDefaults.textButtonColors(contentColor = GardavoTheme.colors.textSecondary),
    ) {
        Text(text)
    }
}

@Composable
internal fun gardavoFieldColors(): TextFieldColors {
    val colors = GardavoTheme.colors
    return TextFieldDefaults.outlinedTextFieldColors(
        textColor = colors.text,
        cursorColor = colors.text,
        focusedBorderColor = colors.text,
        unfocusedBorderColor = colors.border,
        focusedLabelColor = colors.textSecondary,
        unfocusedLabelColor = colors.textMuted,
        placeholderColor = colors.textMuted,
        errorBorderColor = colors.danger,
        errorLabelColor = colors.danger,
    )
}

@Composable
internal fun DurationChoiceRow(
    label: String,
    choicesMillis: List<Long>,
    selectedMillis: Long,
    onSelect: (Long) -> Unit,
) {
    ChoiceRow(
        label = label,
        choices = choicesMillis,
        selected = selectedMillis,
        choiceText = { "${it / 1000}s" },
        onSelect = onSelect,
    )
}

/**
 * Equal-width choices, on one line where the widest label fits and on even rows where it does not, so a label
 * never breaks. The choices are drawn here rather than as Material buttons, whose 64dp minimum width would
 * push a row of four onto two lines on a phone. Tests use [label] to distinguish rows that offer the same
 * choice.
 */
@Composable
internal fun <T> ChoiceRow(
    label: String,
    choices: List<T>,
    selected: T,
    choiceText: (T) -> String,
    onSelect: (T) -> Unit,
) {
    val colors = GardavoTheme.colors
    val shape = MaterialTheme.shapes.small
    Column(modifier = Modifier.testTag(label), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = label, style = MaterialTheme.typography.body2, color = colors.textSecondary)
        EvenGrid(spacing = 8.dp, modifier = Modifier.fillMaxWidth().selectableGroup()) {
            for (choice in choices) {
                val isSelected = choice == selected
                Box(
                    modifier =
                        Modifier
                            .minimumInteractiveComponentSize()
                            .heightIn(min = 40.dp)
                            .clip(shape)
                            .border(1.dp, if (isSelected) colors.text else colors.border, shape)
                            .background(if (isSelected) colors.text else Color.Transparent)
                            .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelect(choice) })
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = choiceText(choice),
                        style = MaterialTheme.typography.button,
                        color = if (isSelected) colors.background else colors.text,
                    )
                }
            }
        }
    }
}

/**
 * Places items in equal columns, as many to a row as the widest item allows, and spreads them over rows of
 * even length: four items that fit three to a row go two and two.
 */
@Composable
private fun EvenGrid(
    spacing: Dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val width = constraints.maxWidth
        if (measurables.isEmpty()) return@Layout layout(width, 0) {}

        val gap = spacing.roundToPx()
        val widest = measurables.maxOf { it.maxIntrinsicWidth(Constraints.Infinity) }
        val fitting = ((width + gap) / (widest + gap)).coerceIn(1, measurables.size)
        val rowCount = (measurables.size + fitting - 1) / fitting
        val columns = (measurables.size + rowCount - 1) / rowCount
        val cellWidth = (width - gap * (columns - 1)) / columns
        val rows =
            measurables
                .map { it.measure(Constraints(minWidth = cellWidth, maxWidth = cellWidth)) }
                .chunked(columns)
        val rowHeights = rows.map { row -> row.maxOf { it.height } }

        layout(width, rowHeights.sum() + gap * (rows.size - 1)) {
            var y = 0
            rows.forEachIndexed { index, row ->
                row.forEachIndexed { column, placeable -> placeable.place(column * (cellWidth + gap), y) }
                y += rowHeights[index] + gap
            }
        }
    }
}

@Composable
internal fun ToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    val colors = GardavoTheme.colors
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.small)
                .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
                .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.body1)
            Hint(description)
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors =
                SwitchDefaults.colors(
                    checkedThumbColor = colors.text,
                    checkedTrackColor = colors.text,
                    uncheckedThumbColor = colors.textMuted,
                    uncheckedTrackColor = colors.border,
                ),
        )
    }
}

@Composable
internal fun PinField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
) {
    var visible by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        isError = isError,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        trailingIcon = { QuietButton(if (visible) "Hide" else "Show", onClick = { visible = !visible }) },
        colors = gardavoFieldColors(),
        modifier = modifier.fillMaxWidth().onEnterKey(onDone),
    )
}

@Composable
internal fun ThinProgress(
    progress: Float,
    color: Color,
    modifier: Modifier = Modifier,
) {
    LinearProgressIndicator(
        progress = progress.coerceIn(0f, 1f),
        color = color,
        backgroundColor = GardavoTheme.colors.border,
        modifier = modifier.fillMaxWidth().height(2.dp),
    )
}

@Composable
internal fun CountdownDisplay(
    remainingMillis: Long,
    progress: Float,
    caption: String,
    tone: Tone = Tone.NEUTRAL,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = formatRemainingSeconds(remainingMillis),
            style = MaterialTheme.typography.h3.merge(CountdownTextStyle),
            color = tone.color(),
        )
        ThinProgress(progress = progress, color = tone.color())
        Hint(text = caption, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun ErrorText(
    text: String,
    modifier: Modifier = Modifier,
    textAlign: TextAlign? = null,
) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.body2,
        color = GardavoTheme.colors.danger,
        textAlign = textAlign,
    )
}

internal fun Modifier.onEnterKey(onEnter: () -> Unit): Modifier =
    onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown &&
            (event.key == Key.Enter || event.key == Key.NumPadEnter)
        ) {
            onEnter()
            true
        } else {
            false
        }
    }
