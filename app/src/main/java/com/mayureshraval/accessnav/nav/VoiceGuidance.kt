package com.mayureshraval.accessnav.nav

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.LocaleSpan
import android.icu.text.Transliterator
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
    var preferNaturalVoice: Boolean = true
        set(value) {
            field = value
            if (ready) configureVoice(tts, localeFor(speechLocale))
        }
    var hindiPlaceNames: Boolean = true

    private val planner = VoicePlanner()

    var speechVolume: Int = VOLUME_HIGH
        set(value) { field = value.coerceIn(VOLUME_LOW, VOLUME_HIGH) }
    var speechLocale: String = VOICE_EN_IN
        set(value) {
            val next = value.takeIf { it in SUPPORTED_VOICES } ?: VOICE_EN_IN
            if (next == field && appliedLocale == next) return
            field = next
            if (ready) {
                appliedLocale = next
                configureVoice(tts, localeFor(field))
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
                configureVoice(engine, inEnglish)
                engine.setAudioAttributes(navAttributes)
                engine.setSpeechRate(0.96f)
                engine.setPitch(1.0f)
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

    fun onNavigationStarted(destLabel: String, firstGuidance: RouteNavigator.GuidanceState?) {
        stopSpeaking()
        planner.onNavigationStarted(destLabel, firstGuidance)?.let { speak(it) }
    }

    fun onGuidanceUpdate(state: RouteNavigator.GuidanceState, destLabel: String) {
        planner.onGuidanceUpdate(state, destLabel, System.currentTimeMillis())?.let { speak(it) }
    }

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

    private fun speakNow(text: String) {
        requestDuckFocus()
        val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volumeMultiplier(speechVolume)) }
        tts?.speak(speechText(text), TextToSpeech.QUEUE_FLUSH, params, "nav_${System.nanoTime()}")
    }

    /** Prefer the engine's highest-quality matching voice (often its natural/network voice). */
    private fun configureVoice(engine: TextToSpeech?, locale: Locale) {
        if (engine == null) return
        val status = engine.setLanguage(locale)
        if (status == TextToSpeech.LANG_MISSING_DATA || status == TextToSpeech.LANG_NOT_SUPPORTED) {
            engine.setLanguage(Locale("en", "IN"))
            return
        }
        if (!preferNaturalVoice) return
        val best = engine.voices.orEmpty()
            .filter { it.locale.language == locale.language && (it.locale.country == locale.country || it.locale.country.isBlank()) }
            .maxWithOrNull(compareBy<android.speech.tts.Voice> { it.quality }.thenBy { if (it.isNetworkConnectionRequired) 1 else 0 })
        if (best != null && best.locale.toLanguageTag().isNotBlank()) runCatching { engine.voice = best }
    }

    /**
     * Keep maneuver words in Indian English, but pronounce Indian place names
     * with the Hindi voice. Maps commonly supplies Latin spellings, so known
     * Maharashtra names use a curated pronunciation map and other names use
     * Android ICU's Latin-to-Devanagari transliterator as a best-effort fallback.
     */
    private fun speechText(raw: String): CharSequence {
        if (!hindiPlaceNames) return raw
        val result = SpannableStringBuilder(raw)
        val pattern = Regex("(?i)\\b(towards?|onto|into|near|at)\\s+([A-Za-z][A-Za-z .'-]{1,38}?)(?=\\s+(?:road|rd|street|st|highway|hwy|avenue|ave|circle|station|nagar|chowk)\\b|[,.;]|$)")
        val transliterator = runCatching { Transliterator.getInstance("Latin-Devanagari") }.getOrNull()
        for (match in pattern.findAll(raw).toList().asReversed()) {
            val original = match.groupValues[2].trim()
            val hindi = hindiPlaceName(original) ?: runCatching { transliterator?.transliterate(original) }.getOrNull()
            if (!hindi.isNullOrBlank() && hindi.any { it.code in 0x0900..0x097F }) {
                val start = match.groups[2]!!.range.first
                val end = match.groups[2]!!.range.last + 1
                result.replace(start, end, hindi)
                result.setSpan(LocaleSpan(Locale("hi", "IN")), start, start + hindi.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        // Names already supplied in Devanagari should also be spoken as Hindi.
        val devanagari = Regex("[\\u0900-\\u097F]+(?:[ \\u0900-\\u097F]+)*")
        for (m in devanagari.findAll(result)) result.setSpan(LocaleSpan(Locale("hi", "IN")), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return result
    }

    internal fun hindiPlaceName(name: String): String? = HINDI_PLACE_NAMES[name.trim().lowercase(Locale.ROOT)]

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

        private var lastSpokenKey: String = ""
        private var lastMilestoneBand: Int = -1
        private var lastSpokenRerouteAt: Long = 0L

        private fun instructionWithFollowing(state: RouteNavigator.GuidanceState): String {
            val current = cleanInstruction(state.instruction)
            val next = state.nextInstruction?.takeIf { it.isNotBlank() } ?: return current
            if (!state.instruction.contains("roundabout", ignoreCase = true)) return current
            val gap = ((state.nextMetersToTurn ?: state.metersToTurn) - state.metersToTurn).coerceAtLeast(0.0)
            return "$current. Then ${cleanInstruction(next)} after ${formatSpokenDistance(gap)}"
        }

        fun reset() {
            lastSpokenKey = ""
            lastMilestoneBand = -1
            lastSpokenRerouteAt = 0L
        }

        fun onNavigationStarted(destLabel: String, firstGuidance: RouteNavigator.GuidanceState?): String? {
            reset()
            if (mode == MODE_MUTE) return null
            if (mode == MODE_ALERTS_ONLY || mode == MODE_CONCISE) {
                if (firstGuidance != null && !firstGuidance.arrived) {
                    lastSpokenKey = "${firstGuidance.stepIndex}|${firstGuidance.instruction}"
                    lastMilestoneBand = if (mode == MODE_CONCISE) 0 else minOf(distanceBand(firstGuidance.metersToTurn), 1)
                }
                return null
            }
            val firstPart = if (firstGuidance != null && !firstGuidance.arrived) {
                val band = distanceBand(firstGuidance.metersToTurn)
                lastSpokenKey = "${firstGuidance.stepIndex}|${firstGuidance.instruction}"
                lastMilestoneBand = band
                val inst = instructionWithFollowing(firstGuidance)
                if (band == 2) " $inst" else " In ${formatSpokenDistance(firstGuidance.metersToTurn)}, $inst"
            } else {
                ""
            }
            return "Starting two wheeler navigation to $destLabel.$firstPart"
        }

        fun onGuidanceUpdate(
            state: RouteNavigator.GuidanceState,
            destLabel: String,
            nowMs: Long = System.currentTimeMillis(),
        ): String? {
            if (mode == MODE_MUTE) return null
            if (state.arrived) {
                val key = "arrived|$destLabel"
                if (lastSpokenKey != key) {
                    lastSpokenKey = key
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
            val key = "${state.stepIndex}|${state.instruction}"
            val band = distanceBand(state.metersToTurn)
            val fullInst = instructionWithFollowing(state)
            val conciseInst = conciseInstruction(state.instruction)
            if (key != lastSpokenKey) {
                lastSpokenKey = key
                lastMilestoneBand = band
                return when (mode) {
                    MODE_ALERTS_ONLY -> if (band == 2) fullInst else null
                    MODE_CONCISE -> when (band) { 1 -> "In ${formatSpokenDistance(state.metersToTurn)}, $conciseInst"; 2 -> conciseInst; else -> null }
                    MODE_ALL_TURNS -> if (band == 2) fullInst else "In ${formatSpokenDistance(state.metersToTurn)}, $fullInst"
                    else -> null
                }
            }
            if (band > lastMilestoneBand) {
                lastMilestoneBand = band
                return when (mode) {
                    MODE_ALERTS_ONLY -> if (band == 2) fullInst else null
                    MODE_CONCISE -> if (band == 1) "In ${formatSpokenDistance(state.metersToTurn)}, $conciseInst" else null
                    MODE_ALL_TURNS -> when (band) {
                        1 -> "In ${formatSpokenDistance(state.metersToTurn)}, $fullInst"
                        2 -> fullInst
                        else -> null
                    }
                    else -> null
                }
            }
            return null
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
        private val HINDI_PLACE_NAMES = mapOf(
            "thane" to "ठाणे", "waghbil" to "वाघबिल", "ghodbunder" to "घोडबंदर",
            "lonavala" to "लोणावळा", "kalyan" to "कल्याण", "dombivli" to "डोंबिवली",
            "bhiwandi" to "भिवंडी", "murbad" to "मुरबाड", "vashi" to "वाशी",
            "panvel" to "पनवेल", "karjat" to "कर्जत", "mulund" to "मुलुंड",
            "navi mumbai" to "नवी मुंबई", "hiranandani" to "हिरानंदानी", "kasheli" to "कशेली",
            "manpada" to "मानपाडा", "shilphata" to "शिळफाटा", "palasdhari" to "पालसधरी",
        )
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

        /** Bands: 0 (>100m), 1 (26..100m advance warning), 2 (<=25m immediate turn call). */
        internal fun distanceBand(meters: Double): Int = when {
            meters <= 25.0 -> 2
            meters <= 100.0 -> 1
            else -> 0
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
