package tech.scorpionai.phone

import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/** What the app and the voice process say to each other (see [NeuralVoice] for the app's side). */
object VoiceMsg {
    const val LOAD = 1 // data "dir": the folder of the model files
    const val SPEAK = 2 // arg1 the piece's number, data "text", "speaker", "speed"
    const val STOP = 3
    const val RELEASE = 4
    const val LOADED = 11 // arg1 1 when the model is ready
    const val DONE = 12 // arg1 the piece's number: it has been heard to the end
}

/**
 * The natural voice engine (Kokoro, run by sherpa-onnx), in a process of its own (":voice" in the manifest). Its native code can fail in
 * ways no code can catch; in a process of its own that only ends the voice, and the app goes on with the phone's own voice.
 */
class KokoroService : Service() {
    private lateinit var engine: VoiceEngine
    private var client: Messenger? = null

    private val messenger = Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(m: Message) {
            m.replyTo?.let { client = it }
            when (m.what) {
                VoiceMsg.LOAD -> engine.load(m.data.getString("dir") ?: "") { ok -> reply(VoiceMsg.LOADED, if (ok) 1 else 0) }
                VoiceMsg.SPEAK -> {
                    val id = m.arg1
                    engine.speak(m.data.getString("text") ?: "", m.data.getInt("speaker", 3), m.data.getFloat("speed", 1f)) { reply(VoiceMsg.DONE, id) }
                }
                VoiceMsg.STOP -> engine.stop()
                VoiceMsg.RELEASE -> engine.release()
            }
        }
    })

    private fun reply(what: Int, arg: Int) {
        try {
            client?.send(Message.obtain(null, what, arg, 0))
        } catch (_: Exception) { /* the app is gone */ }
    }

    override fun onCreate() {
        super.onCreate()
        engine = VoiceEngine(this)
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onDestroy() {
        engine.release()
        // This process holds only the voice: it ends with it, so its memory (about 200 MB) is given back at once.
        Process.killProcess(Process.myPid())
    }
}

/** The voice engine itself: makes the sound of a piece of text and plays it, in the voice process. */
class VoiceEngine(private val context: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var tts: OfflineTts? = null
    private var track: AudioTrack? = null
    private val written = AtomicLong(0)
    private val waiting = ArrayDeque<Pair<Long, () -> Unit>>() // the frame at which a piece ends, and what to do then (on the main thread)

    @Volatile
    private var epoch = 0

    /** Gets the model ready (a few seconds, off the main thread); [done] gets whether it worked, on the main thread. */
    fun load(dir: String, done: (Boolean) -> Unit) {
        Thread {
            val ok = try {
                if (tts == null) {
                    val kokoro = OfflineTtsKokoroModelConfig(
                        model = "$dir/model.int8.onnx",
                        voices = "$dir/voices.bin",
                        tokens = "$dir/tokens.txt",
                        lexicon = "$dir/lexicon-us-en.txt,$dir/lexicon-gb-en.txt",
                        lang = "eng",
                    )
                    tts = OfflineTts(null, OfflineTtsConfig(model = OfflineTtsModelConfig(kokoro = kokoro, numThreads = 3, debug = false, provider = "cpu")))
                }
                true
            } catch (_: Throwable) {
                tts = null
                false
            }
            handler.post { done(ok) }
        }.start()
    }

    @Synchronized
    private fun ensureTrack(rate: Int): AudioTrack {
        track?.let { return it }
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setSampleRate(rate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val minimum = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        // Room for several seconds of sound: the next piece can be made while this one plays.
        val t = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(minimum, rate * 4 * 6))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        t.play()
        written.set(0)
        track = t
        return t
    }

    /** Writes sound without ever waiting inside the audio system (a wait there, with the track stopped from another thread, could crash): it gives up when [mine] is no longer the current speech. */
    private fun write(samples: FloatArray, mine: Int) {
        var offset = 0
        while (offset < samples.size && mine == epoch) {
            val t = synchronized(this) { track } ?: return
            val n = try {
                t.write(samples, offset, samples.size - offset, AudioTrack.WRITE_NON_BLOCKING)
            } catch (_: Exception) {
                return
            }
            if (n < 0) return
            if (n == 0) {
                try {
                    Thread.sleep(8)
                } catch (_: InterruptedException) {
                    return
                }
            } else {
                offset += n
                written.addAndGet(n.toLong())
            }
        }
    }

    private var inFlight = 0 // pieces given to speak() whose sound is not all written yet (main thread)

    /** Says [text]; [done] runs (on the main thread) when it has been heard to the end. */
    fun speak(text: String, speakerId: Int, pace: Float, done: () -> Unit) {
        val mine = epoch
        inFlight++
        worker.execute {
            val t = tts
            if (t == null || mine != epoch) {
                handler.post { inFlight-- }
                return@execute
            }
            try {
                ensureTrack(t.sampleRate())
                t.generateWithCallback(text, speakerId, pace) { samples ->
                    if (mine != epoch) {
                        0
                    } else {
                        write(samples, mine)
                        if (mine == epoch) 1 else 0
                    }
                }
                // A short breath after each piece.
                if (mine == epoch) write(FloatArray(t.sampleRate() / 8), mine)
            } catch (_: Throwable) { /* this piece is skipped */ }
            val end = written.get()
            handler.post {
                inFlight--
                if (mine == epoch) {
                    waiting.addLast(end to done)
                    poll()
                }
            }
        }
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            val head = (synchronized(this@VoiceEngine) { track })?.playbackHeadPosition?.toLong() ?: Long.MAX_VALUE
            while (waiting.isNotEmpty() && head >= waiting.first().first) waiting.removeFirst().second()
            if (waiting.isNotEmpty()) handler.postDelayed(this, 40) else handler.postDelayed({ releaseIfIdle() }, 4000)
        }
    }

    private fun poll() {
        handler.removeCallbacks(pollRunnable)
        handler.post(pollRunnable)
    }

    private fun releaseIfIdle() {
        // The track is let go of on the worker thread, after any sound being written: never while it is being written to.
        if (waiting.isEmpty() && inFlight == 0) worker.execute { closeTrack() }
    }

    @Synchronized
    private fun closeTrack() {
        try {
            track?.stop()
            track?.release()
        } catch (_: Exception) { /* already closed */ }
        track = null
        written.set(0)
    }

    /** Stops speaking at once and forgets what was waiting to be said. */
    fun stop() {
        epoch++
        waiting.clear()
        handler.removeCallbacks(pollRunnable)
        synchronized(this) {
            try {
                track?.pause()
                track?.flush()
            } catch (_: Exception) { /* nothing was playing */ }
        }
        worker.execute { closeTrack() }
    }

    /** Lets go of the model (the files stay). */
    fun release() {
        stop()
        worker.execute {
            tts?.free()
            tts = null
        }
    }
}
