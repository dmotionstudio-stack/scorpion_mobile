package tech.scorpionai.phone

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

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

    // ---- the voice engine runs in a process of its own (KokoroService, ":voice"): what it does here is only send it messages

    private val pending = LinkedHashMap<Int, (Boolean) -> Unit>() // pieces being said, in order: told whether each was said
    private var nextId = 1
    private val loadDone = ArrayList<(Boolean) -> Unit>()
    private var link: Link? = null

    /** Called (on the main thread) when the voice process ended by itself, which is a crash in the engine: the app goes on without it. */
    var onCrash: (() -> Unit)? = null

    /** How loud the voice is at this moment (0 to 1), while it speaks. */
    var onLevel: ((Float) -> Unit)? = null

    /** One connection to one voice process. What an earlier one still has to say is not listened to. */
    private inner class Link : ServiceConnection {
        private var service: Messenger? = null
        private val queued = ArrayList<Message>()
        private val inbox = Messenger(object : Handler(Looper.getMainLooper()) {
            override fun handleMessage(m: Message) {
                if (link !== this@Link) return
                when (m.what) {
                    VoiceMsg.LOADED -> {
                        ready = m.arg1 == 1
                        val waiting = loadDone.toList()
                        loadDone.clear()
                        if (!ready) close()
                        waiting.forEach { it(ready) }
                    }
                    VoiceMsg.DONE -> pending.remove(m.arg1)?.invoke(true)
                    VoiceMsg.LEVEL -> if (pending.isNotEmpty()) onLevel?.invoke(m.arg1 / 1000f)
                }
            }
        })

        fun post(m: Message) {
            m.replyTo = inbox
            val s = service
            if (s == null) queued.add(m) else send(s, m)
        }

        private fun send(s: Messenger, m: Message) {
            try {
                s.send(m)
            } catch (_: Exception) { /* the process just ended: onServiceDisconnected follows */ }
        }

        fun forgetSpeech() {
            queued.removeAll { it.what == VoiceMsg.SPEAK }
            if (service != null) post(Message.obtain(null, VoiceMsg.STOP))
        }

        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (link !== this) return
            val s = Messenger(binder)
            service = s
            for (m in queued) send(s, m)
            queued.clear()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            if (link === this) lost(true)
        }

        override fun onBindingDied(name: ComponentName?) {
            if (link === this) lost(true)
        }

        override fun onNullBinding(name: ComponentName?) {
            if (link === this) lost(false)
        }
    }

    /** The connection is given up; the voice process ends by itself when nothing is connected to it. */
    private fun close() {
        val old = link ?: return
        link = null
        ready = false
        try {
            context.unbindService(old)
        } catch (_: Exception) { /* not bound */ }
    }

    /** The voice is gone: whoever waits for it is told, so that what was not said yet can be said by the phone's own voice. */
    private fun lost(crashed: Boolean) {
        close()
        val pieces = pending.values.toList()
        pending.clear()
        val waiting = loadDone.toList()
        loadDone.clear()
        waiting.forEach { it(false) }
        pieces.forEach { it(false) }
        if (crashed) onCrash?.invoke()
    }

    /** Gets the model ready (a few seconds, in the voice process); [done] gets whether it worked, on the main thread. */
    fun load(done: (Boolean) -> Unit) {
        if (ready) {
            done(true)
            return
        }
        loadDone.add(done)
        if (link != null) return // it is being loaded already
        val fresh = Link()
        link = fresh
        fresh.post(Message.obtain(null, VoiceMsg.LOAD).apply { data = Bundle().apply { putString("dir", dir.absolutePath) } })
        val started = try {
            context.bindService(Intent(context, KokoroService::class.java), fresh, Context.BIND_AUTO_CREATE)
        } catch (_: Exception) {
            false
        }
        if (!started) lost(false)
    }

    /** Whether it is being got ready now. */
    val loading: Boolean get() = link != null && !ready

    /** Says [text]; [done] runs (on the main thread) with true when it has been heard to the end, or false when the voice broke down before that. */
    fun speak(text: String, done: (Boolean) -> Unit) {
        val l = link
        if (l == null) {
            done(false)
            return
        }
        val id = nextId++
        pending[id] = done
        l.post(Message.obtain(null, VoiceMsg.SPEAK, id, 0).apply {
            data = Bundle().apply {
                putString("text", text)
                putInt("speaker", speakerId)
                putFloat("speed", speed)
            }
        })
    }

    /** Stops speaking at once and forgets what was waiting to be said. */
    fun stop() {
        pending.clear()
        link?.forgetSpeech()
    }

    /** Lets go of the model and ends the voice process (the files stay). */
    fun release() {
        stop()
        close()
        loadDone.clear()
    }

    /** Deletes the downloaded model. */
    fun remove() {
        release()
        Thread { dir.deleteRecursively() }.start()
    }

    companion object {
        private const val MODEL_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-int8-multi-lang-v1_0.tar.bz2"
        const val MODEL_BYTES = 132353410L
        private val WANTED = setOf("model.int8.onnx", "voices.bin", "tokens.txt", "lexicon-us-en.txt", "lexicon-gb-en.txt")
    }
}
