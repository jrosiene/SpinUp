package org.jrlab.spinup.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CyclingPowerTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test fun powerOnly() {
        // flags 0x0000, power 250 W
        val m = CyclingPowerParser.parse(bytes(0x00, 0x00, 0xFA, 0x00))!!
        assertEquals(250, m.powerW())
        assertNull(m.crankRevs)
    }

    @Test fun balanceAndCrank() {
        // flags: balance(bit0) + crank(bit5) = 0x21; power 300; balance 100 (=50%);
        // crank revs 0x0102, event time 0x0400 (1.0 s)
        val m = CyclingPowerParser.parse(bytes(0x21, 0x00, 0x2C, 0x01, 100, 0x02, 0x01, 0x00, 0x04))!!
        assertEquals(300, m.powerW())
        assertEquals(50f, m.balancePercent)
        assertEquals(0x0102, m.crankRevs)
        assertEquals(0x0400, m.crankEventTime1024)
    }

    @Test fun skipsWheelData() {
        // flags: wheel(bit4) + crank(bit5) = 0x30; power 100; 6 bytes wheel; crank 5 @ 2048
        val m = CyclingPowerParser.parse(
            bytes(0x30, 0x00, 0x64, 0x00, 1, 2, 3, 4, 5, 6, 0x05, 0x00, 0x00, 0x08)
        )!!
        assertEquals(5, m.crankRevs)
        assertEquals(2048, m.crankEventTime1024)
    }

    @Test fun negativePowerIsSigned() {
        val m = CyclingPowerParser.parse(bytes(0x00, 0x00, 0xFF, 0xFF))!!
        assertEquals(-1, m.powerW())
    }

    @Test fun cadenceFromCrankEvents() {
        val c = CadenceCalculator()
        c.update(10, 0, 0)
        // one rev in 0.666 s (682/1024) -> ~90 rpm
        assertEquals(90, c.update(11, 682, 1000))
    }

    @Test fun cadenceHandlesWrap() {
        val c = CadenceCalculator()
        c.update(0xFFFF, 0xFF00, 0)
        // +1 rev, +682 ticks across the uint16 wrap
        assertEquals(90, c.update(0x0000, (0xFF00 + 682) and 0xFFFF, 1000))
    }

    @Test fun cadenceGoesToZeroWhenCoasting() {
        val c = CadenceCalculator(staleAfterMs = 3000)
        c.update(10, 0, 0)
        c.update(11, 682, 1000)
        assertEquals(90, c.update(11, 682, 2000)) // repeated event, still fresh
        assertEquals(0, c.update(11, 682, 5000))  // stale
    }

    private fun PowerMeasurement.powerW() = powerWatts
}
