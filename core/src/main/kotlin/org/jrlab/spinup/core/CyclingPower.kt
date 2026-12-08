package org.jrlab.spinup.core

/**
 * Parser for the Bluetooth SIG Cycling Power Measurement characteristic (0x2A63),
 * which is what the Assiomas send over BLE.
 *
 * Layout: flags (uint16 LE), instantaneous power (sint16 LE, watts), then optional
 * fields in flag-bit order. We parse through crank revolution data and ignore the rest.
 */
data class PowerMeasurement(
    val powerWatts: Int,
    /** Left/right balance as % contribution of the reference pedal, if present. */
    val balancePercent: Float?,
    val crankRevs: Int?,          // cumulative, uint16, wraps
    val crankEventTime1024: Int?, // last crank event time, 1/1024 s, uint16, wraps
)

object CyclingPowerParser {
    private const val FLAG_BALANCE = 1 shl 0
    private const val FLAG_ACC_TORQUE = 1 shl 2
    private const val FLAG_WHEEL_REV = 1 shl 4
    private const val FLAG_CRANK_REV = 1 shl 5

    fun parse(bytes: ByteArray): PowerMeasurement? {
        if (bytes.size < 4) return null
        var i = 0
        val flags = u16(bytes, i); i += 2
        val power = s16(bytes, i); i += 2

        var balance: Float? = null
        if (flags and FLAG_BALANCE != 0) {
            if (bytes.size < i + 1) return null
            balance = (bytes[i].toInt() and 0xFF) / 2f; i += 1
        }
        if (flags and FLAG_ACC_TORQUE != 0) i += 2
        if (flags and FLAG_WHEEL_REV != 0) i += 6

        var revs: Int? = null
        var time: Int? = null
        if (flags and FLAG_CRANK_REV != 0) {
            if (bytes.size < i + 4) return null
            revs = u16(bytes, i); time = u16(bytes, i + 2)
        }
        return PowerMeasurement(power, balance, revs, time)
    }

    private fun u16(b: ByteArray, i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
    private fun s16(b: ByteArray, i: Int) = u16(b, i).toShort().toInt()
}

/**
 * Turns successive crank (revs, eventTime) pairs into cadence (rpm).
 * Power meters repeat the last crank event when the crank hasn't completed a new
 * revolution, so cadence is held briefly and then drops to 0 once no new event arrives.
 */
class CadenceCalculator(private val staleAfterMs: Long = 3_000) {
    private var lastRevs: Int? = null
    private var lastEvent: Int? = null
    private var lastNewEventAtMs: Long = 0
    private var cadence: Int = 0

    fun update(revs: Int, eventTime1024: Int, nowMs: Long): Int {
        val pr = lastRevs
        val pe = lastEvent
        if (pr != null && pe != null) {
            val dRevs = (revs - pr) and 0xFFFF
            val dTime = (eventTime1024 - pe) and 0xFFFF
            if (dRevs > 0 && dTime > 0) {
                val rpm = dRevs * 60.0 * 1024.0 / dTime
                if (rpm < 250) cadence = rpm.toInt() // drop garbage
                lastNewEventAtMs = nowMs
            } else if (nowMs - lastNewEventAtMs > staleAfterMs) {
                cadence = 0
            }
        } else {
            lastNewEventAtMs = nowMs
        }
        lastRevs = revs
        lastEvent = eventTime1024
        return cadence
    }
}
