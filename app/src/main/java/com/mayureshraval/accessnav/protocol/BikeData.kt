package com.mayureshraval.accessnav.protocol

/**
 * What the dash reports about the bike. The dash sends it on its own every
 * 5 seconds while the link is up.
 */
data class BikeData(
    val speedKmh: Int,
    val odoKm: Int,
    val tripAKm: Double,
    val tripBKm: Double,
    /** Fuel gauge bars, 0 to 6, on petrol models. */
    val fuelBars: Int?,
    /** Battery charge in percent, on electric models. */
    val batteryPercent: Int?,
    /** Engine temperature in whole °C, from byte 25; null when the dash sends no reading. */
    val engineTempC: Int? = null,
) {
    /** For saving the last reading: "odo;tripA;tripB;fuel;battery;engine" (speed is not kept). */
    fun encode(): String =
        listOf(odoKm, tripAKm, tripBKm, fuelBars ?: "", batteryPercent ?: "", engineTempC ?: "").joinToString(";")

    companion object {
        const val MAX_FUEL_BARS = 5
        private const val NO_ENGINE_TEMP = 0xFF

        fun decode(s: String?): BikeData? {
            val p = s?.split(';') ?: return null
            // Five fields before engine temperature was added.
            if (p.size != 5 && p.size != 6) return null
            return BikeData(
                speedKmh = 0,
                odoKm = p[0].toIntOrNull() ?: return null,
                tripAKm = p[1].toDoubleOrNull() ?: return null,
                tripBKm = p[2].toDoubleOrNull() ?: return null,
                fuelBars = p[3].toIntOrNull(),
                batteryPercent = null,
                engineTempC = p.getOrNull(5)?.toIntOrNull(),
            )
        }

        /**
         * Reads the Access 125 dash's "?7" frame:
         *
         *   [2..4]   road speed, km/h, 3 ASCII digits
         *   [5..10]  odometer, km, 6 ASCII digits
         *   [11..16] Trip A in 0.1 km, 6 ASCII digits
         *   [17..22] Trip B in 0.1 km, 6 ASCII digits
         *   [24]     fuel bars as '0'..'5'
         *   [25]     engine temperature byte; 0xFF = no reading
         */
        fun parse(frame: ByteArray): BikeData? {
            if (frame.size != 30 || frame[0] != SuzukiFrames.START || frame[1] != '7'.code.toByte() ||
                frame[29] != SuzukiFrames.END
            ) return null
            val c = frame[28]
            if (c != SuzukiFrames.checksum(frame, SuzukiFrames.Checksum.SUM) &&
                c != SuzukiFrames.checksum(frame, SuzukiFrames.Checksum.INVERTED)
            ) return null
            val speed = digits(frame, 2, 3) ?: return null
            val odo = digits(frame, 5, 6) ?: return null
            val tripA = digits(frame, 11, 6) ?: return null
            val tripB = digits(frame, 17, 6) ?: return null
            val f = frame[24].toInt() and 0xFF
            val bars = if (f in '0'.code..('0'.code + MAX_FUEL_BARS)) f - '0'.code else null
            val b25 = frame[25].toInt() and 0xFF
            val b26 = frame[26].toInt() and 0xFF
            val b27 = frame[27].toInt() and 0xFF
            // Gixxer / V-Strom put whole °C in [25] and FF FF in [26..27].
            // Access 125 / Burgman put 24-bit fuel consumption in [25..27] (where b25 is 0x00/0x01 and b26/b27 != FF),
            // so never misread b25 = 0x00 or non-FFFF trailing bytes as 0°C engine temperature.
            val hasEngineSensor = (b26 == NO_ENGINE_TEMP && b27 == NO_ENGINE_TEMP)
            val engine = if (hasEngineSensor && b25 != NO_ENGINE_TEMP && b25 > 0) b25 else null
            return BikeData(speed, odo, tripA / 10.0, tripB / 10.0, bars, null, engine)
        }

        private fun digits(f: ByteArray, at: Int, len: Int): Int? {
            var v = 0
            for (i in at until at + len) {
                val d = (f[i].toInt() and 0xFF) - '0'.code
                if (d !in 0..9) return null
                v = v * 10 + d
            }
            return v
        }
    }
}
