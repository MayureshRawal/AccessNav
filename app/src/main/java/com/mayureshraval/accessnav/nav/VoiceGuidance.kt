package com.mayureshraval.accessnav.nav

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Spoken English turn-by-turn guidance via Android [TextToSpeech].
 * Requests [AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK] so music in your
 * earphones/helmet dips while an instruction is spoken and resumes afterwards.
 */
class VoiceGuidance(context: Context) {

    private val appCtx = context.applicationContext
    private val audioMgr = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pendingUtterance: String? = null
    private var focusReq: AudioFocusRequest? = null
    /** Locale last handed to the TTS engine, so a changed setting is applied once, live. */
    private var appliedLocale: String? = null

    private val planner = VoicePlanner()

    var speechVolume: Int = VOLUME_HIGH
        set(value) { field = value.coerceIn(VOLUME_LOW, VOLUME_HIGH) }
    var speechRate: Float = 1.03f
        set(value) {
            val clamped = value.coerceIn(0.75f, 2.5f)
            if (clamped == field) return
            field = clamped
            if (ready) tts?.setSpeechRate(field)
        }
    var speechLocale: String = VOICE_EN_IN
        set(value) {
            val next = value.takeIf { it in SUPPORTED_VOICES } ?: VOICE_EN_IN
            if (next == field && appliedLocale == next) return
            field = next
            if (ready) {
                appliedLocale = next
                val result = tts?.setLanguage(localeFor(field))
                if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.setLanguage(Locale.ENGLISH)
                }
            }
        }

    /** Google-Maps-style 3-mode voice guidance: [MODE_MUTE], [MODE_ALERTS_ONLY], [MODE_ALL_TURNS]. */
    var mode: Int
        get() = planner.mode
        set(value) {
            val clamped = value.coerceIn(MODE_MUTE, MODE_CONCISE)
            planner.mode = clamped
            if (clamped == MODE_MUTE) stopSpeaking()
        }

    var enabled: Boolean
        get() = mode != MODE_MUTE
        set(value) {
            mode = if (value) {
                if (mode == MODE_MUTE) MODE_ALL_TURNS else mode
            } else {
                MODE_MUTE
            }
        }

    /** Cycles through All Turns -> Alerts Only -> Mute -> All Turns and returns the new mode. */
    fun cycleMode(): Int {
        mode = when (mode) {
            MODE_ALL_TURNS -> MODE_CONCISE
            MODE_CONCISE -> MODE_ALERTS_ONLY
            MODE_ALERTS_ONLY -> MODE_MUTE
            else -> MODE_ALL_TURNS
        }
        return mode
    }

    private val navAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    fun initIfNeeded() {
        if (tts != null) return
        tts = TextToSpeech(appCtx) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val engine = tts ?: return@TextToSpeech
                val inEnglish = localeFor(speechLocale)
                appliedLocale = speechLocale
                val res = engine.setLanguage(inEnglish)
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    engine.setLanguage(Locale.ENGLISH)
                }
                engine.setAudioAttributes(navAttributes)
                engine.setSpeechRate(speechRate)
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) { abandonFocus() }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) { abandonFocus() }
                    override fun onError(utteranceId: String?, errorCode: Int) { abandonFocus() }
                })
                ready = true
                pendingUtterance?.let {
                    pendingUtterance = null
                    speakNow(it)
                }
            }
        }
    }

    fun reset() {
        planner.reset()
        stopSpeaking()
    }

    fun onNavigationStarted(
        destLabel: String, firstGuidance: RouteNavigator.GuidanceState?, flyoverNotice: String? = null,
        flyoverIsNextTurn: Boolean = false,
    ) {
        stopSpeaking()
        val start = planner.onNavigationStarted(destLabel, firstGuidance, suppressTurn = flyoverNotice != null && flyoverIsNextTurn)
        speak(listOfNotNull(start, flyoverNotice).joinToString(". "))
    }

    fun onGuidanceUpdate(
        state: RouteNavigator.GuidanceState, destLabel: String, flyoverNotice: String? = null,
        flyoverIsNextTurn: Boolean = false, nowMs: Long = System.currentTimeMillis(), practice: Boolean = false,
    ) {
        val turn = planner.onGuidanceUpdate(state, destLabel, nowMs, practice)
        val spoken = listOfNotNull(turn.takeUnless { !practice && flyoverNotice != null && flyoverIsNextTurn },
            flyoverNotice.takeUnless { practice && turn != null })
            .joinToString(". ")
        if (spoken.isNotEmpty()) speak(spoken)
    }

    internal fun pauseAudio() = stopSpeaking()

    /** Speaks a one-off warning (e.g. bikes not allowed ahead). Silent in mute mode, like all prompts. */
    fun announce(text: String) = speak(text)

    fun shutdown() {
        stopSpeaking()
        tts?.shutdown()
        tts = null
        ready = false
    }

    private fun stopSpeaking() {
        pendingUtterance = null
        tts?.stop()
        abandonFocus()
    }

    private fun speak(text: String) {
        if (mode == MODE_MUTE || text.isBlank()) return
        initIfNeeded()
        if (!ready) {
            pendingUtterance = text
            return
        }
        speakNow(text)
    }

    /** Optional listener invoked whenever a prompt is actually spoken (used by Ride Replay). */
    var onPromptSpoken: ((String) -> Unit)? = null

    private fun speakNow(text: String) {
        onPromptSpoken?.invoke(text)
        requestDuckFocus()
        val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volumeMultiplier(speechVolume)) }
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, "nav_${System.nanoTime()}")
    }

    private fun requestDuckFocus() {
        val am = audioMgr ?: return
        val req = focusReq ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(navAttributes)
            .setOnAudioFocusChangeListener {}
            .build()
            .also { focusReq = it }
        runCatching { am.requestAudioFocus(req) }
    }

    private fun abandonFocus() {
        val am = audioMgr ?: return
        val req = focusReq ?: return
        runCatching { am.abandonAudioFocusRequest(req) }
    }

    /** Pure-JVM speech planner for all 3 voice modes so unit tests can verify prompts without Android TTS. */
    internal class VoicePlanner(initialMode: Int = MODE_ALL_TURNS) {
        var mode: Int = initialMode.coerceIn(MODE_MUTE, MODE_CONCISE)
            set(value) {
                field = value.coerceIn(MODE_MUTE, MODE_CONCISE)
            }

        private var lastStep = -1
        private var arrivalSpoken = false
        private var lastMilestoneBand: Int = -1
        private data class Approach(val band: Int, val at: Long, val metres: Double)
        private var lastApproach: Approach? = null
        private var lastSpokenRerouteAt: Long = 0L

        fun reset() {
            lastStep = -1
            arrivalSpoken = false
            lastMilestoneBand = -1
            lastApproach = null
            lastSpokenRerouteAt = 0L
        }

        fun onNavigationStarted(destLabel: String, firstGuidance: RouteNavigator.GuidanceState?, suppressTurn: Boolean = false): String? {
            reset()
            if (mode == MODE_MUTE) return null
            if (mode != MODE_ALL_TURNS) return null
            val firstPart = if (firstGuidance != null && !firstGuidance.arrived && !firstGuidance.offRoute &&
                distanceBand(firstGuidance.metersToTurn) > 0
            ) {
                turnPrompt(firstGuidance, distanceBand(firstGuidance.metersToTurn), System.currentTimeMillis())?.let { " $it" }.orEmpty()
            } else ""
            return "Starting two wheeler navigation to $destLabel." + if (suppressTurn) "" else firstPart
        }

        private fun turnPrompt(state: RouteNavigator.GuidanceState, band: Int, nowMs: Long, practice: Boolean = false): String? {
            if (state.stepIndex < lastStep) return null
            if (state.stepIndex != lastStep) {
                lastStep = state.stepIndex
                lastMilestoneBand = 0
                lastApproach = null
            }
            if (practice) {
                val atFinal = state.metersToTurn.isFinite() && state.metersToTurn <= PRACTICE_FINAL_TURN_METERS
                if (atFinal) {
                    if (lastMilestoneBand >= FINAL_TURN_BAND) return null
                    lastMilestoneBand = FINAL_TURN_BAND
                    val lane = laneAdvice(state.voiceInstruction, state.voiceManeuver)
                    val roundabout = ROUNDABOUT_WORD.containsMatchIn(state.voiceInstruction)
                    if (lane != null) return if (lastApproach == null) lane.prompt else "${lane.side} now"
                    return if (roundabout || mode == MODE_CONCISE) conciseInstruction(state.voiceInstruction)
                        else cleanInstruction(state.voiceInstruction)
                }
                if (lastApproach != null || band <= 0) return null
                lastMilestoneBand = band
                lastApproach = Approach(band, nowMs, state.metersToTurn)
                val lane = laneAdvice(state.voiceInstruction, state.voiceManeuver)
                val roundabout = ROUNDABOUT_WORD.containsMatchIn(state.voiceInstruction)
                if (lane != null) {
                    return if (lane.target != null) "${lane.prompt} in ${formatSpokenDistance(state.metersToTurn)}"
                        else "In ${formatSpokenDistance(state.metersToTurn)}, ${lane.prompt}"
                }
                val instruction = if (roundabout || mode == MODE_CONCISE) conciseInstruction(state.voiceInstruction)
                    else cleanInstruction(state.voiceInstruction)
                return "In ${formatSpokenDistance(state.metersToTurn)}, $instruction"
            }
            val previousBand = lastMilestoneBand
            if (band <= previousBand) return null
            lastMilestoneBand = band
            val final = band == FINAL_TURN_BAND
            // A jump past a window consumes it. Never announce the missed distance later.
            if (!final && (state.metersToTurn < approachMeters[band - 1] - 25 ||
                    lastApproach?.let { nowMs - it.at < 3_000L } == true)
            ) return null
            if (mode == MODE_ALERTS_ONLY && !final) return null
            val lane = laneAdvice(state.voiceInstruction, state.voiceManeuver)
            val roundabout = ROUNDABOUT_WORD.containsMatchIn(state.voiceInstruction)
            if (roundabout && lastApproach != null) return null
            if (lane != null) {
                if (final) return if (lastApproach == null) lane.prompt else "${lane.side} now"
                if (lastApproach != null && lane.target != null) return null
                lastApproach = Approach(band, nowMs, state.metersToTurn)
                return if (lane.target != null) "${lane.prompt} in ${formatSpokenDistance(state.metersToTurn)}"
                    else "In ${formatSpokenDistance(state.metersToTurn)}, ${lane.prompt}"
            }
            if (mode == MODE_CONCISE && final && lastApproach?.band == FINAL_TURN_BAND - 1) return null
            val instruction = if (roundabout || mode == MODE_CONCISE) conciseInstruction(state.voiceInstruction)
                else cleanInstruction(state.voiceInstruction)
            if (!final) lastApproach = Approach(band, nowMs, state.metersToTurn)
            return if (final) instruction else "In ${formatSpokenDistance(state.metersToTurn)}, $instruction"
        }

        fun onGuidanceUpdate(
            state: RouteNavigator.GuidanceState,
            destLabel: String,
            nowMs: Long = System.currentTimeMillis(),
            practice: Boolean = false,
        ): String? {
            if (mode == MODE_MUTE) return null
            if (state.arrived) {
                if (!arrivalSpoken) {
                    arrivalSpoken = true
                    return if (mode == MODE_CONCISE) "Arrived." else "You have arrived at $destLabel."
                }
                return null
            }
            if (state.offRoute) {
                if (lastSpokenRerouteAt == 0L || nowMs - lastSpokenRerouteAt >= REROUTE_COOLDOWN_MS) {
                    lastSpokenRerouteAt = nowMs
                    return if (mode == MODE_CONCISE) "Route changed." else "Rerouting"
                }
                return null
            }
            return turnPrompt(state, distanceBand(state.metersToTurn), nowMs, practice)
        }
    }

    companion object {
        const val MODE_MUTE = 0
        const val MODE_ALERTS_ONLY = 1
        const val MODE_ALL_TURNS = 2
        const val MODE_CONCISE = 3
        const val VOLUME_LOW = 0
        const val VOLUME_MEDIUM = 1
        const val VOLUME_HIGH = 2
        const val VOICE_EN_IN = "en-IN"
        const val VOICE_EN_GB = "en-GB"
        const val VOICE_EN_US = "en-US"
        val SUPPORTED_VOICES = setOf(VOICE_EN_IN, VOICE_EN_GB, VOICE_EN_US)

        internal fun volumeMultiplier(level: Int): Float = when (level.coerceIn(VOLUME_LOW, VOLUME_HIGH)) {
            VOLUME_LOW -> 0.55f
            VOLUME_MEDIUM -> 0.8f
            else -> 1.0f
        }
        internal fun localeFor(key: String): Locale = when (key) {
            VOICE_EN_GB -> Locale.UK
            VOICE_EN_US -> Locale.US
            else -> Locale("en", "IN")
        }

        private const val REROUTE_COOLDOWN_MS = 18_000L

        fun modeLabel(mode: Int): String = when (mode) {
            MODE_MUTE -> "Mute"
            MODE_ALERTS_ONLY -> "Alerts"
            MODE_CONCISE -> "Concise"
            else -> "All"
        }

        private const val FINAL_TURN_BAND = 4
        private const val PRACTICE_FINAL_TURN_METERS = 55.0
        private val approachMeters = doubleArrayOf(300.0, 200.0, 100.0)

        /** Advance reminders at 300, 200 and 100 metres, followed by the turn itself. */
        internal fun distanceBand(meters: Double): Int = when {
            !meters.isFinite() -> 0
            meters <= 25.0 -> FINAL_TURN_BAND
            else -> approachMeters.indexOfLast { meters <= it } + 1
        }

        private val keepSide = Regex("""\b(?:keep|bear|stay)\s+(left|right)\b""", RegexOption.IGNORE_CASE)

        internal fun keepDirection(instruction: String): String? =
            keepSide.find(instruction)?.groupValues?.get(1)?.lowercase(Locale.ROOT)?.let { "Keep $it" }

        internal data class LaneAdvice(val side: String, val target: String?) {
            val prompt get() = target?.let { "$side to take the $it" } ?: side
        }

        private val directionalLane = Regex("""\b(?:use|take) the (left|right)(?:-hand)? (?:lane|ramp|exit)\b""", RegexOption.IGNORE_CASE)
        private val elevatedTarget = Regex("""\b(?:fly[ -]?over|overpass|viaduct)\b""", RegexOption.IGNORE_CASE)
        private val incidentalTarget = Regex("""\b(?:under|beneath|below|past|towards?)\b|\bpass by\b""", RegexOption.IGNORE_CASE)
        private val frontageRoad = Regex("""\b(?:service|frontage) (?:road|rd)\b""", RegexOption.IGNORE_CASE)
        private val rampTarget = Regex("""\b(?:ramp|slip road|exit ramp)\b""", RegexOption.IGNORE_CASE)

        internal fun laneAdvice(instruction: String, maneuver: String): LaneAdvice? {
            if (ROUNDABOUT_WORD.containsMatchIn(instruction)) return null
            val kind = maneuver.uppercase(Locale.ROOT).replace('-', '_')
            val explicit = directionalLane.find(instruction)?.groupValues?.get(1)?.lowercase(Locale.ROOT)
            val side = keepDirection(instruction) ?: explicit?.let { "Keep $it" } ?: when (kind) {
                "FORK_LEFT", "RAMP_LEFT", "KEEP_LEFT" -> "Keep left"
                "FORK_RIGHT", "RAMP_RIGHT", "KEEP_RIGHT" -> "Keep right"
                else -> return null
            }
            val flyover = elevatedTarget.find(instruction)
            val target = when {
                flyover != null && !frontageRoad.containsMatchIn(instruction) &&
                    !incidentalTarget.containsMatchIn(instruction.substring(0, flyover.range.first)) -> "flyover"
                rampTarget.containsMatchIn(instruction) || kind.startsWith("RAMP_") -> "ramp"
                else -> null
            }
            return LaneAdvice(side, target)
        }

        internal fun formatSpokenDistance(meters: Double): String {
            if (meters < 1000.0) {
                val rounded = ((meters + 5.0) / 10.0).toInt().coerceAtLeast(1) * 10
                return "$rounded meters"
            }
            val km = meters / 1000.0
            return if (km >= 10.0) "${km.toInt()} kilometers"
            else String.format(Locale.US, "%.1f kilometers", km)
        }

        internal fun cleanInstruction(raw: String): String =
            raw.replace(Regex("""\s+"""), " ")
                .replace(" Rd", " Road")
                .replace(" St", " Street")
                .trim()

        private val SPOKEN_ORDINALS = listOf("first", "second", "third", "fourth", "fifth", "sixth")
        // Maps often names the circle instead ("At Hiranandani Cir, take the 1st exit").
        private val ROUNDABOUT_WORD = Regex(
            """(?i)\b(roundabout|rotary|circle|cir)\b|\b(?:\d+(?:st|nd|rd|th)|first|second|third|fourth|fifth|sixth)\s+exit\b""",
        )
        private val CONCISE_MANEUVER = Regex(
            """(?i)\b(turn (?:sharp |slight )?(?:left|right)|keep (?:left|right)|make a u-turn|u-turn|merge|continue straight)""",
        )
        private val ROAD_TAIL = Regex("""(?i:\s+(?:onto|into|toward|towards|via|pass by)\b.*)|\s+on\s+(?=[A-Z0-9]).*""")

        /**
         * The shortest spoken form of an instruction: the maneuver only, with no
         * road names, place names or "pass by" clutter. Roundabouts become
         * "Take the second exit".
         */
        internal fun conciseInstruction(raw: String): String {
            val clean = raw.replace(Regex("""\([^)]*\)"""), " ")
                .replace(Regex("""(?i)\brestricted usage road\b"""), " ")
                .replace(Regex("""\s+"""), " ").trim()
            if (ROUNDABOUT_WORD.containsMatchIn(clean)) {
                val n = NavText.roundaboutExitNumber(clean)
                return when {
                    n == null -> "Enter the roundabout"
                    n in 1..SPOKEN_ORDINALS.size -> "Take the ${SPOKEN_ORDINALS[n - 1]} exit"
                    else -> "Take exit $n"
                }
            }
            CONCISE_MANEUVER.find(clean)?.value?.trim()?.let { return it }
            val short = clean.replace(ROAD_TAIL, "").trim().ifBlank { clean }
            return short.split(' ').take(6).joinToString(" ")
        }
    }
}
