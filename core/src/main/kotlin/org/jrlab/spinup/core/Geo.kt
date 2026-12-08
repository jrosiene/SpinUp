package org.jrlab.spinup.core

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object Geo {
    private const val EARTH_R_M = 6_371_000.0

    fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).let { it * it } +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).let { it * it }
        return 2 * EARTH_R_M * asin(sqrt(a))
    }

    /** FIT stores lat/lon as int32 "semicircles". */
    fun toSemicircles(deg: Double): Int = (deg * (2147483648.0 / 180.0)).toInt()
}

/** A saved place (home, hospital, ...) used to decide whether a ride is a commute. */
data class Place(val name: String, val lat: Double, val lon: Double, val radiusM: Double = 300.0)

object CommuteRule {
    /** Auto-upload if the ride starts OR ends near a saved place. */
    fun isCommute(samples: List<Sample>, places: List<Place>): Boolean {
        val fixes = samples.filter { it.lat != null && it.lon != null }
        if (fixes.isEmpty() || places.isEmpty()) return false
        val ends = listOf(fixes.first(), fixes.last())
        return ends.any { s -> places.any { p -> Geo.distanceM(s.lat!!, s.lon!!, p.lat, p.lon) <= p.radiusM } }
    }
}
