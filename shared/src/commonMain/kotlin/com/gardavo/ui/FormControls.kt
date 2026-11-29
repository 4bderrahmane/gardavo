package com.gardavo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Switch
import androidx.compose.material.SwitchDefaults
import androidx.compose.material.Text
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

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
                    modifier = Modifier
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
        val rowHeights = rows.map { row -> row.maxOf { placeable -> placeable.height } }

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
        modifier = Modifier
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
            colors = SwitchDefaults.colors(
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

internal fun Modifier.onEnterKey(onEnter: () -> Unit): Modifier = onPreviewKeyEvent { event ->
    if (event.type == KeyEventType.KeyDown &&
        (event.key == Key.Enter || event.key == Key.NumPadEnter)
    ) {
        onEnter()
        true
    } else {
        false
    }
}
