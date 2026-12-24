package tech.scorpionai.phone

import android.app.Service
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
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import kotlin.math.sqrt

/** What the app and the voice process say to each other (see [NeuralVoice] for the app's side). */
object VoiceMsg {
    const val LOAD = 1 // data "dir": the folder of the model files
    const val SPEAK = 2 // arg1 the piece's number, data "text", "speaker", "speed"
    const val STOP = 3
    const val RELEASE = 4
    const val LEVEL = 10 // arg1 how loud it is right now, 0 to 1000 (while it speaks)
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
        CrashLog.install(this, "voice")
        engine = VoiceEngine { level -> reply(VoiceMsg.LEVEL, (level * 1000).toInt()) }
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onDestroy() {
        engine.release() // gives the model's memory back; the empty process is ended by the phone when it wants to
        super.onDestroy()
    }
}

/**
 * What the engine calls with each part of the sound as it is made; 1 to go on, 0 to stop.
 *
 * This has to be a class of its own, never a lambda: the engine's native code looks for a method "invoke" that takes a FloatArray and gives an
 * Integer. Kotlin 2 makes no such method for a lambda, so the lookup failed and the app was closed, at the first word of every spoken answer.
 */
private class SoundCallback(private val use: (FloatArray) -> Boolean) : (FloatArray) -> Int {
    // (Nothing may be thrown back into the native code either.)
    override fun invoke(samples: FloatArray): Int = try {
        if (use(samples)) 1 else 0
    } catch (_: Throwable) {
        0
    }
}

/**
 * The voice engine itself, in the voice process. One thread makes the sound and another plays it, so the next sentence is made while this one is
 * heard. [onLevel] gets how loud it is at this moment (0 to 1), about twenty-five times a second while it speaks.
 */
class VoiceEngine(private val onLevel: (Float) -> Unit) {
    private val handler = Handler(Looper.getMainLooper())
    private val maker = Executors.newSingleThreadExecutor()
    private var tts: OfflineTts? = null
    private var dir = ""
    private var american: Pronouncer? = null
    private var british: Pronouncer? = null

    /** A part of the sound, or (with no samples) the end of a piece. */
    private class Part(val epoch: Int, val samples: FloatArray?, val done: (() -> Unit)?)

    private val parts = LinkedBlockingQueue<Part>()

    @Volatile
    private var epoch = 0

    @Volatile
    private var closed = false

    init {
        Thread({ play() }, "voice-player").start()
    }

    /** Gets the model ready (a few seconds, off the main thread); [done] gets whether it worked, on the main thread. */
    fun load(folder: String, done: (Boolean) -> Unit) {
        maker.execute {
            val ok = try {
                if (tts == null) {
                    dir = folder
                    val kokoro = OfflineTtsKokoroModelConfig(
                        model = "$dir/model.int8.onnx",
                        voices = "$dir/voices.bin",
                        tokens = "$dir/tokens.txt",
                        lexicon = "$dir/lexicon-us-en.txt",
                        lang = "eng",
                    )
                    val t = OfflineTts(null, OfflineTtsConfig(model = OfflineTtsModelConfig(kokoro = kokoro, numThreads = 3, debug = false, provider = "cpu")))
                    american = Pronouncer(File(dir, "lexicon-us-en.txt"), false)
                    tts = t
                }
                true
            } catch (_: Throwable) {
                tts = null
                false
            }
            handler.post { done(ok) }
        }
    }

    /** The list of sounds that goes with the speaker: Kokoro's voices from number 20 are British. */
    private fun pronouncer(speakerId: Int): Pronouncer? {
        if (speakerId < 20) return american
        return british ?: try {
            Pronouncer(File(dir, "lexicon-gb-en.txt"), true).also { british = it }
        } catch (_: Exception) {
            american
        }
    }

    /** Says [text]; [done] runs (on the main thread) when it has been heard to the end. */
    fun speak(text: String, speakerId: Int, pace: Float, done: () -> Unit) {
        val mine = epoch
        maker.execute {
            val t = tts
            val p = pronouncer(speakerId)
            if (t != null && p != null && mine == epoch) {
                try {
                    val use = SoundCallback { samples ->
                        if (mine == epoch) parts.put(Part(mine, samples, null))
                        mine == epoch
                    }
                    for (sounds in p.sounds(SpeechText.forNatural(text))) {
                        if (mine != epoch) break
                        val config = GenerationConfig(sid = speakerId, speed = pace, phonemeCodepoints = arrayOf(IntArray(sounds.length) { sounds[it].code }))
                        t.generateWithConfigAndCallback("", config, use)
                    }
                    // A short breath after each piece.
                    if (mine == epoch) parts.put(Part(mine, FloatArray(t.sampleRate() / 8), null))
                } catch (_: Throwable) { /* this piece is skipped */ }
            }
            parts.put(Part(mine, null, done))
        }
    }

    // ---- playing (all on one thread: nothing else ever touches the track, so it can never be let go of while it is being written to)

    private var track: AudioTrack? = null
    private var written = 0L // frames given to the track since it was opened
    private val loudness = ArrayList<Float>() // of each [HOP] frames written
    private val ends = ArrayDeque<Pair<Long, () -> Unit>>() // the frame at which a piece ends, and what to do then
    private var playing = -1 // the epoch of what the track holds
    private var lastHead = -1L
    private var headMovedAt = 0L

    private fun play() {
        while (!closed) {
            try {
                if (track != null && playing != epoch) closeTrack() // it was told to stop
                // With nothing to play there is nothing to do either: wait for the next part. While something plays, look at it now and then.
                val part = if (track == null) parts.take() else parts.poll(if (ends.isEmpty()) 40 else 20, java.util.concurrent.TimeUnit.MILLISECONDS)
                if (part != null && part.epoch == epoch) {
                    if (part.samples != null) {
                        write(part.samples, part.epoch)
                    } else {
                        val done = part.done
                        if (done != null) if (track == null) handler.post(done) else ends.addLast(written to done)
                        // A track only starts (or starts again) once its buffer is full: without this, a short last word was never heard.
                        if (parts.isEmpty()) track?.let { write(FloatArray(it.bufferSizeInFrames), part.epoch, silent = true) }
                    }
                }
                watch()
            } catch (_: InterruptedException) {
                break
            } catch (_: Throwable) {
                val waiting = ends.toList()
                closeTrack()
                waiting.forEach { handler.post(it.second) }
            }
        }
        closeTrack()
    }

    private fun open(): AudioTrack {
        track?.let { return it }
        val rate = tts?.sampleRate() ?: 24000
        val minimum = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            // A fifth of a second: what is made ahead waits in [parts], not in here, so speech starts and stops at once.
            .setBufferSizeInBytes(maxOf(minimum, rate * 4 / 5))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        t.play()
        written = 0
        lastHead = -1
        loudness.clear()
        track = t
        playing = epoch
        return t
    }

    /** Writes sound without ever waiting inside the audio system: it gives up as soon as [mine] is no longer the current speech. */
    private fun write(samples: FloatArray, mine: Int, silent: Boolean = false) {
        if (mine != epoch) return
        val t = open()
        if (!silent) measure(samples)
        var offset = 0
        var stuckSince = 0L
        while (offset < samples.size && mine == epoch && !closed) {
            val n = t.write(samples, offset, samples.size - offset, AudioTrack.WRITE_NON_BLOCKING)
            if (n < 0) throw IllegalStateException("the sound system answered $n")
            if (n == 0) {
                val now = System.nanoTime() / 1_000_000
                if (stuckSince == 0L) stuckSince = now
                if (now - stuckSince > 3000) throw IllegalStateException("the sound system does not play")
                watch()
                Thread.sleep(8)
            } else {
                stuckSince = 0
                offset += n
                written += n
            }
        }
    }

    private fun measure(samples: FloatArray) {
        while (loudness.size.toLong() * HOP < written) loudness.add(0f)
        var i = 0
        while (i < samples.size) {
            val end = minOf(i + HOP, samples.size)
            var sum = 0f
            for (k in i until end) sum += samples[k] * samples[k]
            loudness.add((sqrt(sum / (end - i)) * 6f).coerceIn(0f, 1f)) // speech is about 0.1 on average
            i = end
        }
    }

    private var lastLevelAt = 0L

    /** Tells how loud the sound being heard is, and which pieces have been heard to the end. */
    private fun watch() {
        val t = track ?: return
        val now = System.nanoTime() / 1_000_000
        val head = t.playbackHeadPosition.toLong() and 0xFFFFFFFFL
        if (head != lastHead) {
            lastHead = head
            headMovedAt = now
        }
        // (A track that does not move for three seconds, though there is sound to play, is not waited for: the conversation goes on.)
        val stuck = now - headMovedAt > 3000
        while (ends.isNotEmpty() && (head >= ends.first().first || stuck)) handler.post(ends.removeFirst().second)
        if (now - lastLevelAt >= 40) {
            lastLevelAt = now
            onLevel(loudness.getOrElse((head / HOP).toInt()) { 0f })
        }
        // Quiet for a while: the phone's sound system is let go of.
        if (ends.isEmpty() && parts.isEmpty() && head >= written - t.bufferSizeInFrames && now - headMovedAt > 1500) closeTrack()
    }

    private fun closeTrack() {
        try {
            track?.pause()
            track?.flush()
            track?.release()
        } catch (_: Exception) { /* already closed */ }
        if (track != null) onLevel(0f)
        track = null
        ends.clear()
        loudness.clear()
        written = 0
    }

    /** Stops speaking at once and forgets what was waiting to be said. */
    fun stop() {
        epoch++
        parts.clear()
        parts.put(Part(-1, null, null)) // wakes the player, so it is quiet now and not at the next word
    }

    /** Lets go of the model (the files stay). */
    fun release() {
        stop()
        closed = true
        maker.execute {
            tts?.free()
            tts = null
        }
        maker.shutdown()
    }

    private companion object {
        const val HOP = 600 // frames: a fortieth of a second
    }
}
