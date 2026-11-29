package com.kachat.app.ui.screens

/**
 * The arithmetic of [KachatFitText]'s one-pass shrink (audit 2026-11-29 U1), kept apart for unit
 * tests: the first scale tried is the one at which the text's natural width just fills the room,
 * and if rounding still leaves it a hair too wide, each further try is a little smaller, never
 * below the floor.
 */
internal object FitTextScale {
    /** A text [natural] wide (at full size) in [maxWidth]: the scale that fits it, within [minScale]..1. */
    fun first(natural: Float, maxWidth: Int, minScale: Float): Float {
        val floor = minScale.coerceIn(0f, 1f)
        if (natural <= 0f || natural <= maxWidth) return 1f
        return (maxWidth / natural).coerceIn(floor, 1f)
    }

    /** The next, slightly smaller, scale to try after [scale] still overflowed. */
    fun next(scale: Float, minScale: Float): Float =
        (scale * STEP).coerceAtLeast(minScale.coerceIn(0f, 1f))

    private const val STEP = 0.97f

    /** A bound on the further tries, so one text never costs more than a handful of measures. */
    const val MAX_TRIES = 12
}
