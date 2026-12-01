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

    /** Runs [block] once the phone's voice is ready (at once if it already is). */
    fun afterReady(block: () -> Unit) {
        if (ttsReady) block() else whenReady.add(block)
    }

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
                        if (utteranceId?.startsWith("scorpion-gap") == true) return // a pause between two pieces
                        activity.runOnUiThread { pieceEnded() }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (utteranceId?.startsWith("scorpion-gap") == true) return
                        activity.runOnUiThread { pieceEnded() }
                    }
                })
                val waiting = whenReady.toList()
                whenReady.clear()
                for (block in waiting) block()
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

    /**
     * Makes written text read like speech: no marks of formatting or pictures, links and short forms said in words, a spaced dash or a bracket as a
     * small pause.
     */
    private fun humanize(raw: String): String {
        var s = raw
        s = s.replace(Regex("https?://\\S+"), "a link")
        s = s.replace(Regex("[\\p{So}\\p{Cn}\\u200d\\ufe0f]"), " ")
        s = s.replace(Regex("[*_#`>|~^]"), " ")
        s = s.replace("e.g.", "for example").replace("i.e.", "that is").replace("vs.", "versus").replace("etc.", "and so on")
        s = s.replace("&", " and ").replace("%", " percent")
        s = s.replace(Regex("\\(([^)]{0,60})\\)"), ", $1,")
        s = s.replace(Regex("\\s[-\\u2013\\u2014]\\s"), ", ")
        s = s.replace(Regex("\\s+"), " ").replace(" ,", ",").replace(",,", ",").trim()
        return s
    }

    /** The natural (neural) voice, when it is downloaded and switched on: it speaks in place of the phone's voice. */
    var neural: NeuralVoice? = null

    private fun neuralOn(): NeuralVoice? = neural?.takeIf { it.ready }

    /** Starts a spoken answer; pieces are added with [enqueue] and the answer is ended with [closeStream]. */
    fun startStream(idle: () -> Unit) {
        neural?.stop()
        tts?.stop()
        pending = 0
        streamClosed = false
        whenIdle = idle
    }

    fun enqueue(text: String) {
        val words0 = humanize(text).take(3500)
        val n = neuralOn()
        if (n != null) {
            if (words0.isEmpty()) return
            pending++
            n.speak(words0) { pieceEnded() }
            return
        }
        val t = tts
        val words = words0
        if (t == null || !ttsReady || words.isEmpty()) return
        pending++
        t.speak(words, TextToSpeech.QUEUE_ADD, null, "scorpion-${counter++}")
        // A short breath after each piece, longer after a full stop: speech that runs sentences together sounds like a machine.
        val gap = if (words.endsWith(".") || words.endsWith("!") || words.endsWith("?")) 260L else 140L
        t.playSilentUtterance(gap, TextToSpeech.QUEUE_ADD, "scorpion-gap-${counter++}")
    }

    fun closeStream() {
        streamClosed = true
        maybeIdle()
    }

    private fun pieceEnded() {
        if (pending > 0) pending--
        maybeIdle()
    }

    private fun maybeIdle() {
        if (streamClosed && pending <= 0) {
            val cb = whenIdle
            whenIdle = null
            cb?.invoke()
        }
    }

    fun stopSpeaking() {
        neural?.stop()
        tts?.stop()
        pending = 0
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
        // The phone's own recognizer when it has one (the sound stays on the phone); otherwise its usual service.
        val device = if (standardOnly) null else onDeviceRecognizer(activity)
        usingOnDevice = device != null
        val r = device ?: SpeechRecognizer.createSpeechRecognizer(activity)
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {
                onLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f)) // the voice level moves the orb
            }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onError(error: Int) {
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
                val s = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!s.isNullOrBlank()) onPartial(s)
            }

            override fun onResults(results: Bundle?) {
                onListening(false)
                val s = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!s.isNullOrBlank()) onHeard(s)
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

    fun stopListening() {
        handler.removeCallbacksAndMessages(null)
        recognizer?.stopListening()
        onListening(false)
    }

    fun close() {
        neural?.release()
        tts?.shutdown()
        recognizer?.destroy()
    }
}
