package tech.scorpionai.phone

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

/** True when the phone can turn speech into text without sending the sound anywhere (Android 13 and later, with the offline speech pack). */
fun onDeviceSpeechAvailable(context: Context): Boolean =
    Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

/** A recognizer that works on the phone itself, or null when the phone has none. */
fun onDeviceRecognizer(context: Context): SpeechRecognizer? =
    if (onDeviceSpeechAvailable(context)) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else null

/**
 * Always listening: it keeps the phone's own speech recognition running and waits for "Hey Scorpion" or "Scorpion". Only the phone's
 * on-device recognizer is used, so nothing is sent away. What was said after the wake word, if anything, is handed to [onWake].
 * It listens while the app is open (the app keeps the screen on for it).
 */
class WakeWord(
    private val activity: Activity,
    private val onWake: (String) -> Unit,
    private val onProblem: (String) -> Unit,
    private val onHeardText: (String) -> Unit = {},
) {
    private val handler = Handler(Looper.getMainLooper())
    private val audio = activity.getSystemService(AudioManager::class.java)
    private val prefs = activity.getSharedPreferences("scorpion", Context.MODE_PRIVATE)
    private var recognizer: SpeechRecognizer? = null
    private var running = false
    private var muted = false


    /** "scorpion" the way a speech recognizer may write it: scorpion, scorpian, skorpion, scorpio, "score pion" ... */
    private fun isScorpion(word: String): Boolean {
        val w = word.lowercase().filter { it.isLetter() }
        if (w.length < 4) return false
        return w.startsWith("scorp") || w.startsWith("skorp") || distance(w, "scorpion") <= 2
    }

    /** How many letters have to change to turn [a] into [b]. */
    private fun distance(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val row = IntArray(b.length + 1)
            row[0] = i
            for (j in 1..b.length) {
                row[j] = minOf(previous[j] + 1, row[j - 1] + 1, previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            previous = row
        }
        return previous[b.length]
    }

    /** What was said after the wake word in [text] (nothing, or a question), or null when the wake word was not said. */
    private fun afterWakeWord(text: String): String? {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        for (i in words.indices) {
            if (isScorpion(words[i])) return words.drop(i + 1).joinToString(" ")
            if (i + 1 < words.size && distance((words[i] + words[i + 1]).lowercase().filter { it.isLetter() }, "scorpion") <= 2) return words.drop(i + 2).joinToString(" ")
        }
        return null
    }
    private val streams = intArrayOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_SYSTEM, AudioManager.STREAM_NOTIFICATION)

    val active: Boolean get() = running

    init {
        // If the app was closed while the beep was silenced, give the sound back.
        if (prefs.getBoolean("wake_muted", false)) {
            setMuted(false)
            prefs.edit().putBoolean("wake_muted", false).apply()
        }
    }

    fun start() {
        if (running) return
        if (!onDeviceSpeechAvailable(activity)) {
            onProblem("Always listening needs the phone's on-device speech recognition: install the offline speech pack for your language in the phone's settings.")
            return
        }
        running = true
        begin()
    }

    fun stop() {
        running = false
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        recognizer = null
        silence(false)
    }

    private fun begin() {
        if (!running) return
        recognizer?.destroy()
        val r = onDeviceRecognizer(activity)
        if (r == null) {
            running = false
            onProblem("The phone's speech recognition is not available.")
            return
        }
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partialResults: Bundle?) {}

            override fun onError(error: Int) {
                when (error) {
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        stop()
                        onProblem("Always listening needs the microphone: allow it for Scorpion in the phone's settings.")
                    }
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_CLIENT -> again(1500)
                    else -> again(200) // nothing was said, or nothing was understood: listen again
                }
            }

            override fun onResults(results: Bundle?) {
                // The recognizer gives several guesses of what was said: any of them may hold the wake word.
                val guesses = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                var rest: String? = null
                for (guess in guesses) {
                    rest = afterWakeWord(guess)
                    if (rest != null) break
                }
                if (rest == null) {
                    val first = guesses.firstOrNull().orEmpty()
                    if (first.isNotBlank()) onHeardText(first) // so that it can be seen what the phone heard
                    again(150)
                } else {
                    stop() // the app listens for the question itself now
                    onWake(rest.trim())
                }
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        silence(true)
        r.startListening(intent)
    }

    private fun again(delayMs: Long) {
        if (!running) return
        handler.postDelayed({ begin() }, delayMs)
    }

    /** The recognizer beeps each time it starts: silence the sounds while it listens, and give them back when it stops. */
    private fun silence(on: Boolean) {
        if (on == muted) return
        muted = on
        prefs.edit().putBoolean("wake_muted", on).apply()
        setMuted(on)
    }

    private fun setMuted(on: Boolean) {
        for (s in streams) {
            try {
                audio?.adjustStreamVolume(s, if (on) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE, 0)
            } catch (_: SecurityException) { /* this phone does not let an app change that stream */ }
        }
    }
}
