package org.jrlab.spinup.fit

import com.garmin.fit.Activity
import com.garmin.fit.ActivityMesg
import com.garmin.fit.DateTime
import com.garmin.fit.Event
import com.garmin.fit.EventMesg
import com.garmin.fit.EventType
import com.garmin.fit.FileEncoder
import com.garmin.fit.FileIdMesg
import com.garmin.fit.Fit
import com.garmin.fit.LapMesg
import com.garmin.fit.Manufacturer
import com.garmin.fit.RecordMesg
import com.garmin.fit.SessionMesg
import com.garmin.fit.Sport
import com.garmin.fit.SubSport
import org.jrlab.spinup.core.Geo
import org.jrlab.spinup.core.RideSummary
import org.jrlab.spinup.core.Sample
import java.io.File
import java.util.Date
import java.util.TimeZone

/**
 * Journal (append-only text, crash-safe) -> FIT activity file that Strava/RWGPS accept.
 * One lap, one session, no auto-pause (commutes; elapsed == timer time).
 */
object FitExporter {

    fun readJournal(journal: File): List<Sample> =
        journal.readLines().mapNotNull(Sample::fromJournalLine).sortedBy { it.timeMs }

    /** Returns null if the ride is too short to be worth keeping. */
    fun export(samples: List<Sample>, out: File): RideSummary? {
        val summary = RideSummary.of(samples) ?: return null
        if (summary.endMs - summary.startMs < RideSummary.MIN_RIDE_MS) return null

        val start = dt(summary.startMs)
        val end = dt(summary.endMs)
        val enc = FileEncoder(out, Fit.ProtocolVersion.V2_0)
        try {
            enc.write(FileIdMesg().apply {
                type = com.garmin.fit.File.ACTIVITY
                manufacturer = Manufacturer.DEVELOPMENT
                product = 1
                serialNumber = 1L
                timeCreated = start
            })
            enc.write(EventMesg().apply {
                timestamp = start
                event = Event.TIMER
                eventType = EventType.START
            })

            samples.forEachIndexed { i, s ->
                enc.write(RecordMesg().apply {
                    timestamp = dt(s.timeMs)
                    if (s.lat != null && s.lon != null) {
                        positionLat = Geo.toSemicircles(s.lat!!)
                        positionLong = Geo.toSemicircles(s.lon!!)
                    }
                    s.altM?.let { enhancedAltitude = it.toFloat() }
                    s.speedMps?.let { enhancedSpeed = it }
                    distance = summary.cumulativeDistanceM[i].toFloat()
                    s.powerW?.let { power = it }
                    s.cadenceRpm?.let { cadence = it.toShort() }
                })
            }

            val elapsed = summary.elapsedS.toFloat()
            enc.write(EventMesg().apply {
                timestamp = end
                event = Event.TIMER
                eventType = EventType.STOP_ALL
            })
            enc.write(LapMesg().apply {
                messageIndex = 0
                timestamp = end
                startTime = start
                totalElapsedTime = elapsed
                totalTimerTime = elapsed
                totalDistance = summary.distanceM.toFloat()
                summary.avgPowerW?.let { avgPower = it }
                summary.maxPowerW?.let { maxPower = it }
                summary.avgCadenceRpm?.let { avgCadence = it.toShort() }
                event = Event.LAP
                eventType = EventType.STOP
            })
            enc.write(SessionMesg().apply {
                messageIndex = 0
                timestamp = end
                startTime = start
                totalElapsedTime = elapsed
                totalTimerTime = elapsed
                totalDistance = summary.distanceM.toFloat()
                enhancedAvgSpeed = summary.avgSpeedMps
                enhancedMaxSpeed = summary.maxSpeedMps
                summary.avgPowerW?.let { avgPower = it }
                summary.maxPowerW?.let { maxPower = it }
                summary.avgCadenceRpm?.let { avgCadence = it.toShort() }
                sport = Sport.CYCLING
                subSport = SubSport.GENERIC
                firstLapIndex = 0
                numLaps = 1
                event = Event.SESSION
                eventType = EventType.STOP
            })
            enc.write(ActivityMesg().apply {
                timestamp = end
                totalTimerTime = elapsed
                numSessions = 1
                type = Activity.MANUAL
                event = Event.ACTIVITY
                eventType = EventType.STOP
                val offsetS = TimeZone.getDefault().getOffset(summary.endMs) / 1000
                localTimestamp = end.timestamp + offsetS
            })
        } finally {
            enc.close()
        }
        return summary
    }

    private fun dt(ms: Long) = DateTime(Date(ms))
}
