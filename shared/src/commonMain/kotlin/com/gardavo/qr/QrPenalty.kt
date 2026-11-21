package com.gardavo.qr

import kotlin.math.abs

private const val RUN_START = 5
private const val BLOCK_PENALTY = 3
private const val FINDER_LIKE_PENALTY = 40
private const val BALANCE_PENALTY = 10

// Dark, light, three dark, light, dark: the 1:1:3:1:1 core of a finder pattern.
private val FINDER_CORE = booleanArrayOf(true, false, true, true, true, false, true)
private const val FINDER_LIGHT_SIDE = 4

/**
 * Scores how hard a masked symbol is to read with the four rules of the standard: long runs of one colour,
 * 2×2 blocks of one colour, patterns that resemble a finder, and an uneven share of dark modules. The
 * encoder keeps the mask with the lowest score.
 */
internal fun maskPenalty(
    modules: BooleanArray,
    size: Int,
): Int {
    var score = 0
    for (line in 0 until size) {
        score += linePenalty(size) { modules[line * size + it] }
        score += linePenalty(size) { modules[it * size + line] }
    }
    for (y in 0 until size - 1) {
        for (x in 0 until size - 1) {
            val colour = modules[y * size + x]
            if (colour == modules[y * size + x + 1] &&
                colour == modules[(y + 1) * size + x] &&
                colour == modules[(y + 1) * size + x + 1]
            ) {
                score += BLOCK_PENALTY
            }
        }
    }
    val total = modules.size
    val darkCount = modules.count { it }
    val fivePercentStepsFromHalf = abs(darkCount * 20 - total * 10) / total
    return score + BALANCE_PENALTY * fivePercentStepsFromHalf
}

private fun linePenalty(
    size: Int,
    isDark: (Int) -> Boolean,
): Int {
    var score = 0
    var runColour = isDark(0)
    var runLength = 1
    for (index in 1 until size) {
        val colour = isDark(index)
        if (colour == runColour) {
            runLength++
        } else {
            if (runLength >= RUN_START) score += runLength - 2
            runColour = colour
            runLength = 1
        }
    }
    if (runLength >= RUN_START) score += runLength - 2

    // A core counts once when four light modules lie on either side of it. The quiet zone counts as light.
    val lightRun = { from: Int -> (from until from + FINDER_LIGHT_SIDE).none { it in 0 until size && isDark(it) } }
    for (start in 0..size - FINDER_CORE.size) {
        val isCore = FINDER_CORE.indices.all { isDark(start + it) == FINDER_CORE[it] }
        if (isCore && (lightRun(start - FINDER_LIGHT_SIDE) || lightRun(start + FINDER_CORE.size))) {
            score += FINDER_LIKE_PENALTY
        }
    }
    return score
}
