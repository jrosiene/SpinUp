package org.jrlab.spinup.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RideDetectorTest {
    private fun s(t: Int, speed: Float, cad: Int = 0) =
        Sample(timeMs = t * 1000L, speedMps = speed, cadenceRpm = cad)

    /** Feed one sample per second; return every non-None decision with its time. */
    private fun run(d: RideDetector, speeds: List<Pair<Float, Int>>, pedals: (Int) -> Boolean = { true }) =
        speeds.mapIndexedNotNull { t, (v, c) ->
            d.onSample(s(t, v, c), pedals(t)).takeIf { it != Decision.None && it !is Decision.Append }?.let { t to it }
        }

    @Test fun normalCommuteStartsAndStops() {
        val d = RideDetector(wokeAtMs = 0)
        val ride = List(30) { 0f to 0 } +          // standing around after the pedals wake
            List(600) { 6f to 85 } +               // 10 min riding
            List(400) { 0f to 0 }                  // parked
        val events = run(d, ride)

        val (tStart, start) = events[0]
        assertIs<Decision.Start>(start)
        assertEquals(49, tStart)                   // 20th fast sample
        // backfill begins 10 s before the moving streak started at t=30
        assertEquals(20_000, start.backfill.first().timeMs)

        val (_, stop) = events[1]
        assertIs<Decision.Stop>(stop)
        assertEquals(629_000 + 5_000, stop.endMs)  // last moving sample + 5 s
        assertEquals(RideDetector.State.FINISHED, d.state)
    }

    @Test fun carryingBikeDownstairsIsAbandoned() {
        val d = RideDetector(wokeAtMs = 0)
        val events = run(d, List(400) { (if (it % 5 == 0) 1.6f else 0f) to 0 })
        assertEquals(listOf(Decision.Abandon), events.map { it.second })
    }

    @Test fun redLightDoesNotEndRide() {
        val d = RideDetector(wokeAtMs = 0)
        val ride = List(60) { 6f to 85 } + List(150) { 0f to 0 } + List(60) { 6f to 85 }
        val events = run(d, ride)
        assertEquals(1, events.size)
        assertIs<Decision.Start>(events[0].second)
        assertEquals(RideDetector.State.RECORDING, d.state)
    }

    @Test fun pedalsGoneEndsRideSooner() {
        val d = RideDetector(wokeAtMs = 0)
        val ride = List(120) { 6f to 85 } + List(200) { 0f to 0 }
        val events = run(d, ride, pedals = { it < 125 })
        val (t, stop) = events.last()
        assertIs<Decision.Stop>(stop)
        assertTrue(t < 120 + 300, "should end before the 5-min stop timeout, ended at $t")
    }

    @Test fun briefGpsDropoutsKeepStreak() {
        val d = RideDetector(wokeAtMs = 0)
        // fast riding with a 10 s gap (under the 15 s streak gap) in the middle
        val ride = List(12) { 6f to 85 } + List(10) { 0f to 0 } + List(12) { 6f to 85 }
        val events = run(d, ride)
        assertIs<Decision.Start>(events.single().second)
    }
}
