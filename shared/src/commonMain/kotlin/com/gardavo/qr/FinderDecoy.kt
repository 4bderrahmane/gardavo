package com.gardavo.qr

import kotlin.math.abs

private const val FINDER_RUNS = 5
private const val FINDER_UNITS = 7.0
private const val FINDER_SIDE = 7
private const val DOWN_TOTAL_SHARE = 0.4
private const val ACROSS_TOTAL_SHARE = 0.2
private val FINDER_MODULES = listOf(1, 1, 3, 1, 1)

/**
 * A finder decoy: a place outside the three finder patterns, centred at column [x] and row [y], that a reader
 * would take for a finder.
 *
 * Two kinds of decoy are the ones that stopped ZXing finding a symbol in rendered images:
 * - [matchesFinderSize]: a row or column that leads a reader to it reads exactly 1:1:3:1:1 modules. A reader
 *   takes a candidate's module size from the line that found it, so it measures this decoy at the real
 *   finders' size. ZXing stops searching once it has confirmed three candidates of one size, so such a decoy
 *   can stand in for a finder that the scan has not reached yet.
 * - [linesUpWithFinder]: its centre lies in the rows or columns that a real finder spans, so a scan meets it
 *   alongside that finder. ZXing guesses where the last finder lies from the first two it confirms and skips
 *   ahead, so a decoy level with the top finders can make it skip the real one.
 *
 * Other decoys still count, but ZXing rejects them by size or finds the real finders first.
 */
internal data class FinderDecoy(
    val x: Int,
    val y: Int,
    val matchesFinderSize: Boolean,
    val linesUpWithFinder: Boolean,
)

/**
 * Readers find a symbol by scanning the rows of an image for dark, light, dark, light, dark runs near the
 * 1:1:3:1:1 ratio, accepting each run within half a unit, so 1:1:2:1:1 or 1:1:4:1:1 also pass. They confirm a
 * hit down its column and again across the row through the column's centre. A phone held sideways sees the
 * symbol's columns as rows, so the search runs along the columns as well. The standard's penalty only counts
 * the exact ratio beside four light modules, so the encoder checks for decoys separately.
 *
 * Readers also check a diagonal. That check depends on where pixels fall inside modules, so it is left out
 * here, which errs towards flagging a pattern a reader would reject. Cells beyond the symbol count as light,
 * as the quiet zone is.
 */
internal fun finderDecoys(
    modules: BooleanArray,
    size: Int,
): Set<FinderDecoy> {
    val grid = Grid(modules, size)
    val foundAtFinderSize = mutableMapOf<Pair<Int, Int>, Boolean>()
    grid.findAlongRows { x, y, exact -> foundAtFinderSize[x to y] = foundAtFinderSize[x to y] == true || exact }
    grid.transposed().findAlongRows { x, y, exact -> foundAtFinderSize[y to x] = foundAtFinderSize[y to x] == true || exact }
    return foundAtFinderSize.mapTo(mutableSetOf()) { (centre, exact) ->
        val (x, y) = centre
        FinderDecoy(
            x = x,
            y = y,
            matchesFinderSize = exact,
            linesUpWithFinder = x < FINDER_SIDE || y < FINDER_SIDE || x >= size - FINDER_SIDE || y >= size - FINDER_SIDE,
        )
    }
}

private class Run(
    val start: Int,
    val length: Int,
    val dark: Boolean,
)

/** The five run lengths through one cell along a row or column, and the cells at the middle run's centre. */
private class Cross(
    val lengths: List<Int>,
    val centres: List<Int>,
)

private class Grid(
    private val modules: BooleanArray,
    private val size: Int,
) {
    fun isDark(
        x: Int,
        y: Int,
    ): Boolean = x in 0 until size && y in 0 until size && modules[y * size + x]

    fun transposed(): Grid = Grid(BooleanArray(size * size) { modules[(it % size) * size + it / size] }, size)

    /** Reports the centre of each decoy a scan along the rows finds, and whether the row read exactly 1:1:3:1:1. */
    fun findAlongRows(onDecoy: (x: Int, y: Int, exact: Boolean) -> Unit) {
        for (y in 0 until size) {
            val runs = runsAcross(size) { x -> isDark(x, y) }
            for (first in 0..runs.size - FINDER_RUNS) {
                if (!runs[first].dark) continue
                val window = runs.subList(first, first + FINDER_RUNS)
                val lengths = window.map { it.length }
                if (!hasFinderRatio(lengths)) continue
                val middle = window[2]
                for (x in centreCells(middle.start, middle.length)) {
                    val (centreX, centreY) = confirmFinder(x, y, lengths.sum(), middle.length) ?: continue
                    if (!insideFinder(centreX, centreY, size)) onDecoy(centreX, centreY, lengths == FINDER_MODULES)
                }
            }
        }
    }

    private fun confirmFinder(
        x: Int,
        y: Int,
        totalAcross: Int,
        middleAcross: Int,
    ): Pair<Int, Int>? {
        val down = cross(x, y, vertical = true, cap = middleAcross) ?: return null
        if (!hasFinderRatio(down.lengths) || !similarTotal(down, totalAcross, DOWN_TOTAL_SHARE)) return null
        for (centreY in down.centres) {
            val across = cross(x, centreY, vertical = false, cap = middleAcross) ?: continue
            if (hasFinderRatio(across.lengths) && similarTotal(across, totalAcross, ACROSS_TOTAL_SHARE)) {
                return across.centres.last() to centreY
            }
        }
        return null
    }

    // Only the four outer runs are capped, so an outer run into the quiet zone, which reads as light, fails.
    private fun cross(
        x: Int,
        y: Int,
        vertical: Boolean,
        cap: Int,
    ): Cross? {
        if (!isDark(x, y)) return null
        val origin = if (vertical) y else x
        val at = { position: Int -> if (vertical) isDark(x, position) else isDark(position, y) }

        fun run(
            from: Int,
            step: Int,
            dark: Boolean,
            limit: Int,
        ): Int {
            var length = 0
            while (length <= limit && at(from + step * length) == dark) length++
            return length
        }
        val back = run(origin, -1, dark = true, limit = size)
        val forward = run(origin + 1, 1, dark = true, limit = size)
        val lightBack = run(origin - back, -1, dark = false, limit = cap)
        val darkBack = run(origin - back - lightBack, -1, dark = true, limit = cap)
        val lightForward = run(origin + 1 + forward, 1, dark = false, limit = cap)
        val darkForward = run(origin + 1 + forward + lightForward, 1, dark = true, limit = cap)
        if (listOf(darkBack, lightBack, lightForward, darkForward).any { it == 0 || it > cap }) return null
        val middle = back + forward
        return Cross(
            lengths = listOf(darkBack, lightBack, middle, lightForward, darkForward),
            centres = centreCells(origin - back + 1, middle),
        )
    }

    private fun similarTotal(
        cross: Cross,
        totalAcross: Int,
        allowedShare: Double,
    ): Boolean = abs(cross.lengths.sum() - totalAcross) < allowedShare * totalAcross
}

// A run of even length is centred on a module boundary, so a reader may sample the cell on either side.
private fun centreCells(
    start: Int,
    length: Int,
): List<Int> {
    val half = start + length / 2
    return if (length % 2 == 1) listOf(half) else listOf(half - 1, half)
}

private fun runsAcross(
    size: Int,
    isDark: (Int) -> Boolean,
): List<Run> {
    val runs = mutableListOf<Run>()
    var start = 0
    for (index in 1..size) {
        if (index == size || isDark(index) != isDark(start)) {
            runs += Run(start, index - start, isDark(start))
            start = index
        }
    }
    return runs
}

private fun hasFinderRatio(lengths: List<Int>): Boolean {
    val unit = lengths.sum() / FINDER_UNITS
    return lengths.withIndex().all { (index, length) ->
        val units = if (index == 2) 3 else 1
        abs(length - units * unit) < units * unit / 2
    }
}

private fun insideFinder(
    x: Int,
    y: Int,
    size: Int,
): Boolean {
    val left = x < FINDER_SIDE
    val top = y < FINDER_SIDE
    val right = x >= size - FINDER_SIDE
    val bottom = y >= size - FINDER_SIDE
    return (left && top) || (right && top) || (left && bottom)
}
