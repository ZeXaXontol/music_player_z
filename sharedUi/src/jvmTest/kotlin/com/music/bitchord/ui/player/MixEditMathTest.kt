package com.music.bitchord.ui.player

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The preview's drag controls are pure arithmetic; these pin the direction,
 * snapping and clamping they promise the finger.
 */
class MixEditMathTest {

    @Test
    fun aBarFollowsTheTempoAndDisappearsWithoutOne() {
        assertEquals(2.0, mixBarSeconds(120.0), 1e-9)
        assertEquals(1.6, mixBarSeconds(150.0), 1e-9)
        assertEquals(0.0, mixBarSeconds(0.0))
        assertEquals(0.0, mixBarSeconds(-120.0))
    }

    @Test
    fun draggingTheWavesRightMovesTheHandoffEarlier() {
        val bar = mixBarSeconds(120.0) // 2 s, or 200 px at 100 px/s
        // Right drag reveals earlier music, so the handoff goes earlier.
        assertEquals(198.0, mixAnchorAfterDrag(200.0, 200f, 100f, bar), 1e-9)
        assertEquals(202.0, mixAnchorAfterDrag(200.0, -200f, 100f, bar), 1e-9)
    }

    @Test
    fun aSmallDragDoesNotMoveUntilItPassesHalfABar() {
        val bar = mixBarSeconds(120.0) // bar = 200 px
        assertEquals(200.0, mixAnchorAfterDrag(200.0, 90f, 100f, bar), 1e-9)
        assertEquals(198.0, mixAnchorAfterDrag(200.0, 110f, 100f, bar), 1e-9)
    }

    @Test
    fun aHandoffIsNeverDraggedOffTheFrontOfTheTrack() {
        val bar = mixBarSeconds(120.0)
        assertEquals(1.5, mixAnchorAfterDrag(2.0, 10_000f, 100f, bar), 1e-9)
    }

    @Test
    fun anUnknownTempoLeavesTheHandoffAlone() {
        assertEquals(50.0, mixAnchorAfterDrag(50.0, 500f, 100f, 0.0), 1e-9)
        assertEquals(50.0, mixAnchorAfterDrag(50.0, 500f, 0f, 2.0), 1e-9)
    }

    @Test
    fun draggingTheIncomingWaveMovesItsCueEarlier() {
        val bar = mixBarSeconds(120.0) // 2 s, 200 px at 100 px/s
        assertEquals(28.0, mixCueAfterDrag(30.0, 200f, 100f, bar, durationSeconds = 180.0), 1e-9)
        assertEquals(32.0, mixCueAfterDrag(30.0, -200f, 100f, bar, durationSeconds = 180.0), 1e-9)
    }

    @Test
    fun anIncomingCueSnapsToBarsAndStaysInsideTheTrack() {
        val bar = mixBarSeconds(120.0)
        // A sub-bar drag stays put.
        assertEquals(30.0, mixCueAfterDrag(30.0, 90f, 100f, bar, 180.0), 1e-9)
        // A far-left drag parks it at the start, a far-right one short of the end.
        assertEquals(0.0, mixCueAfterDrag(30.0, 10_000f, 100f, bar, 180.0), 1e-9)
        assertEquals(179.0, mixCueAfterDrag(30.0, -10_000f, 100f, bar, 180.0), 1e-9)
        // No tempo or no pixels leaves it alone.
        assertEquals(30.0, mixCueAfterDrag(30.0, 500f, 100f, 0.0, 180.0), 1e-9)
        assertEquals(30.0, mixCueAfterDrag(30.0, 500f, 0f, bar, 180.0), 1e-9)
    }

    @Test
    fun draggingTheLengthChipResizesInBarSteps() {
        // One step per 22 px, from a two-bar blend.
        assertEquals(3, mixBarsAfterDrag(2, 22f, 22f))
        assertEquals(1, mixBarsAfterDrag(2, -22f, 22f))
        // Under half a step does not move.
        assertEquals(2, mixBarsAfterDrag(2, 10f, 22f))
        // Clamped to the offered range.
        assertEquals(1, mixBarsAfterDrag(1, -1_000f, 22f))
        assertEquals(8, mixBarsAfterDrag(8, 1_000f, 22f))
        // A degenerate step still returns a legal length.
        assertEquals(2, mixBarsAfterDrag(2, 100f, 0f))
    }

    @Test
    fun barsComeFromBeatsWhenTheGridIsTrustedOtherwiseFromSeconds() {
        assertEquals(1, mixBarsFor(beats = 4, outSpanSeconds = 2.0, barSeconds = 2.0))
        assertEquals(4, mixBarsFor(beats = 16, outSpanSeconds = 8.0, barSeconds = 2.0))
        assertEquals(3, mixBarsFor(beats = 0, outSpanSeconds = 6.0, barSeconds = 2.0))
        assertEquals(1, mixBarsFor(beats = 0, outSpanSeconds = 6.0, barSeconds = 0.0))
    }

    @Test
    fun draggingTheScrubberHandleMovesTheHandoffByPixels() {
        // 400 px across; 20 px is 5% of the track either way.
        assertEquals(0.55f, mixHandleEnd(0.60f, -20f, 400f, playhead = 0.10f), 1e-6f)
        assertEquals(0.65f, mixHandleEnd(0.60f, 20f, 400f, playhead = 0.10f), 1e-6f)
    }

    @Test
    fun theScrubberHandleStopsAheadOfThePlayheadAndShortOfTheEnd() {
        // A far-left drag parks it just ahead of the playhead, not on it.
        assertEquals(0.302f, mixHandleEnd(0.90f, -10_000f, 400f, playhead = 0.30f), 1e-6f)
        // A far-right drag stops short of the track's end.
        assertEquals(0.999f, mixHandleEnd(0.90f, 10_000f, 400f, playhead = 0.30f), 1e-6f)
    }

    @Test
    fun aZeroWidthScrubberLeavesTheHandoffWhereItWas() {
        assertEquals(0.60f, mixHandleEnd(0.60f, 100f, 0f, playhead = 0.10f), 1e-6f)
    }
}
