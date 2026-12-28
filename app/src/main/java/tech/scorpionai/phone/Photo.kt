package tech.scorpionai.phone

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import com.llamatik.core.platform.GenStream
import com.llamatik.core.platform.MultimodalBridge
import java.io.ByteArrayOutputStream
import java.io.File

/** A model that can look at photos: two files, the model and its eyes. [open], [middle] and [close] are the marks around what each side says. */
class PhotoModel(val name: String, val note: String, val brain: ModelInfo, val eyes: ModelInfo, val open: String, val middle: String, val close: String) {
    val bytes: Long get() = brain.bytes + eyes.bytes

    /** What is written after the picture (the engine puts that first): the end of its turn, the questions before with their answers, and the question. */
    fun prompt(before: List<Pair<String, String>>, question: String): String =
        close + "\n" + before.joinToString("") { (q, a) -> open + q + close + "\n" + middle + a + close + "\n" } + open + question + close + "\n" + middle
}

private const val HUB = "https://huggingface.co/"

/** From the makers' own pages, both under the Apache 2.0 licence. */
val PHOTO_MODELS = listOf(
    PhotoModel(
        "Quick eyes (SmolVLM2)", "sees what is in a photo and reads large print; for every phone",
        ModelInfo("SmolVLM2 0.5B", "", HUB + "ggml-org/SmolVLM2-500M-Video-Instruct-GGUF/resolve/main/SmolVLM2-500M-Video-Instruct-Q8_0.gguf", 436808704L, "SmolVLM2-500M-Video-Instruct-Q8_0.gguf"),
        ModelInfo("SmolVLM2 0.5B", "", HUB + "ggml-org/SmolVLM2-500M-Video-Instruct-GGUF/resolve/main/mmproj-SmolVLM2-500M-Video-Instruct-Q8_0.gguf", 108785184L, "mmproj-SmolVLM2-500M-Video-Instruct-Q8_0.gguf"),
        "<|im_start|>User: ", "Assistant:", "<end_of_utterance>",
    ),
    PhotoModel(
        "Sharp eyes (Qwen3-VL 2B)", "more exact, reads small print, many languages; slower, for phones with 8 GB or more",
        ModelInfo("Qwen3-VL 2B", "", HUB + "Qwen/Qwen3-VL-2B-Instruct-GGUF/resolve/main/Qwen3VL-2B-Instruct-Q4_K_M.gguf", 1107409952L, "Qwen3VL-2B-Instruct-Q4_K_M.gguf"),
        ModelInfo("Qwen3-VL 2B", "", HUB + "Qwen/Qwen3-VL-2B-Instruct-GGUF/resolve/main/mmproj-Qwen3VL-2B-Instruct-Q8_0.gguf", 445053216L, "mmproj-Qwen3VL-2B-Instruct-Q8_0.gguf"),
        "<|im_start|>user\n", "<|im_start|>assistant\n", "<|im_end|>",
    ),
)

/** Answers questions about a photo, on the phone. It and the chat model are not in the memory at the same time ([Brain.unload]). */
object Photo {
    @Volatile
    private var loaded: String? = null

    @Volatile
    private var stopped = false

    fun ready() {
        stopped = false
    }

    fun stop() {
        stopped = true
        if (loaded != null) try { MultimodalBridge.cancelAnalysis() } catch (_: Throwable) { /* not looking */ }
    }

    fun isLoaded(m: PhotoModel) = loaded == m.brain.file

    /** Slow: from the model's thread, like everything that follows. */
    fun load(m: PhotoModel, store: ModelStore): Boolean {
        if (isLoaded(m)) return true
        release()
        if (!MultimodalBridge.initModel(store.fileFor(m.brain).absolutePath, store.fileFor(m.eyes).absolutePath)) return false
        loaded = m.brain.file
        return true
    }

    fun release() {
        if (loaded == null) return
        loaded = null
        try { MultimodalBridge.release() } catch (_: Throwable) { /* it is gone already */ }
    }

    /** Looks at [jpeg] and answers; [finish] gets null, or a message. */
    fun reply(m: PhotoModel, jpeg: ByteArray, before: List<Pair<String, String>>, question: String, emit: (String) -> Unit, finish: (String?) -> Unit) {
        if (stopped) return finish(null)
        var problem: String? = null
        var asked = false
        try {
            MultimodalBridge.analyzeImageBytesStream(jpeg, m.prompt(before, question), object : GenStream {
                override fun onDelta(text: String) {
                    if (stopped) {
                        if (!asked) {
                            asked = true
                            Thread { stop() }.start()
                        }
                        return
                    }
                    try { emit(text) } catch (_: Throwable) { /* this piece is not shown */ }
                }

                override fun onComplete() {}

                override fun onError(message: String) {
                    problem = message
                }
            })
        } catch (t: Throwable) {
            problem = t.message ?: "The model stopped unexpectedly."
        }
        finish(if (stopped) null else problem)
    }

    private const val SIDE = 1536 // what is kept of a picture, at most

    /** The picture the right way up and not too large, as a JPEG; null when it is no picture. */
    fun open(context: Context, uri: Uri): ByteArray? = try {
        val b = if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val most = maxOf(info.size.width, info.size.height)
                if (most > SIDE) d.setTargetSize((info.size.width.toLong() * SIDE / most).toInt().coerceAtLeast(1), (info.size.height.toLong() * SIDE / most).toInt().coerceAtLeast(1))
            }
        } else {
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, size) }
            val o = BitmapFactory.Options().apply { inSampleSize = 1 }
            while (maxOf(size.outWidth, size.outHeight) / o.inSampleSize > SIDE * 2) o.inSampleSize *= 2
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        }
        b?.let { jpeg(it, SIDE) }
    } catch (_: Throwable) {
        null
    }

    private fun jpeg(b: Bitmap, side: Int): ByteArray {
        val most = maxOf(b.width, b.height)
        val small = if (most <= side) b else Bitmap.createScaledBitmap(b, (b.width.toLong() * side / most).toInt().coerceAtLeast(1), (b.height.toLong() * side / most).toInt().coerceAtLeast(1), true)
        return ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    private val READING = Regex("\\b(?:read|text|written|write|says?|words?|letters?|translate|total|price|cost|paid|amount|number|date|label|sign|receipt|bill|menu|ingredients|page|document|li|ekri|lire|\u00e9crit|texte|leer|texto)\\b", RegexOption.IGNORE_CASE)

    /** The picture as the model gets it: the smaller, the sooner it answers. For a question about something written there is more of it. */
    fun sized(photo: ByteArray, question: String): ByteArray {
        val b = BitmapFactory.decodeByteArray(photo, 0, photo.size) ?: return photo
        return jpeg(b, if (READING.containsMatchIn(question)) 768 else 512)
    }

    /** Where the camera app puts a photo that is taken for a question. */
    fun shotFile(context: Context): File = File(context.cacheDir, "photos").also { it.mkdirs() }.let { File(it, "shot.jpg") }
}
