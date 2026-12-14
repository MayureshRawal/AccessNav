package com.mayureshraval.accessnav.protocol

/**
 * What the engine temperature means, against the two limits the rider sets
 * (0 means that limit is off). With both limits off there is no label.
 */
enum class EngineState(val label: String) {
    WARMING_UP("Warming Up"),
    NORMAL("Normal"),
    HOT("Hot");

    companion object {
        fun of(tempC: Int, warmUpC: Int, hotC: Int): EngineState? = when {
            hotC > 0 && tempC >= hotC -> HOT
            warmUpC > 0 && tempC < warmUpC -> WARMING_UP
            warmUpC > 0 || hotC > 0 -> NORMAL
            else -> null
        }

        /** Maps raw engine byte (0..6 bar count or whole °C) into the 6 C-to-H LCD bars. */
        fun chBars(raw: Int): Int = when {
            raw <= 0 -> 0
            raw in 1..6 -> raw
            else -> (((raw - 30) / 15.0) + 1.0).toInt().coerceIn(1, 6)
        }

        fun ofBars(bars: Int): EngineState = when {
            bars <= 1 -> WARMING_UP
            bars >= 5 -> HOT
            else -> NORMAL
        }
    }
}
