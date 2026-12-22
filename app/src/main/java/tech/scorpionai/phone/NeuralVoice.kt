package tech.scorpionai.phone

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/** One of the voices of the natural voice model: [id] is its number in the model. Only the accent and the sex are known from its name. */
data class NeuralSpeaker(val id: Int, val name: String, val note: String)

/** The English voices offered: Kokoro's voices are numbered in the order of their names, American women first, then American men, then British. */
val NEURAL_SPEAKERS = listOf(
    NeuralSpeaker(3, "Heart", "American woman"),
    NeuralSpeaker(2, "Bella", "American woman"),
    NeuralSpeaker(6, "Nicole", "American woman"),
    NeuralSpeaker(9, "Sarah", "American woman"),
    NeuralSpeaker(10, "Sky", "American woman"),
    NeuralSpeaker(7, "Nova", "American woman"),
    NeuralSpeaker(16, "Michael", "American man"),
    NeuralSpeaker(11, "Adam", "American man"),
    NeuralSpeaker(21, "Emma", "British woman"),
    NeuralSpeaker(22, "Isabella", "British woman"),
    NeuralSpeaker(26, "George", "British man"),
    NeuralSpeaker(27, "Lewis", "British man"),
)

/** Counts the bytes that pass through, so that the progress of a download that is unpacked as it comes can be shown. */
private class CountingStream(source: InputStream) : FilterInputStream(source) {
    @Volatile
    var count = 0L

    override fun read(): Int {
        val b = super.read()
        if (b >= 0) count++
        return b
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val n = super.read(buffer, offset, length)
        if (n > 0) count += n
        return n
    }
}

/**
 * The natural voice: Kokoro, a neural voice model, run on the phone by sherpa-onnx. It is downloaded once, when asked for (132 MB, unpacked as it
 * comes to about 150 MB), and then needs no internet. Text goes in a piece at a time; the sound is made while the one before is still playing.
 */
class NeuralVoice(private val context: Context) {
    private val dir get() = File(context.filesDir, "neural/kokoro")
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var tts: OfflineTts? = null
    private var track: AudioTrack? = null
    private val written = AtomicLong(0)
    private val waiting = ArrayDeque<Pair<Long, () -> Unit>>() // the frame at which a piece ends, and what to do then (on the main thread)

    @Volatile
    private var epoch = 0

    @Volatile
    var ready = false
        private set

    var speakerId = 3
    var speed = 1.0f

    fun installed(): Boolean = WANTED.all { File(dir, it).exists() }

    /** Copies the voice that comes inside the app to the phone's storage (once). Null when done, or a message. */
    fun extractBundled(): String? {
        if (installed()) return null
        val part = File(context.filesDir, "neural/kokoro.part")
        part.deleteRecursively()
        part.mkdirs()
        return try {
            for (name in WANTED) {
                context.assets.open("neural/kokoro/$name").use { input -> File(part, name).outputStream().use { out -> input.copyTo(out) } }
            }
            dir.deleteRecursively()
            dir.parentFile?.mkdirs()
            if (part.renameTo(dir)) null else "The voice could not be saved."
        } catch (e: Exception) {
            part.deleteRecursively()
            e.message ?: "The voice that comes with the app could not be unpacked."
        }
    }

    /** Whether this app came with the voice inside it. */
    fun bundled(): Boolean = try {
        context.assets.list("neural/kokoro")?.contains("model.int8.onnx") == true
    } catch (_: Exception) {
        false
    }

    /** Downloads the model and unpacks the files that are needed as it comes. Null when done, or a message. */
    fun install(onProgress: (Long, Long) -> Unit, cancelled: () -> Boolean): String? {
        val part = File(context.filesDir, "neural/kokoro.part")
        part.deleteRecursively()
        part.mkdirs()
        try {
            val conn = URL(MODEL_URL).openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 30000
            conn.instanceFollowRedirects = true
            if (conn.responseCode != 200) return "The download server answered ${conn.responseCode}."
            val counted = CountingStream(conn.inputStream)
            var last = 0L
            BZip2CompressorInputStream(counted).use { unpacked ->
                TarArchiveInputStream(unpacked).use { tar ->
                    while (true) {
                        if (cancelled()) {
                            part.deleteRecursively()
                            return "Download stopped."
                        }
                        val entry = tar.nextEntry ?: break
                        val name = entry.name.substringAfterLast('/')
                        if (!entry.isDirectory && name in WANTED) {
                            File(part, name).outputStream().use { out -> tar.copyTo(out) }
                        }
                        val now = System.currentTimeMillis()
                        if (now - last > 300) {
                            last = now
                            onProgress(counted.count, MODEL_BYTES)
                        }
                    }
                }
            }
            if (!WANTED.all { File(part, it).exists() }) {
                part.deleteRecursively()
                return "The voice download was incomplete. Try again."
            }
            dir.deleteRecursively()
            dir.parentFile?.mkdirs()
            if (!part.renameTo(dir)) return "The voice could not be saved."
            onProgress(MODEL_BYTES, MODEL_BYTES)
            return null
        } catch (e: Exception) {
            part.deleteRecursively()
            return e.message ?: "The voice download failed."
        }
    }

    /** Gets the model ready (a few seconds, off the main thread); [done] gets whether it worked, on the main thread. */
    fun load(done: (Boolean) -> Unit) {
        if (ready) {
            done(true)
            return
        }
        Thread {
            val ok = try {
                if (tts == null) {
                    val d = dir.absolutePath
                    val kokoro = OfflineTtsKokoroModelConfig(
                        model = "$d/model.int8.onnx",
                        voices = "$d/voices.bin",
                        tokens = "$d/tokens.txt",
                        lexicon = "$d/lexicon-us-en.txt,$d/lexicon-gb-en.txt",
                        lang = "eng",
                    )
                    tts = OfflineTts(null, OfflineTtsConfig(model = OfflineTtsModelConfig(kokoro = kokoro, numThreads = 3, debug = false, provider = "cpu")))
                }
                true
            } catch (_: Throwable) {
                tts = null
                false
            }
            ready = ok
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
    fun speak(text: String, done: () -> Unit) {
        val mine = epoch
        val voiceId = speakerId
        val pace = speed
        inFlight++
        worker.execute {
            val t = tts
            if (t == null || mine != epoch) {
                handler.post { inFlight-- }
                return@execute
            }
            // A note kept on the phone while the voice engine works: if the app closes inside the engine (a crash no code can catch), the note is
            // still there at the next start and the natural voice is switched off by itself (see MainActivity), so it cannot close the app again.
            val flag = context.getSharedPreferences("scorpion", Context.MODE_PRIVATE)
            flag.edit().putBoolean("neural_busy", true).commit()
            try {
                ensureTrack(t.sampleRate())
                t.generateWithCallback(text, voiceId, pace) { samples ->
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
            flag.edit().putBoolean("neural_busy", false).apply()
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
            val head = (synchronized(this@NeuralVoice) { track })?.playbackHeadPosition?.toLong() ?: Long.MAX_VALUE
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
        ready = false
        worker.execute {
            tts?.free()
            tts = null
        }
    }

    /** Deletes the downloaded model. */
    fun remove() {
        release()
        worker.execute { dir.deleteRecursively() }
    }

    companion object {
        private const val MODEL_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-int8-multi-lang-v1_0.tar.bz2"
        const val MODEL_BYTES = 132353410L
        private val WANTED = setOf("model.int8.onnx", "voices.bin", "tokens.txt", "lexicon-us-en.txt", "lexicon-gb-en.txt")
    }
}
