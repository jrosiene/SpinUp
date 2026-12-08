package org.jrlab.spinup.core

/**
 * One merged sample, nominally 1 Hz. Any field can be null (GPS not fixed yet,
 * pedals asleep, etc.). This is also the line format of the on-disk journal.
 */
data class Sample(
    val timeMs: Long,
    val lat: Double? = null,
    val lon: Double? = null,
    val altM: Double? = null,
    val speedMps: Float? = null,
    val powerW: Int? = null,
    val cadenceRpm: Int? = null,
) {
    fun toJournalLine(): String =
        listOf(timeMs, lat, lon, altM, speedMps, powerW, cadenceRpm).joinToString(",") { it?.toString() ?: "" }

    companion object {
        fun fromJournalLine(line: String): Sample? {
            val p = line.split(",")
            if (p.size != 7) return null
            return try {
                Sample(
                    timeMs = p[0].toLong(),
                    lat = p[1].toDoubleOrNull(),
                    lon = p[2].toDoubleOrNull(),
                    altM = p[3].toDoubleOrNull(),
                    speedMps = p[4].toFloatOrNull(),
                    powerW = p[5].toIntOrNull(),
                    cadenceRpm = p[6].toIntOrNull(),
                )
            } catch (_: NumberFormatException) {
                null
            }
        }
    }
}
