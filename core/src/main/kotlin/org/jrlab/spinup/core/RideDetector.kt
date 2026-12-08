package org.jrlab.spinup.core

/**
 * Decides when a ride really started and when it ended. Pure logic, no Android, so it
 * can be unit tested with synthetic sample streams.
 *
 * Lifecycle: the pedals wake -> ARMED (buffering pre-roll) -> RECORDING once we've seen
 * sustained riding -> FINISHED after a long stop. If the confirm never happens (bike
 * carried downstairs, pedals bumped in the garage), we ABANDON and record nothing.
 */
data class DetectorConfig(
    /** Counts as moving: GPS speed at or above this, or any cadence. ~3.4 mph. */
    val movingSpeedMps: Float = 1.5f,
    /** Counts toward confirming a ride: ~8 mph. */
    val confirmSpeedMps: Float = 3.5f,
    /** Samples (≈ seconds) at confirm speed needed within the current moving streak. */
    val confirmFastSamples: Int = 20,
    /** A moving streak survives gaps this long (stop signs, track crossings). */
    val streakGapMs: Long = 15_000,
    /** Give up if no confirm this long after waking. */
    val armTimeoutMs: Long = 5 * 60_000,
    /** Pre-roll kept before confirm so the start of the ride isn't lost. */
    val preRollMs: Long = 3 * 60_000,
    /** End the ride after this long without moving (long lights are ~2 min max). */
    val stopTimeoutMs: Long = 5 * 60_000,
    /** Faster end if pedals have gone quiet AND we've been stopped a while. */
    val pedalsGoneMs: Long = 2 * 60_000,
    val pedalsGoneStoppedMs: Long = 60_000,
)

sealed interface Decision {
    data object None : Decision
    /** Ride confirmed: write these buffered samples (start of the ride) first. */
    data class Start(val backfill: List<Sample>) : Decision
    /** Write this sample to the journal. */
    data class Append(val sample: Sample) : Decision
    /** Ride over. Trim anything after [endMs] (the idle tail) before export. */
    data class Stop(val endMs: Long) : Decision
    /** Never confirmed; discard everything. */
    data object Abandon : Decision
}

class RideDetector(private val cfg: DetectorConfig = DetectorConfig(), wokeAtMs: Long) {
    enum class State { ARMED, RECORDING, FINISHED, ABANDONED }

    var state = State.ARMED
        private set

    private val wokeAt = wokeAtMs
    private val buffer = ArrayDeque<Sample>()
    private var streakStartMs: Long? = null
    private var lastMovingMs: Long? = null
    private var fastCount = 0
    private var lastPedalsMs = wokeAtMs

    fun onSample(s: Sample, pedalsPresent: Boolean): Decision {
        val now = s.timeMs
        if (pedalsPresent) lastPedalsMs = now
        val moving = (s.speedMps ?: 0f) >= cfg.movingSpeedMps || (s.cadenceRpm ?: 0) > 0

        return when (state) {
            State.ARMED -> armed(s, now, moving)
            State.RECORDING -> recording(s, now, moving)
            State.FINISHED, State.ABANDONED -> Decision.None
        }
    }

    /** Manual stop from the notification or UI. */
    fun stopNow(nowMs: Long): Decision = when (state) {
        State.RECORDING -> { state = State.FINISHED; Decision.Stop(lastMovingMs ?: nowMs) }
        State.ARMED -> { state = State.ABANDONED; Decision.Abandon }
        else -> Decision.None
    }

    private fun armed(s: Sample, now: Long, moving: Boolean): Decision {
        buffer.addLast(s)
        while (buffer.isNotEmpty() && now - buffer.first().timeMs > cfg.preRollMs) buffer.removeFirst()

        if (moving) {
            val last = lastMovingMs
            if (streakStartMs == null || last == null || now - last > cfg.streakGapMs) {
                streakStartMs = now
                fastCount = 0
            }
            lastMovingMs = now
            if ((s.speedMps ?: 0f) >= cfg.confirmSpeedMps) fastCount++
        }

        if (fastCount >= cfg.confirmFastSamples) {
            state = State.RECORDING
            val from = (streakStartMs ?: now) - 10_000
            val backfill = buffer.filter { it.timeMs >= from }
            buffer.clear()
            return Decision.Start(backfill)
        }
        if (now - wokeAt > cfg.armTimeoutMs) {
            state = State.ABANDONED
            buffer.clear()
            return Decision.Abandon
        }
        return Decision.None
    }

    private fun recording(s: Sample, now: Long, moving: Boolean): Decision {
        if (moving) lastMovingMs = now
        val stoppedFor = now - (lastMovingMs ?: now)
        val pedalsQuietFor = now - lastPedalsMs

        val longStop = stoppedFor >= cfg.stopTimeoutMs
        val pedalsGone = pedalsQuietFor >= cfg.pedalsGoneMs && stoppedFor >= cfg.pedalsGoneStoppedMs
        if (longStop || pedalsGone) {
            state = State.FINISHED
            return Decision.Stop((lastMovingMs ?: now) + 5_000)
        }
        return Decision.Append(s)
    }
}
