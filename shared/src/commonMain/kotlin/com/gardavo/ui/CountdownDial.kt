package com.gardavo.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

@Composable
internal fun CaptionedCountdownDial(
    deadlineMillis: Long,
    totalMillis: Long,
    currentTimeMillis: Long,
    caption: String,
    tone: Tone = Tone.NEUTRAL,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CountdownDial(
            deadlineMillis = deadlineMillis,
            totalMillis = totalMillis,
            currentTimeMillis = currentTimeMillis,
            tone = tone,
        )
        Hint(text = caption, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun CountdownDial(
    deadlineMillis: Long,
    totalMillis: Long,
    currentTimeMillis: Long,
    tone: Tone = Tone.NEUTRAL,
    size: Dp = DIAL_SIZE,
) {
    val time = rememberSmoothTime(currentTimeMillis)
    val secondsLeft by remember(deadlineMillis) { derivedStateOf { wholeSecondsLeft(deadlineMillis - time()) } }
    val ink = tone.color()
    val faint = GardavoTheme.colors.border
    val figures = MaterialTheme.typography.h3.merge(COUNTDOWN_TEXT_STYLE)
    val scale = size / DIAL_SIZE
    Box(
        modifier = Modifier
            .size(size)
            .clearAndSetSemantics { contentDescription = secondsLeftLabel(secondsLeft) },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawDial(remainingMillis = deadlineMillis - time(), totalMillis = totalMillis, ink = ink, faint = faint)
        }
        Text(
            text = secondsLeft.toString(),
            style = figures.copy(fontSize = figures.fontSize * scale, lineHeight = figures.lineHeight * scale),
            color = ink,
        )
    }
}

private fun DrawScope.drawDial(
    remainingMillis: Long,
    totalMillis: Long,
    ink: Color,
    faint: Color,
) {
    val radius = size.minDimension / 2 - (TICK_GAP + TICK_LENGTH + DIAL_MARGIN).toPx()
    val timeLeft = dialTimeLeft(remainingMillis, totalMillis)
    val handAngle = handAngleDegrees(timeLeft)

    drawCircle(color = faint, radius = radius, style = Stroke(width = RING_STROKE.toPx()))
    if (timeLeft > 0f) {
        drawArc(
            color = ink,
            startAngle = handAngle,
            sweepAngle = FULL_TURN * timeLeft,
            useCenter = false,
            topLeft = center - Offset(radius, radius),
            size = Size(radius * 2, radius * 2),
            style = Stroke(width = ARC_STROKE.toPx(), cap = StrokeCap.Round),
        )
    }
    val ticks = dialTickCount(totalMillis)
    for (tick in 0..<ticks) {
        val angle = -QUARTER_TURN + FULL_TURN * tick / ticks
        drawLine(
            color = if (tickPassed(tick, ticks, timeLeft)) faint else ink,
            start = pointAt(angle, radius + TICK_GAP.toPx()),
            end = pointAt(angle, radius + (TICK_GAP + TICK_LENGTH).toPx()),
            strokeWidth = TICK_STROKE.toPx(),
            cap = StrokeCap.Round,
        )
    }

    val sinceEnd = -remainingMillis
    if (sinceEnd in 0..<PULSE_MILLIS) {
        val progress = sinceEnd.toFloat() / PULSE_MILLIS
        drawCircle(
            color = ink.copy(alpha = PULSE_ALPHA * (1f - progress)),
            radius = radius + (1f - (1f - progress).pow(3)) * PULSE_SPREAD.toPx(),
            style = Stroke(width = RING_STROKE.toPx()),
        )
    }
    drawCircle(color = ink, radius = HAND_RADIUS.toPx(), center = pointAt(handAngle, radius))
}

private fun DrawScope.pointAt(angleDegrees: Float, distance: Float): Offset {
    val radians = angleDegrees * PI / HALF_TURN
    return center + Offset(cos(radians).toFloat(), sin(radians).toFloat()) * distance
}

internal fun dialTimeLeft(remainingMillis: Long, totalMillis: Long): Float =
    if (totalMillis <= 0L) 0f else (remainingMillis.toFloat() / totalMillis).coerceIn(0f, 1f)

internal fun handAngleDegrees(timeLeft: Float): Float = -QUARTER_TURN + FULL_TURN * (1f - timeLeft)

internal fun dialTickCount(totalMillis: Long): Int = ((totalMillis + MILLIS_PER_SECOND - 1) / MILLIS_PER_SECOND).toInt().coerceAtLeast(1)

internal fun tickPassed(
    tick: Int,
    ticks: Int,
    timeLeft: Float,
): Boolean = tick.toFloat() / ticks < 1f - timeLeft

internal fun secondsLeftLabel(seconds: Long): String = if (seconds == 1L) "1 second left" else "$seconds seconds left"

internal fun wholeSecondsLeft(remainingMillis: Long): Long = (remainingMillis.coerceAtLeast(0L) + MILLIS_PER_SECOND - 1) / MILLIS_PER_SECOND

private val DIAL_SIZE = 224.dp
private val DIAL_MARGIN = 2.dp
private val RING_STROKE = 1.dp
private val ARC_STROKE = 2.dp
private val TICK_GAP = 6.dp
private val TICK_LENGTH = 6.dp
private val TICK_STROKE = 1.6.dp
private val HAND_RADIUS = 4.5.dp
private val PULSE_SPREAD = 18.dp
private const val PULSE_MILLIS = 600L
private const val PULSE_ALPHA = 0.5f
private const val MILLIS_PER_SECOND = 1_000L
private const val QUARTER_TURN = 90f
private const val HALF_TURN = 180.0
private const val FULL_TURN = 360f
