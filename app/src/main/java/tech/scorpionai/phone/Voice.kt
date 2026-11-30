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

/** Speaking and listening with the phone's own voice services (offline when the phone has its offline speech pack). */
class Voice(
    private val activity: Activity,
    private val onPartial: (String) -> Unit,
    private val onHeard: (String) -> Unit,
    private val onListening: (Boolean) -> Unit,
    private val onLevel: (Float) -> Unit,
    private val onProblem: (String) -> Unit,
) {
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var recognizer: SpeechRecognizer? = null

    // Speaking while the answer is still being written: pieces (sentences) are queued as they are ready, and [whenIdle] runs once the
    // stream is closed and everything queued has been said.
    private var rate = 1f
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
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}

                    override fun onDone(utteranceId: String?) {
                        activity.runOnUiThread { pieceEnded() }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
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

    /** Starts a spoken answer; pieces are added with [enqueue] and the answer is ended with [closeStream]. */
    fun startStream(idle: () -> Unit) {
        tts?.stop()
        pending = 0
        streamClosed = false
        whenIdle = idle
    }

    fun enqueue(text: String) {
        val t = tts
        // Marks of formatting are not read out.
        val words = text.replace(Regex("[*_#`>|~]"), " ").replace(Regex("\\s+"), " ").trim().take(3500)
        if (t == null || !ttsReady || words.isEmpty()) return
        pending++
        t.speak(words, TextToSpeech.QUEUE_ADD, null, "scorpion-${counter++}")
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
        tts?.stop()
        pending = 0
        streamClosed = true
        whenIdle = null
    }

    private val handler = Handler(Looper.getMainLooper())
    private var retries = 0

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
        val r = onDeviceRecognizer(activity) ?: SpeechRecognizer.createSpeechRecognizer(activity)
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
                if ((error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT) && retries < 4) {
                    retries++
                    recognizer?.destroy()
                    recognizer = null
                    handler.postDelayed({ startRecognition() }, 700)
                    return
                }
                onListening(false)
                if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) onProblem("Listening failed (code $error).")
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
        tts?.shutdown()
        recognizer?.destroy()
    }
}
