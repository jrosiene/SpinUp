package org.jrlab.spinup.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GeoTest {
    @Test fun oneDegreeLatitudeIsAbout111km() {
        assertEquals(111_195.0, Geo.distanceM(47.0, -122.0, 48.0, -122.0), 100.0)
    }

    @Test fun semicircles() {
        assertEquals(0, Geo.toSemicircles(0.0))
        assertEquals(1073741824, Geo.toSemicircles(90.0))
    }

    @Test fun commuteRuleMatchesStartOrEnd() {
        val home = Place("home", 47.668, -122.384)
        val ride = listOf(
            Sample(0, lat = 47.6681, lon = -122.3841),
            Sample(1000, lat = 47.62, lon = -122.30),
        )
        assertTrue(CommuteRule.isCommute(ride, listOf(home)))
        assertFalse(CommuteRule.isCommute(ride.drop(1), listOf(home)))
    }

    @Test fun journalRoundTrip() {
        val s = Sample(123, 47.1, -122.2, 30.5, 5.5f, 250, 88)
        assertEquals(s, Sample.fromJournalLine(s.toJournalLine()))
        val sparse = Sample(5)
        assertEquals(sparse, Sample.fromJournalLine(sparse.toJournalLine()))
    }
}
