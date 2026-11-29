package com.gardavo.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

@Composable
internal fun ScreenColumn(
    modifier: Modifier = Modifier,
    centered: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val minHeight = if (constraints.hasBoundedHeight) maxHeight else 0.dp
        Column(
            modifier = Modifier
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
        contents = listOf(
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

@Composable
internal fun Section(
    modifier: Modifier = Modifier,
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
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
