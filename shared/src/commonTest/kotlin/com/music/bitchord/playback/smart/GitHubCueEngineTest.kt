package com.music.bitchord.playback.smart

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The GitHub engine's ports: rhythm-entrance cueing and vocal-safe exits. */
class GitHubCueEngineTest {

    private val duration = 200.0

    private fun track(
        energyAfter: Double,
        entrance: Double,
        candidates: List<MixCandidate>,
        vocal: ((Double) -> Double)? = null,
    ): TrackAnalysis {
        const val bpm = 120.0
        val beat = 60.0 / bpm
        val downbeats = generateSequence(0.0) { it + 4 * beat }.takeWhile { it < duration - 1 }.toList()
        val curve = (0 until (duration * 2).toInt()).map {
            val time = it / 2.0
            EnergySample(time, if (time >= entrance) energyAfter else 0.05)
        }
        val mask = if (vocal != null) curve.map { vocal(it.time) } else emptyList()
        return TrackAnalysis(
            status = TrackAnalysis.STATUS_READY,
            trackId = "t$entrance",
            duration = duration,
            bpm = bpm,
            beatInterval = beat,
            beatConfidence = 0.9,
            downbeats = downbeats,
            phraseBoundaries = downbeats.filterIndexed { i, _ -> i % 8 == 0 },
            firstBeat = 0.0,
            audibleStartTime = 0.0,
            contentEndTime = duration - 1,
            mixInTime = candidates.first().time,
            mixInCandidates = candidates,
            energyCurve = curve,
            vocalActivityMask = mask,
            vocalProbability = if (vocal != null) 0.8 else 0.1,
            lowEnergyCurve = curve.map { EnergySample(it.time, it.energy) },
        )
    }

    @Test
    fun aWeakStructuralCueMovesToTheRhythmEntrance() {
        val analysis = track(
            energyAfter = 1.0,
            entrance = 40.0,
            candidates = listOf(
                MixCandidate(4.0, 0.99, "main_drop"),
                MixCandidate(40.0, 0.5, "phrase"),
            ),
        )
        val cue = refineIncomingCueGitHub(analysis)
        assertTrue(abs(cue - 40.0) <= 2.0, "expected the entrance at 40 s, got $cue")
    }

    @Test
    fun aStrongStructuralCueIsKeptOnFlatMaterial() {
        val analysis = track(
            energyAfter = 1.0,
            entrance = 0.0,
            candidates = listOf(
                MixCandidate(4.0, 0.99, "main_drop"),
                MixCandidate(40.0, 0.5, "phrase"),
            ),
        )
        assertEquals(4.0, refineIncomingCueGitHub(analysis), 0.01)
    }

    @Test
    fun aQuietExitIsLeftAlone() {
        val analysis = track(
            energyAfter = 1.0,
            entrance = 0.0,
            candidates = listOf(MixCandidate(4.0, 0.9, "main_drop")),
            vocal = { 0.0 },
        )
        assertEquals(155.0, vocalSafeMixOutAnchor(analysis, 155.0), 0.01)
    }

    @Test
    fun aSustainedVocalMovesTheExitToTheNextQuietDownbeat() {
        val analysis = track(
            energyAfter = 1.0,
            entrance = 0.0,
            candidates = listOf(MixCandidate(4.0, 0.9, "main_drop")),
            vocal = { if (it >= 150.0 && it < 160.0) 1.0 else 0.0 },
        )
        val safe = vocalSafeMixOutAnchor(analysis, 155.0, contentEnd = 168.0)
        assertTrue(safe > 160.0, "expected an exit past the vocal, got $safe")
        assertTrue(safe <= 168.0)
    }
}
