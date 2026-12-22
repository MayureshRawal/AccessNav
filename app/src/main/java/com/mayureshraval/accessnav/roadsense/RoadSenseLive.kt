package com.mayureshraval.accessnav.roadsense

/** Observed on the main thread. The sensor updates this even while the Ride screen is hidden. */
object RoadSenseLive {
    enum class Status(val label: String) {
        OFF("Starts with a recorded ride"),
        NO_SENSOR("Motion sensor unavailable"),
        GPS("Waiting for accurate GPS"),
        STOPPED("Paused at low speed"),
        MONITORING("Monitoring road surface"),
    }

    data class Point(val elapsedMs: Long, val reading: RoadConditionDetector.Reading)
    data class State(
        val status: Status = Status.OFF,
        val counts: Map<RoadCondition, Int> = emptyMap(),
        val points: List<Point> = emptyList(),
        val latest: RoadConditionDetector.Reading? = null,
    )

    private val listeners = LinkedHashSet<(State) -> Unit>()
    var state = State()
        private set

    fun addListener(listener: (State) -> Unit) {
        listeners += listener
        listener(state)
    }

    fun removeListener(listener: (State) -> Unit) {
        listeners -= listener
    }

    internal fun begin(previous: List<Jerk>, available: Boolean) {
        publish(State(
            status = if (available) Status.GPS else Status.NO_SENSOR,
            counts = previous.groupingBy { it.condition }.eachCount(),
        ))
    }

    internal fun status(status: Status) {
        if (state.status != status) publish(state.copy(status = status, latest = null))
    }

    internal fun update(elapsedMs: Long, result: RoadConditionDetector.Result) {
        val counts = state.counts.toMutableMap()
        for (event in result.events) counts[event.condition] = (counts[event.condition] ?: 0) + 1
        val reading = result.visual
        val points = if (reading == null) state.points else
            (state.points + Point(elapsedMs, reading)).filter { elapsedMs - it.elapsedMs <= 40_000 }.takeLast(80)
        publish(state.copy(counts = counts, points = points, latest = reading ?: state.latest))
    }

    private fun publish(value: State) {
        state = value
        listeners.toList().forEach { it(value) }
    }
}
