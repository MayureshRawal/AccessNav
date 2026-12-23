package com.mayureshraval.accessnav.roadsense

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoadConditionDetectorTest {
    private class Run {
        private val detector = RoadConditionDetector()
        private var time = 0L
        val events = ArrayList<RoadConditionDetector.Reading>()
        fun move(
            steps: Int, vertical: Double = 0.35, horizontal: Double = 0.3, gyro: Double? = 0.15,
            yaw: Double = 0.08, speed: Double = 8.0, decel: Double? = null, direction: Boolean = true,
        ) {
            repeat(steps) {
                time += 20
                events += detector.sample(RoadConditionDetector.Sample(time, vertical, horizontal,
                    yaw.takeIf { gyro != null }, gyro, speed, decel, direction)).events
            }
        }
        fun kinds() = events.map { it.condition }
    }

    @Test fun speedBumpUsesBrakeCrestAndAccelerationWithoutCountingBrakingAlone() {
        val run = Run()
        run.move(60)
        run.move(35, horizontal = 2.0, speed = 3.5, decel = 2.2)
        run.move(12, vertical = 2.7, speed = 2.0)
        run.move(8, vertical = -2.0, speed = 2.0)
        run.move(18, speed = 2.0)
        assertTrue(RoadCondition.SPEED_BUMP !in run.kinds())
        run.move(20, speed = 3.6)
        assertEquals(1, run.kinds().count { it == RoadCondition.SPEED_BUMP })
    }

    @Test fun classifiesDropAndReboundAsPossiblePothole() {
        val run = Run()
        run.move(60)
        run.move(3, vertical = -8.0)
        run.move(3, vertical = 5.0)
        run.move(25)
        // Another hit too soon is likely the other wheel.
        run.move(3, vertical = -9.0)
        run.move(3, vertical = 5.0)
        run.move(25)
        assertEquals(listOf(RoadCondition.POTHOLE), run.kinds())
    }

    @Test fun classifiesBroadRiseAndReboundAsPossibleSpeedBump() {
        val run = Run()
        run.move(60)
        run.move(8, vertical = 7.0)
        run.move(4, vertical = -4.0)
        run.move(25)
        assertEquals(listOf(RoadCondition.SPEED_BUMP), run.kinds())
    }

    @Test fun rejectsPhoneHandlingAndKeepsUncertainImpactGeneric() {
        val run = Run()
        run.move(60)
        run.move(3, vertical = -8.0, gyro = 3.0)
        run.move(3, vertical = 5.0, gyro = 3.0)
        run.move(60)
        assertTrue(run.events.isEmpty())
        run.move(3, vertical = -9.0, gyro = null)
        run.move(3, vertical = 5.0, gyro = null)
        run.move(25)
        assertEquals(listOf(RoadCondition.JERK), run.kinds())
    }

    @Test fun corroboratesBrakingAndCountsSmoothSectionsOnlyOnce() {
        val run = Run()
        run.move(400)
        assertEquals(listOf(RoadCondition.SMOOTH), run.kinds())
        run.move(45, horizontal = 3.0, decel = 2.2)
        assertEquals(listOf(RoadCondition.SMOOTH, RoadCondition.BRAKING), run.kinds())
        run.move(30, horizontal = 3.0, yaw = 0.8)
        assertEquals(2, run.events.size)
    }

    @Test fun readOldAndNewTripEvents() {
        val old = Jerk.decode("1000,19.0,72.0,6.0,20.0").single()
        assertEquals(RoadCondition.JERK, old.condition)
        val event = old.copy(condition = RoadCondition.POTHOLE)
        assertEquals(listOf(old, event), Jerk.decode(Jerk.encode(listOf(old, event))))
    }

    private fun Run.shake(steps: Int, amplitude: Double) {
        // Alternating sign, no single-sample spike, so it reads as steady vibration.
        repeat(steps) { move(1, vertical = if (it % 2 == 0) amplitude else -amplitude) }
    }

    @Test fun steadyRoughRoadIsNeverCalledSmooth() {
        val run = Run()
        run.shake(1_500, 2.6) // 30 s of constant buzz
        assertTrue(RoadCondition.SMOOTH !in run.kinds())
    }

    @Test fun roadTurningRoughAfterSmoothStopsBeingSmooth() {
        val run = Run()
        run.move(1_000) // 20 s smooth
        assertEquals(1, run.kinds().count { it == RoadCondition.SMOOTH })
        run.shake(1_500, 1.8) // 30 s of buzz well above the smooth baseline
        val before = run.kinds().count { it == RoadCondition.SMOOTH }
        run.shake(500, 1.8)
        assertEquals(before, run.kinds().count { it == RoadCondition.SMOOTH })
        // Back on smooth tarmac: a new smooth section is reported.
        run.move(1_000)
        assertEquals(before + 1, run.kinds().count { it == RoadCondition.SMOOTH })
    }
}
