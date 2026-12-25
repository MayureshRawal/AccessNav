package com.mayureshraval.accessnav.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BikeDataTest {

    private fun bytes(hex: String) = hex.split(" ").map { it.toInt(16).toByte() }.toByteArray()

    // Received from a Gixxer SF 250 dash.
    private val sf250 = "A5 37 30 30 30 30 30 33 32 39 32 30 30 30 37 34 38 30 30 34 37 31 31 4E 35 26 FF FF FE 7F"

    @Test fun gixxerFrame() {
        assertEquals(BikeData(0, 3292, 74.8, 471.1, 5, null, 38), BikeData.parse(bytes(sf250)))
    }

    @Test fun liveFrameOmitsTemperatureButKeepsTripAndFuel() {
        val legacyReading = BikeData.parse(bytes(sf250))!!
        assertEquals(legacyReading.copy(engineTempC = null), BikeData.parse(bytes(sf250), readTemperature = false))
    }

    @Test fun badChecksumIgnored() {
        assertNull(BikeData.parse(bytes(sf250.replace("FE 7F", "FD 7F"))))
    }

    @Test fun otherFramesIgnored() {
        assertNull(BikeData.parse(SuzukiFrames.hello("Mom", true)))
    }

    @Test fun fuelBarsRangeUpToFive() {
        val f = bytes(sf250)
        f[24] = '6'.code.toByte()
        f[28] = SuzukiFrames.checksum(f, SuzukiFrames.Checksum.SUM)
        assertNull(BikeData.parse(f)!!.fuelBars)
        assertNull(BikeData.parse(f)!!.batteryPercent)
    }

    @Test fun engineTemperature() {
        assertEquals(38, BikeData.parse(bytes(sf250))!!.engineTempC)
        assertEquals(ThermalPayload(38), BikeData.thermalPayload(bytes(sf250)))
        val f = bytes(sf250)
        f[25] = 0xFF.toByte()
        f[28] = SuzukiFrames.checksum(f, SuzukiFrames.Checksum.SUM)
        assertNull(BikeData.parse(f)!!.engineTempC)
        assertEquals(ThermalPayload.NO_SAMPLE, BikeData.thermalPayload(f))

        // Access 125 / Burgman frame where [25..27] is 24-bit fuel consumption (non-FF [26..27]):
        // must not report 0°C or 1°C bogus engine temperature!
        val accessConsume = bytes(sf250)
        accessConsume[25] = 0x01
        accessConsume[26] = 0x12
        accessConsume[27] = 0x34
        accessConsume[28] = SuzukiFrames.checksum(accessConsume, SuzukiFrames.Checksum.INVERTED)
        assertNull(BikeData.parse(accessConsume)!!.engineTempC)
        assertEquals(ThermalPayload.FUEL_PAYLOAD, BikeData.thermalPayload(accessConsume))

        // Unpopulated byte [25] = 0x00 with FF FF must also not trigger fake 0°C alerts.
        val zeroByte = bytes(sf250)
        zeroByte[25] = 0x00
        zeroByte[28] = SuzukiFrames.checksum(zeroByte, SuzukiFrames.Checksum.INVERTED)
        assertNull(BikeData.parse(zeroByte)!!.engineTempC)
    }

    @Test fun saveAndLoad() {
        val d = BikeData(0, 3292, 74.8, 471.1, 5, null, 86)
        assertEquals(d, BikeData.decode(d.encode()))
        // Saved before engine temperature was added.
        assertEquals(BikeData(0, 3292, 74.8, 471.1, 5, null), BikeData.decode("3292;74.8;471.1;5;"))
        assertNull(BikeData.decode("garbage"))
    }
}
