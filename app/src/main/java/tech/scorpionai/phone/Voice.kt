package tech.scorpionai.phone

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** A voice installed on the phone: [name] is what the engine calls it, [label] is what the person reads. */
data class VoiceChoice(val name: String, val label: String, val quality: Int)

/** Speaking and listening with the phone's own voice services (offline when the phone has its offline speech pack). */
class Voice(
    private val activity: Activity,
    private val onPartial: (String) -> Unit,
    private val onHeard: (String) -> Unit,
    private val onListening: (Boolean) -> Unit,
    private val onLevel: (Float) -> Unit,
    private val onProblem: (String) -> Unit,
    private val onSilence: () -> Unit = {},
    private val onSpeechLevel: (Float) -> Unit = {}, // how loud its own voice is (0 to 1), while it speaks
) {
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var recognizer: SpeechRecognizer? = null

    // Speaking while the answer is still being written: pieces (sentences) are queued as they are ready, and [whenIdle] runs once the
    // stream is closed and everything queued has been said.
    private var rate = 1f
    private var pitch = 1f
    private var chosen: String? = null // the name of the voice picked, or null: the best one installed
    private var pending = 0
    private var streamClosed = true
    private var counter = 0
    private var whenIdle: (() -> Unit)? = null
    private val whenReady = ArrayList<() -> Unit>()

    /** Runs [block] once there is a voice to speak with (at once if there already is). */
    fun afterReady(block: () -> Unit) {
        if (canSpeak) block() else whenReady.add(block)
    }

    /** Whether what the phone's voice reports is about the answer being said now. */
    private fun current(utteranceId: String?) = utteranceId?.startsWith("scorpion-$stream-") == true

    init {
        tts = TextToSpeech(activity) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.language = Locale.getDefault()
                tts?.setSpeechRate(rate)
                tts?.setPitch(pitch)
                applyVoice()
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}

                    override fun onDone(utteranceId: String?) {
                        activity.runOnUiThread { if (current(utteranceId)) pieceEnded() } // (not for a pause, or an answer that was stopped)
                    }

                    // The phone's voice does not say how loud it is, but it does say when each word starts: a beat for each.
                    override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                        activity.runOnUiThread { if (current(utteranceId)) onSpeechLevel((0.55f + (end - start) * 0.05f).coerceAtMost(1f)) }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        activity.runOnUiThread { if (current(utteranceId)) pieceEnded() }
                    }
                })
                voiceReady()
            }
        }
    }

    /** How fast it talks (1 is normal). */
    fun setRate(r: Float) {
        rate = r
        tts?.setSpeechRate(r)
    }

    /** How high it talks (1 is natural). */
    fun setPitch(p: Float) {
        pitch = p
        tts?.setPitch(p)
    }

    private fun qualityWord(q: Int): String = when {
        q >= android.speech.tts.Voice.QUALITY_VERY_HIGH -> "very high"
        q >= android.speech.tts.Voice.QUALITY_HIGH -> "high"
        q >= android.speech.tts.Voice.QUALITY_NORMAL -> "normal"
        else -> "basic"
    }

    /** The voices installed for the phone's language that work without the internet, the most natural first. */
    private fun usableVoices(): List<android.speech.tts.Voice> {
        val t = tts ?: return emptyList()
        val language = Locale.getDefault().language
        return try {
            (t.voices ?: emptySet())
                .filter { it.locale.language == language && !it.isNetworkConnectionRequired && !it.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
                .sortedWith(compareByDescending<android.speech.tts.Voice> { it.quality }.thenBy { it.latency }.thenBy { it.name })
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** What the person can pick from (see [useVoice]). */
    fun choices(): List<VoiceChoice> = usableVoices().map {
        VoiceChoice(it.name, qualityWord(it.quality) + " quality, " + it.locale.displayName, it.quality)
    }

    /** Uses the voice with this name, or the best installed one for null. */
    fun useVoice(name: String?) {
        chosen = name
        applyVoice()
    }

    private fun applyVoice() {
        if (!ttsReady) return
        val all = usableVoices()
        val v = (if (chosen == null) all.firstOrNull() else all.firstOrNull { it.name == chosen } ?: all.firstOrNull()) ?: return
        try {
            tts?.voice = v
        } catch (_: Exception) { /* the voice stays as it was */ }
    }

    /** Says a short sentence in the voice as it is set now. */
    fun sample() {
        afterReady {
            startStream({})
            enqueue("Hello. This is how I sound. I can read your answers aloud, as they are written.")
            closeStream()
        }
    }

    /** The natural (neural) voice, when it is downloaded and switched on: it speaks in place of the phone's voice. */
    var neural: NeuralVoice? = null
        set(value) {
            field = value
            value?.onLevel = { level -> onSpeechLevel(level) }
        }

    /** Whether anything can be said now: by the natural voice or by the phone's. */
    val canSpeak: Boolean get() = ttsReady || neural?.ready == true

    // An answer is said by one voice at a time, in order. The natural voice speaks English only, so an answer in another language goes to the phone's
    // voice; and when the natural voice breaks down in the middle, the phone's voice says the rest. What cannot be said yet waits in [held].
    private class Piece(val text: String, val natural: Boolean)

    private val held = ArrayDeque<Piece>()
    private var naturalNow = false // which voice the pieces being said are with
    private var stream = 0 // counts the answers: what an earlier one still reports is not listened to
    private val soFar = StringBuilder() // the answer up to here, to tell its language by
    private var spokenLanguage: String? = null // what the phone's voice is set to, when that is not its usual language

    /** Starts a spoken answer; pieces are added with [enqueue] and the answer is ended with [closeStream]. */
    fun startStream(idle: () -> Unit) {
        quiet()
        streamClosed = false
        whenIdle = idle
    }

    private fun quiet() {
        stream++
        neural?.stop()
        tts?.stop()
        held.clear()
        soFar.clear()
        pending = 0
        onSpeechLevel(0f)
    }

    fun enqueue(text: String) {
        val words = SpeechText.humanize(text).take(3500)
        if (words.none { it.isLetterOrDigit() }) return
        if (soFar.length < 600) soFar.append(words).append(' ')
        val language = SpeechText.language(soFar.toString())
        held.addLast(Piece(words, neural?.ready == true && (language == null || language == "en")))
        next(language)
    }

    private fun next(language: String? = SpeechText.language(soFar.toString())) {
        while (held.isNotEmpty()) {
            val piece = held.first()
            val natural = piece.natural && neural?.ready == true
            if (pending > 0 && natural != naturalNow) return // the other voice finishes first
            held.removeFirst()
            naturalNow = natural
            if (natural) sayNatural(piece) else sayPhone(piece.text, language)
        }
    }

    private fun sayNatural(piece: Piece) {
        val mine = stream
        pending++
        neural?.speak(piece.text) { said ->
            if (mine == stream) {
                // Not said, because the voice broke down: it goes back in line for the phone's voice (they are told in order, so they stay in order).
                if (!said) held.add(held.indexOfFirst { it.natural }.let { if (it < 0) held.size else it }, Piece(piece.text, false))
                pieceEnded()
            }
        }
    }

    private fun sayPhone(words: String, language: String?) {
        val t = tts
        if (t == null || !ttsReady) return
        speakLanguage(t, language)
        pending++
        if (t.speak(words, TextToSpeech.QUEUE_ADD, null, "scorpion-$stream-${counter++}") != TextToSpeech.SUCCESS) {
            pending--
            return
        }
        // A short breath after each piece, longer after a full stop: speech that runs sentences together sounds like a machine.
        val gap = if (words.endsWith(".") || words.endsWith("!") || words.endsWith("?")) 260L else 140L
        t.playSilentUtterance(gap, TextToSpeech.QUEUE_ADD, "scorpion-gap-${counter++}")
    }

    /** Sets the phone's voice to the language of the answer, when it has that one; Haitian Creole is read by the French voice when there is no other. */
    private fun speakLanguage(t: TextToSpeech, language: String?) {
        val wanted = language?.takeIf { it != Locale.getDefault().language && it != "other" }
        if (wanted == spokenLanguage) return
        spokenLanguage = wanted
        if (wanted == null) {
            t.language = Locale.getDefault()
            applyVoice()
            return
        }
        for (l in if (wanted == "ht") listOf("ht", "fr") else listOf(wanted)) {
            try {
                if (t.setLanguage(Locale.forLanguageTag(l)) >= TextToSpeech.LANG_AVAILABLE) return
            } catch (_: Exception) { /* try the next one */ }
        }
        t.language = Locale.getDefault()
        applyVoice()
    }

    /** A voice (the phone's or the natural one) has just become ready: whoever waited for one can speak now. */
    fun voiceReady() {
        val waiting = whenReady.toList()
        whenReady.clear()
        for (block in waiting) block()
    }

    fun closeStream() {
        streamClosed = true
        maybeIdle()
    }

    private fun pieceEnded() {
        if (pending > 0) pending--
        next()
        maybeIdle()
    }

    private fun maybeIdle() {
        if (streamClosed && pending <= 0 && held.isEmpty()) {
            onSpeechLevel(0f)
            val cb = whenIdle
            whenIdle = null
            cb?.invoke()
        }
    }

    fun stopSpeaking() {
        quiet()
        streamClosed = true
        whenIdle = null
    }

    private val handler = Handler(Looper.getMainLooper())
    private var retries = 0
    private var standardOnly = false // after the phone's on-device recognizer has failed, the phone's usual speech service is used instead
    private var usingOnDevice = false

    fun listen() {
        retries = 0
        startRecognition()
    }

    private fun startRecognition() {
        if (!SpeechRecognizer.isRecognitionAvailable(activity) && !onDeviceSpeechAvailable(activity)) {
            onProblem("This phone has no speech recognition service. Install or enable one in the phone's settings.")
            return
        }
        recognizer?.destroy()
        val mine = ++session
        // The phone's own recognizer when it has one (the sound stays on the phone); otherwise its usual service.
        val device = if (standardOnly) null else onDeviceRecognizer(activity)
        usingOnDevice = device != null
        val r = device ?: SpeechRecognizer.createSpeechRecognizer(activity)
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {
                if (mine == session) onLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f)) // the voice level moves the orb
            }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onError(error: Int) {
                if (mine != session) return
                // "Busy" (8) and "client" (5) come when a recognizer was only just let go of (the wake word listener, for one): wait a
                // moment and try again, instead of reporting it.
                // 11 (the speech service was disconnected: it restarted or crashed), 12 and 13 (the language is not there), 14 and 15 (it cannot
                // check): try again, and after a failed attempt with the on-device recognizer use the phone's usual speech service instead.
                val serviceProblem = error == 11 || error == 12 || error == 13 || error == 14 || error == 15
                if ((error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT || serviceProblem) && retries < 4) {
                    retries++
                    if (serviceProblem && usingOnDevice && (retries >= 2 || error != 11)) standardOnly = true
                    recognizer?.destroy()
                    recognizer = null
                    handler.postDelayed({ startRecognition() }, 700)
                    return
                }
                onListening(false)
                if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) onSilence() else onProblem("Listening failed (code $error).")
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (mine != session) return
                val s = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!s.isNullOrBlank()) onPartial(s)
            }

            override fun onResults(results: Bundle?) {
                if (mine != session) return
                onListening(false)
                val s = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!s.isNullOrBlank()) onHeard(s) else onSilence()
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        onListening(true)
        r.startListening(intent)
    }

    private var session = 0 // counts the times it listened: what an earlier one still reports is not listened to

    /** Stops listening and takes what was said until now. */
    fun stopListening() {
        handler.removeCallbacksAndMessages(null)
        recognizer?.stopListening()
        onListening(false)
    }

    /** Stops listening and forgets what was said: the microphone is let go of at once. */
    fun cancelListening() {
        session++
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        recognizer = null
        onListening(false)
    }

    fun close() {
        neural?.release()
        tts?.shutdown()
        recognizer?.destroy()
    }
}
