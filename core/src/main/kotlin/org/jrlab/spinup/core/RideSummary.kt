package org.jrlab.spinup.core

/** Totals computed from a trimmed sample list; used for the FIT lap/session messages. */
data class RideSummary(
    val startMs: Long,
    val endMs: Long,
    val distanceM: Double,
    val avgSpeedMps: Float,
    val maxSpeedMps: Float,
    val avgPowerW: Int?,
    val maxPowerW: Int?,
    val avgCadenceRpm: Int?,
    /** Cumulative distance at each sample, same order as input. */
    val cumulativeDistanceM: List<Double>,
) {
    val elapsedS: Double get() = (endMs - startMs) / 1000.0

    companion object {
        const val MIN_RIDE_MS = 2 * 60_000L

        fun of(samples: List<Sample>): RideSummary? {
            if (samples.size < 2) return null
            val cum = ArrayList<Double>(samples.size)
            var dist = 0.0
            var prev: Sample? = null
            for (s in samples) {
                val p = prev
                if (p?.lat != null && p.lon != null && s.lat != null && s.lon != null) {
                    dist += Geo.distanceM(p.lat, p.lon, s.lat, s.lon)
                }
                cum.add(dist)
                if (s.lat != null) prev = s
            }
            val start = samples.first().timeMs
            val end = samples.last().timeMs
            val powers = samples.mapNotNull { it.powerW }
            // Average cadence conventionally excludes coasting zeros.
            val cads = samples.mapNotNull { it.cadenceRpm }.filter { it > 0 }
            val elapsedS = (end - start) / 1000.0
            return RideSummary(
                startMs = start,
                endMs = end,
                distanceM = dist,
                avgSpeedMps = if (elapsedS > 0) (dist / elapsedS).toFloat() else 0f,
                maxSpeedMps = samples.mapNotNull { it.speedMps }.maxOrNull() ?: 0f,
                avgPowerW = powers.takeIf { it.isNotEmpty() }?.average()?.toInt(),
                maxPowerW = powers.maxOrNull(),
                avgCadenceRpm = cads.takeIf { it.isNotEmpty() }?.average()?.toInt(),
                cumulativeDistanceM = cum,
            )
        }
    }
}
