package com.mayureshraval.accessnav.ui

import com.mayureshraval.accessnav.roadsense.RoadCondition
import com.mayureshraval.accessnav.trips.RideHistoryAnalysis

internal fun rideObservationPriority(observation: RideHistoryAnalysis.Observation): Int = when (observation.event.condition) {
    RoadCondition.POTHOLE, RoadCondition.SPEED_BUMP -> 5
    RoadCondition.BRAKING -> 4
    RoadCondition.JERK -> if (observation.event.peak >= 7) 3 else 2
    RoadCondition.ROUGH -> 2
    RoadCondition.SMOOTH -> 1
}
