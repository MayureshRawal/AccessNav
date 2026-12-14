package com.mayureshraval.accessnav.nav

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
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

    private var lastSpokenKey: String = ""
    private var lastMilestoneBand: Int = -1
    private var lastSpokenRerouteAt: Long = 0L

    var enabled: Boolean = true
        set(value) {
            field = value
            if (!value) stopSpeaking()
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
                val inEnglish = Locale("en", "IN")
                val res = engine.setLanguage(inEnglish)
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    engine.setLanguage(Locale.ENGLISH)
                }
                engine.setAudioAttributes(navAttributes)
                engine.setSpeechRate(1.03f)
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
        lastSpokenKey = ""
        lastMilestoneBand = -1
        lastSpokenRerouteAt = 0L
        stopSpeaking()
    }

    fun onNavigationStarted(destLabel: String, firstGuidance: RouteNavigator.GuidanceState?) {
        reset()
        if (!enabled) return
        val firstPart = if (firstGuidance != null && !firstGuidance.arrived) {
            val d = formatSpokenDistance(firstGuidance.metersToTurn)
            " In $d, ${cleanInstruction(firstGuidance.instruction)}"
        } else ""
        if (firstGuidance != null) {
            lastSpokenKey = "${firstGuidance.stepIndex}|${firstGuidance.instruction}"
            lastMilestoneBand = distanceBand(firstGuidance.metersToTurn)
        }
        speak("Starting two wheeler navigation to $destLabel.$firstPart")
    }

    fun onGuidanceUpdate(state: RouteNavigator.GuidanceState, destLabel: String) {
        if (!enabled) return
        if (state.arrived) {
            val key = "arrived|$destLabel"
            if (lastSpokenKey != key) {
                lastSpokenKey = key
                speak("You have arrived at $destLabel.")
            }
            return
        }
        if (state.offRoute) {
            val now = System.currentTimeMillis()
            if (now - lastSpokenRerouteAt >= 18_000L) {
                lastSpokenRerouteAt = now
                speak("Rerouting")
            }
            return
        }
        val key = "${state.stepIndex}|${state.instruction}"
        val band = distanceBand(state.metersToTurn)
        if (key != lastSpokenKey) {
            lastSpokenKey = key
            lastMilestoneBand = band
            val inst = cleanInstruction(state.instruction)
            val line = if (state.metersToTurn <= 85.0) {
                inst
            } else {
                "In ${formatSpokenDistance(state.metersToTurn)}, $inst"
            }
            speak(line)
            return
        }
        // Within the same step, give one approach warning (<= 300 m) and one final call (<= 85 m).
        if (band > lastMilestoneBand) {
            lastMilestoneBand = band
            val inst = cleanInstruction(state.instruction)
            when (band) {
                1 -> speak("In ${formatSpokenDistance(state.metersToTurn)}, $inst")
                2 -> speak(inst)
            }
        }
    }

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
        if (!enabled || text.isBlank()) return
        initIfNeeded()
        if (!ready) {
            pendingUtterance = text
            return
        }
        speakNow(text)
    }

    private fun speakNow(text: String) {
        requestDuckFocus()
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nav_${System.nanoTime()}")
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

    companion object {
        /** Bands: 0 (>300m), 1 (86..300m approach), 2 (<=85m final turn call). */
        internal fun distanceBand(meters: Double): Int = when {
            meters <= 85.0 -> 2
            meters <= 300.0 -> 1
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
    }
}
