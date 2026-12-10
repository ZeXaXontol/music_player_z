package com.music.bitchord.ui.player

import kotlin.math.roundToInt

/**
 * The arithmetic behind the Automix preview's drag controls, kept free of
 * Compose so it can be tested on its own.
 *
 * The preview fixes the transition frame on screen and moves the song under it,
 * so a horizontal drag is measured against the outgoing deck's
 * seconds-per-pixel, not against the frame.
 */

/** Seconds in one bar (four beats) at [bpm]; zero when the tempo is unknown. */
internal fun mixBarSeconds(bpm: Double): Double = if (bpm > 0.0) 240.0 / bpm else 0.0

/**
 * The handoff [totalDx] px of horizontal drag away from [baseEndSeconds], in
 * multiples of [barSeconds]. Dragging the waves right (positive dx) reveals
 * earlier music, so it moves the handoff earlier. Clamped to [minSeconds] so it
 * never lands off the front of the track.
 */
internal fun mixAnchorAfterDrag(
    baseEndSeconds: Double,
    totalDx: Float,
    pxPerSecond: Float,
    barSeconds: Double,
    minSeconds: Double = 1.5,
): Double {
    if (barSeconds <= 0.0 || pxPerSecond <= 0f) return baseEndSeconds
    val barPx = (barSeconds.toFloat() * pxPerSecond).coerceAtLeast(1f)
    val bars = (-totalDx / barPx).roundToInt()
    return (baseEndSeconds + bars * barSeconds).coerceAtLeast(minSeconds)
}

/**
 * The incoming cue, in that track's seconds, [totalDx] px of drag away from
 * [baseCueSeconds]. Dragging the incoming wave right reveals earlier music, so
 * it moves the cue earlier; the result snaps to whole [barSeconds] bars and is
 * kept inside the track.
 */
internal fun mixCueAfterDrag(
    baseCueSeconds: Double,
    totalDx: Float,
    pxPerSecond: Float,
    barSeconds: Double,
    durationSeconds: Double,
): Double {
    if (barSeconds <= 0.0 || pxPerSecond <= 0f) return baseCueSeconds
    val barPx = (barSeconds.toFloat() * pxPerSecond).coerceAtLeast(1f)
    val bars = (-totalDx / barPx).roundToInt()
    val max = (durationSeconds - 1.0).coerceAtLeast(0.0)
    return (baseCueSeconds + bars * barSeconds).coerceIn(0.0, max)
}

/** The blend length, in bars, that [totalDx] px of horizontal drag selects from
 * [baseBars], one step per [stepPx] px, clamped to [min]..[max]. Dragging right
 * makes the blend longer.
 */
internal fun mixBarsAfterDrag(
    baseBars: Int,
    totalDx: Float,
    stepPx: Float,
    min: Int = 1,
    max: Int = 8,
): Int {
    if (max < min) return min
    if (stepPx <= 0f) return baseBars.coerceIn(min, max)
    val steps = (totalDx / stepPx).roundToInt()
    return (baseBars + steps).coerceIn(min, max)
}

/**
 * Bars to show for a plan: the beat count when the grid is trusted, otherwise
 * an estimate from the overlap's seconds. Never below one.
 */
internal fun mixBarsFor(beats: Int, outSpanSeconds: Double, barSeconds: Double): Int = when {
    beats > 0 -> (beats / 4f).roundToInt().coerceAtLeast(1)
    barSeconds > 0.0 -> (outSpanSeconds / barSeconds).roundToInt().coerceAtLeast(1)
    else -> 1
}

/** How far ahead of the playhead the scrubber's handle is allowed to sit, as a track fraction. */
private const val HANDLE_PLAYHEAD_MARGIN = 0.002f

/**
 * New handoff end, as a track fraction, after dragging the scrubber's handle
 * [totalDx] px from [baseEnd]. Negative dx moves it earlier. The result stops
 * just ahead of [playhead] — the planner refuses an anchor behind it — and
 * short of the track's very end.
 */
internal fun mixHandleEnd(
    baseEnd: Float,
    totalDx: Float,
    trackWidthPx: Float,
    playhead: Float,
): Float {
    val floor = (playhead + HANDLE_PLAYHEAD_MARGIN).coerceIn(0.001f, 0.998f)
    if (trackWidthPx <= 0f) return baseEnd.coerceIn(0f, 0.999f)
    return (baseEnd + totalDx / trackWidthPx).coerceIn(floor, 0.999f)
}
