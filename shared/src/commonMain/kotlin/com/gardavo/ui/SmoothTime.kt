package com.gardavo.ui

import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlin.math.abs

/** Falls back to the ticks where no frames run, as in UI tests. */
@Composable
internal fun rememberSmoothTime(tickedMillis: Long): () -> Long {
    val ticked = rememberUpdatedState(tickedMillis)
    val smoothed = remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(Unit) {
        val clock = SmoothClock()
        while (true) {
            withInfiniteAnimationFrameMillis { frameMillis -> smoothed.value = clock.timeAt(frameMillis, ticked.value) }
        }
    }
    return remember { { smoothed.value ?: ticked.value } }
}

/**
 * Follows the frame clock between the runtime's ticks, which are up to 200 ms apart. Small corrections never move it
 * back, so nothing on screen twitches, but a jump past [RESYNC_MILLIS], as after a change of the system time, resets it.
 */
internal class SmoothClock {
    private var offset = 0L
    private var lastTick: Long? = null

    fun timeAt(frameMillis: Long, tickMillis: Long): Long {
        if (tickMillis != lastTick) {
            // A tick is read before the frame that first shows it, so the largest offset measured is the closest.
            val measured = tickMillis - frameMillis
            offset = if (lastTick == null || abs(measured - offset) > RESYNC_MILLIS) measured else maxOf(offset, measured)
            lastTick = tickMillis
        }
        return frameMillis + offset
    }
}

private const val RESYNC_MILLIS = 500L
