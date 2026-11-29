package com.gardavo.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal val gearIcon: ImageVector by lazy {
    ImageVector
        .Builder(
            name = "Gear",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = VIEWPORT,
            viewportHeight = VIEWPORT,
        )
        .path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.6f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            gearOutline()
            circle(radius = HUB_RADIUS)
        }
        .build()
}

/** A shaft with an open head pointing left, stroked like the gear so the two sit together. */
internal val backArrowIcon: ImageVector by lazy {
    ImageVector
        .Builder(
            name = "BackArrow",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = VIEWPORT,
            viewportHeight = VIEWPORT,
        )
        .path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.6f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(ARROW_TAIL_X, CENTER)
            lineTo(ARROW_TIP_X, CENTER)
            moveTo(ARROW_TIP_X + ARROW_HEAD, CENTER - ARROW_HEAD)
            lineTo(ARROW_TIP_X, CENTER)
            lineTo(ARROW_TIP_X + ARROW_HEAD, CENTER + ARROW_HEAD)
        }
        .build()
}

private const val VIEWPORT = 24f
private const val ARROW_TIP_X = 5f
private const val ARROW_TAIL_X = 19f
private const val ARROW_HEAD = 6.5f
private const val CENTER = VIEWPORT / 2
private const val TEETH = 8
private const val TIP_RADIUS = 10f
private const val ROOT_RADIUS = 7.4f
private const val HUB_RADIUS = 3.2f
private const val TIP_HALF_DEGREES = 8.0
private const val ROOT_HALF_DEGREES = 13.0

// Each tooth rises from the root circle to a flat tip and falls back. The root circle joins one tooth to the next.
private fun PathBuilder.gearOutline() {
    val period = 360.0 / TEETH
    val start = pointAt(ROOT_RADIUS, -90.0 - ROOT_HALF_DEGREES)
    moveTo(start.first, start.second)
    for (tooth in 0 until TEETH) {
        val center = -90.0 + tooth * period
        val tipStart = pointAt(TIP_RADIUS, center - TIP_HALF_DEGREES)
        val tipEnd = pointAt(TIP_RADIUS, center + TIP_HALF_DEGREES)
        val rootEnd = pointAt(ROOT_RADIUS, center + ROOT_HALF_DEGREES)
        val nextRoot = pointAt(ROOT_RADIUS, center + period - ROOT_HALF_DEGREES)
        lineTo(tipStart.first, tipStart.second)
        arcTo(TIP_RADIUS, TIP_RADIUS, 0f, isMoreThanHalf = false, isPositiveArc = true, tipEnd.first, tipEnd.second)
        lineTo(rootEnd.first, rootEnd.second)
        arcTo(ROOT_RADIUS, ROOT_RADIUS, 0f, isMoreThanHalf = false, isPositiveArc = true, nextRoot.first, nextRoot.second)
    }
    close()
}

private fun PathBuilder.circle(radius: Float) {
    moveTo(CENTER + radius, CENTER)
    arcTo(radius, radius, 0f, isMoreThanHalf = false, isPositiveArc = true, CENTER - radius, CENTER)
    arcTo(radius, radius, 0f, isMoreThanHalf = false, isPositiveArc = true, CENTER + radius, CENTER)
    close()
}

private fun pointAt(radius: Float, degrees: Double): Pair<Float, Float> {
    val radians = degrees * PI / 180.0
    return Pair(CENTER + radius * cos(radians).toFloat(), CENTER + radius * sin(radians).toFloat())
}
