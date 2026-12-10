package com.music.bitchord.playback.smart

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The listener can place the handoff by hand. The blend's shape, tempo match
 * and cue stay the planner's business; only where it lands moves.
 */
class ManualMixAnchorTest {

    private fun track(id: String, bpm: Double, key: String = "C major", vocal: Double = 0.1): TrackAnalysis {
        val beat = 60.0 / bpm
        val duration = 200.0
        val downbeats = generateSequence(0.5) { it + 4 * beat }.takeWhile { it < duration - 1 }.toList()
        val energy = (0 until (duration * 2).toInt()).map { EnergySample(it / 2.0, 1.0) }
        return TrackAnalysis(
            status = TrackAnalysis.STATUS_READY,
            trackId = id,
            duration = duration,
            bpm = bpm,
            beatInterval = beat,
            beatConfidence = 0.9,
            downbeats = downbeats,
            phraseBoundaries = downbeats.filterIndexed { i, _ -> i % 8 == 0 },
            firstBeat = 0.5,
            key = key,
            keyConfidence = 0.9,
            audibleStartTime = 0.5,
            contentEndTime = duration - 2,
            mixInTime = downbeats[4],
            energyCurve = energy,
            vocalProbability = vocal,
            lowEnergyCurve = energy.map { EnergySample(it.time, 0.6) },
        )
    }

    private fun plan(
        current: TrackAnalysis,
        next: TrackAnalysis,
        anchor: Double?,
        beats: Int? = null,
        cue: Double? = null,
        curve: TransitionCurve? = null,
    ) = planTransition(
        analysis = current,
        nextAnalysis = next,
        currentTrack = TransitionTrackInfo(current.trackId, (current.duration * 1000).toLong()),
        nextTrack = TransitionTrackInfo(next.trackId, (next.duration * 1000).toLong()),
        currentTime = 10.0,
        duration = current.duration,
        mode = CrossfadeMode.SMART,
        advanced = true,
        manualMixAnchor = anchor,
        manualMixBeats = beats,
        manualMixCue = cue,
        manualMixCurve = curve,
    )

    @Test
    fun aHandPlacedHandoffLandsWhereTheListenerPutIt() {
        val current = track("a", 120.0)
        val next = track("b", 124.0)
        val auto = plan(current, next, anchor = null)
        val placed = plan(current, next, anchor = 150.0)

        // The automatic plan ends near the content end; the hand-placed one
        // must not, and must land at the chosen point (snapped to a downbeat,
        // so within a bar of it).
        assertNotEquals(auto.transitionEnd, placed.transitionEnd)
        assertTrue(
            abs(placed.transitionEnd - 150.0) <= 4 * 60.0 / current.bpm,
            "hand-placed end ${placed.transitionEnd} should be near 150 s",
        )
        assertTrue(placed.transitionStart < placed.transitionEnd)
        assertTrue(placed.fadeSeconds > 0.0)
    }

    @Test
    fun aHandPlacedHandoffKeepsTheBeatMatchedBlend() {
        val current = track("a", 120.0)
        val next = track("b", 120.0)
        val placed = plan(current, next, anchor = 160.0)

        // Still a DJ blend: the cue and tempo match are produced from the
        // analysis, not from the placement.
        assertEquals(TransitionStyle.DJ_BLEND, placed.transitionStyle)
        assertTrue(placed.incomingCueTime >= 0.0)
        assertTrue(placed.incomingPlaybackRate > 0.0)
        assertTrue(placed.reason.contains("smart-manual"))
    }

    @Test
    fun anInvalidHandPlacementFallsBackToTheAutomaticPlan() {
        val current = track("a", 120.0)
        val next = track("b", 124.0)
        val auto = plan(current, next, anchor = null)
        // Beyond the outgoing content end is refused, not clamped past it.
        val past = plan(current, next, anchor = current.duration + 10.0)
        assertEquals(auto.transitionEnd, past.transitionEnd)
    }

    @Test
    fun aHandSizedBlendUsesTheChosenBars() {
        val current = track("a", 120.0)
        val next = track("b", 120.0)
        val oneBar = plan(current, next, anchor = null, beats = 4)
        val fourBars = plan(current, next, anchor = null, beats = 16)

        // The length is the listener's: the plan reports those exact beats and
        // the overlap grows with them (the handoff still lands on the anchor).
        assertEquals(4, oneBar.transitionBeats)
        assertEquals(16, fourBars.transitionBeats)
        assertTrue(
            fourBars.fadeSeconds > oneBar.fadeSeconds * 2,
            "four bars ${fourBars.fadeSeconds}s should be well longer than one ${oneBar.fadeSeconds}s",
        )
        assertEquals(oneBar.transitionEnd, fourBars.transitionEnd)
    }

    @Test
    fun aHandSizedBlendKeepsTheHandPlacedHandoff() {
        val current = track("a", 120.0)
        val next = track("b", 120.0)
        val placedOnly = plan(current, next, anchor = 150.0, beats = null)
        val placedAndSized = plan(current, next, anchor = 150.0, beats = 8)

        // Position and length are independent: sizing the blend must not slide
        // the handoff the listener already placed.
        assertEquals(placedOnly.transitionEnd, placedAndSized.transitionEnd, 1e-9)
        assertEquals(8, placedAndSized.transitionBeats)
        // Eight beats at 120 bpm is four seconds, whatever the planner wanted.
        assertEquals(4.0, placedAndSized.fadeSeconds, 1e-6)
    }

    @Test
    fun aHandPickedCueMovesOnlyTheIncomingSide() {
        val current = track("a", 120.0)
        val next = track("b", 120.0)
        val auto = plan(current, next, anchor = null)
        val cued = plan(current, next, anchor = null, cue = 42.0)

        assertEquals(42.0, cued.incomingCueTime, 1e-6)
        // The outgoing side is untouched: only the entry point moved.
        assertEquals(auto.transitionStart, cued.transitionStart, 1e-9)
        assertEquals(auto.transitionEnd, cued.transitionEnd, 1e-9)
    }

    @Test
    fun aCuePastTheTrackIsIgnored() {
        val current = track("a", 120.0)
        val next = track("b", 120.0)
        val auto = plan(current, next, anchor = null)
        assertEquals(auto.incomingCueTime, plan(current, next, anchor = null, cue = next.duration + 5.0).incomingCueTime, 1e-9)
    }

    @Test
    fun aHandPickedCurveOverridesTheStyle() {
        val current = track("a", 120.0, vocal = 0.9)
        val next = track("b", 120.0, vocal = 0.9)

        val smooth = plan(current, next, anchor = null, curve = TransitionCurve.SMOOTH)
        assertEquals(TransitionStyle.EQUAL_POWER, smooth.transitionStyle)
        assertEquals(0.0, smooth.vocalOverlap)

        val duck = plan(current, next, anchor = null, curve = TransitionCurve.VOCAL_DUCK)
        assertEquals(TransitionStyle.EQUAL_POWER, duck.transitionStyle)
        assertEquals(1.0, duck.vocalOverlap)

        val swap = plan(current, next, anchor = null, curve = TransitionCurve.BASS_SWAP)
        assertEquals(TransitionStyle.DJ_BLEND, swap.transitionStyle)
        assertTrue(swap.bassSwap)
    }

    @Test
    fun stretchStaysInsideSixPercent() {
        assertTrue(stretchReachable(120.0, 124.0))
        assertTrue(!stretchReachable(120.0, 130.0))
        assertTrue(stretchReachable(120.0, 115.0))
        assertTrue(!stretchReachable(120.0, 110.0))
    }

    @Test
    fun anOutOfRangeHandSizeIsIgnoredWholesale() {
        val current = track("a", 120.0)
        val next = track("b", 120.0)
        val auto = plan(current, next, anchor = null)

        // Zero or above the planner's beat ceiling is not a length the planner
        // can honour, so it falls all the way back to the automatic plan.
        assertEquals(auto, plan(current, next, anchor = null, beats = 0))
        assertEquals(auto, plan(current, next, anchor = null, beats = 33))
    }

    @Test
    fun anUnmixablePairStillTakesTheHandSizedFade() {
        // Tempo out of reach, clashing keys, both sung: a plain crossfade at the
        // content end, but the listener may still choose how long it runs.
        val current = track("a", 120.0, key = "C major", vocal = 0.9)
        val next = track("b", 94.0, key = "F♯ major", vocal = 0.9)
        val sized = plan(current, next, anchor = null, beats = 8)

        assertEquals(TransitionStyle.EQUAL_POWER, sized.transitionStyle)
        assertEquals(current.contentEndTime, sized.transitionEnd, 1e-6)
        assertEquals(4.0, sized.fadeSeconds, 1e-6)
    }
}
