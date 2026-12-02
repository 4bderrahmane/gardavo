package com.gardavo.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow

/**
 * Drawn like a chart recorder: the pen stays at the right while the paper runs left. The paper spans [windowMillis],
 * the silence that raises the alarm, so a trace that runs flat from edge to edge is a lost link.
 */
@Composable
internal fun HeartbeatTrace(
    lastHeartbeatAt: Long,
    currentTimeMillis: Long,
    heartbeatMillis: Long,
    windowMillis: Long,
    tone: Tone,
    description: String,
    modifier: Modifier = Modifier,
) {
    val beats = rememberHeartbeats(lastHeartbeatAt, keepMillis = windowMillis)
    val time = rememberSmoothTime(currentTimeMillis)
    val trace = remember { Path() }
    val colors = TraceColors(ink = GardavoTheme.colors.text, silence = tone.inkColor(), pen = tone.color())
    Canvas(modifier = modifier.fillMaxWidth().height(TRACE_HEIGHT), contentDescription = description) {
        drawHeartbeats(
            trace = trace,
            beats = beats,
            nowMillis = time(),
            heartbeatMillis = heartbeatMillis,
            windowMillis = windowMillis,
            colors = colors,
        )
    }
}

private class TraceColors(
    val ink: Color,
    val silence: Color,
    val pen: Color,
)

private fun DrawScope.drawHeartbeats(
    trace: Path,
    beats: List<Long>,
    nowMillis: Long,
    heartbeatMillis: Long,
    windowMillis: Long,
    colors: TraceColors,
) {
    val penX = size.width - PEN_INSET.toPx()
    if (penX <= 0f || windowMillis <= 0L) return
    val beatWidth = minOf(MAX_BEAT_WIDTH.toPx(), heartbeatMillis * penX / windowMillis * BEAT_SHARE_OF_INTERVAL)
    val baseline = size.height * BASELINE_FRACTION
    val amplitude = size.height * AMPLITUDE_FRACTION
    val starts = beatStarts(beats, nowMillis, windowMillis, penX, beatWidth)
    val lastBeatEnd = starts.lastOrNull()?.plus(beatWidth)
    val penY = baseline - penHeight(starts, penX, beatWidth) * amplitude
    val stroke = TRACE_STROKE.toPx()

    trace.reset()
    trace.moveTo(0f, baseline)
    for (start in starts) {
        trace.lineTo(start, baseline)
        for (point in BEAT_SHAPE) {
            val x = start + point.x * beatWidth
            if (x > penX) break
            trace.lineTo(x, baseline - point.y * amplitude)
        }
    }
    if (lastBeatEnd != null && lastBeatEnd > penX) trace.lineTo(penX, penY)
    drawPath(
        path = trace,
        brush = fadingIn(colors.ink, penX),
        style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    val silenceFrom = maxOf(0f, lastBeatEnd ?: 0f)
    if (silenceFrom < penX) {
        drawLine(
            brush = fadingIn(colors.silence, penX),
            start = Offset(silenceFrom, baseline),
            end = Offset(penX, baseline),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }

    val sinceBeat = beats.lastOrNull()?.let { nowMillis - it } ?: Long.MAX_VALUE
    if (sinceBeat in 0..<RIPPLE_MILLIS) {
        val progress = sinceBeat.toFloat() / RIPPLE_MILLIS
        val spread = 1f - (1f - progress).pow(3)
        drawCircle(
            color = colors.pen.copy(alpha = RIPPLE_ALPHA * (1f - progress)),
            radius = PEN_RADIUS.toPx() + spread * (RIPPLE_RADIUS - PEN_RADIUS).toPx(),
            center = Offset(penX, baseline),
            style = Stroke(width = RIPPLE_STROKE.toPx()),
        )
    }
    drawCircle(color = colors.pen, radius = PEN_RADIUS.toPx(), center = Offset(penX, penY))
}

private fun fadingIn(color: Color, penX: Float): Brush = Brush.horizontalGradient(
    0f to color.copy(alpha = 0f),
    FADE_START to color.copy(alpha = 0f),
    FADE_END to color,
    startX = 0f,
    endX = penX,
)

/** A beat that would start inside the one before it is left out, so the trace never runs backwards. */
internal fun beatStarts(
    beats: List<Long>,
    nowMillis: Long,
    windowMillis: Long,
    penX: Float,
    beatWidth: Float,
): List<Float> {
    val pixelsPerMilli = penX / windowMillis
    val starts = mutableListOf<Float>()
    for (beat in beats) {
        val start = penX - (nowMillis - beat) * pixelsPerMilli
        val previousEnd = starts.lastOrNull()?.plus(beatWidth) ?: Float.NEGATIVE_INFINITY
        if (start + beatWidth > 0f && start <= penX && start >= previousEnd) starts += start
    }
    return starts
}

internal fun penHeight(
    starts: List<Float>,
    penX: Float,
    beatWidth: Float,
): Float = starts.lastOrNull()?.let { start -> beatHeightAt((penX - start) / beatWidth) } ?: 0f

internal fun beatHeightAt(progress: Float): Float {
    if (progress <= 0f || progress >= 1f) return 0f
    val end = BEAT_SHAPE.indexOfFirst { it.x >= progress }
    val from = BEAT_SHAPE[end - 1]
    val to = BEAT_SHAPE[end]
    return from.y + (to.y - from.y) * (progress - from.x) / (to.x - from.x)
}

/** A heartbeat earlier than the last means the clock moved back, so the trace starts over. */
internal fun List<Long>.plusHeartbeat(at: Long, keepMillis: Long): List<Long> {
    val last = lastOrNull()
    return when {
        last == at -> this
        last != null && at < last -> listOf(at)
        else -> (this + at).filter { it >= at - keepMillis }
    }
}

@Composable
private fun rememberHeartbeats(lastHeartbeatAt: Long, keepMillis: Long): List<Long> {
    val log = remember { HeartbeatLog() }
    return remember(lastHeartbeatAt, keepMillis) { log.record(lastHeartbeatAt, keepMillis) }
}

private class HeartbeatLog {
    private var beats: List<Long> = emptyList()

    fun record(at: Long, keepMillis: Long): List<Long> = beats.plusHeartbeat(at, keepMillis).also { beats = it }
}

/** One heartbeat as an ECG draws it: the P wave, the QRS spike, and the T wave, in units of the R wave's height. */
private val BEAT_SHAPE: List<Offset> =
    buildList {
        add(Offset(0f, 0f))
        addBump(center = 0.14f, halfWidth = 0.09f, height = 0.1f)
        add(Offset(0.31f, 0f))
        add(Offset(0.34f, -0.08f))
        add(Offset(0.4f, 1f))
        add(Offset(0.46f, -0.28f))
        add(Offset(0.51f, 0f))
        addBump(center = 0.75f, halfWidth = 0.15f, height = 0.2f)
        add(Offset(1f, 0f))
    }

private fun MutableList<Offset>.addBump(
    center: Float,
    halfWidth: Float,
    height: Float,
) {
    for (step in 0..BUMP_STEPS) {
        val x = center - halfWidth + 2 * halfWidth * step / BUMP_STEPS
        val y = height * (1 - cos(2 * PI * step / BUMP_STEPS)) / 2
        add(Offset(x, y.toFloat()))
    }
}

private val TRACE_HEIGHT = 76.dp
private val TRACE_STROKE = 1.6.dp
private val PEN_INSET = 10.dp
private val PEN_RADIUS = 3.5.dp
private val RIPPLE_RADIUS = 14.dp
private val RIPPLE_STROKE = 1.dp
private val MAX_BEAT_WIDTH = 30.dp
private const val BEAT_SHARE_OF_INTERVAL = 0.6f
private const val BASELINE_FRACTION = 0.64f
private const val AMPLITUDE_FRACTION = 0.54f
private const val FADE_START = 0.04f
private const val FADE_END = 0.32f
private const val RIPPLE_MILLIS = 900L
private const val RIPPLE_ALPHA = 0.5f
private const val BUMP_STEPS = 10
