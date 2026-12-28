package tech.scorpionai.phone

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class ModelInfo(
    val name: String,
    val note: String,
    val url: String,
    val bytes: Long,
    val file: String,
    /** True for "abliterated" or "uncensored" models: the refusals they were trained with have been removed. */
    val uncensored: Boolean = false,
    /** True for the model that comes inside the app (it is copied out on the first start; no internet needed). */
    val bundled: Boolean = false,
) {
    /** The 9 billion parameter models: 5 GB and more, which a phone's processor runs slowly. */
    val large: Boolean get() = bytes >= 4_500_000_000L

    /** Under 1.5 GB: the quickest, with the simplest answers. */
    val light: Boolean get() = bytes < 1_500_000_000L

    /** The kind of model: Qwen, DeepSeek, Gemma or Llama (read from the name). */
    val family: String
        get() = when {
            name.contains("DeepSeek", ignoreCase = true) -> "DeepSeek"
            name.contains("Gemma", ignoreCase = true) -> "Gemma"
            name.contains("Llama", ignoreCase = true) -> "Llama"
            else -> "Qwen"
        }

    /** How many billions of parameters it has (read from the name): more usually means more accurate answers. */
    val billions: Double
        get() = Regex("(\\d+(?:\\.\\d+)?)B\\b").find(name)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0

    val params: String get() = if (billions <= 0.0) "" else if (billions == Math.floor(billions)) "%.0fB".format(billions) else "%.1fB".format(billions)

    /** A plain word for how accurate its answers are, from its size. */
    val accuracy: String
        get() = when {
            billions >= 9.0 -> "very accurate"
            billions >= 3.0 -> "accurate"
            billions >= 1.5 -> "good"
            else -> "basic"
        }
}

private const val HF = "https://huggingface.co/"

/** Models that run well on a phone with 8 GB of memory or more, from public pages on Hugging Face (every file and size here was checked there). */
private val ALL_MODELS = listOf(
    // ---- the one that comes with the app: quick and capable, so it works offline from the first start
    ModelInfo(
        "Qwen3 1.7B (built in)", "comes with the app: quick and capable, works with no internet",
        HF + "unsloth/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q4_K_M.gguf", 1107409472L,
        "Qwen3-1.7B-Q4_K_M.gguf", bundled = true,
    ),
    ModelInfo(
        "Qwen3 1.7B abliterated (fast, uncensored)", "quick answers; no refusals",
        HF + "bartowski/mlabonne_Qwen3-1.7B-abliterated-GGUF/resolve/main/mlabonne_Qwen3-1.7B-abliterated-Q4_K_M.gguf", 1107408832L,
        "mlabonne_Qwen3-1.7B-abliterated-Q4_K_M.gguf", true,
    ),
    ModelInfo(
        "Qwen3 4B Instruct 2507 abliterated (uncensored)", "newer 4B, answers without a thinking phase; no refusals",
        HF + "mradermacher/Huihui-Qwen3-4B-Instruct-2507-abliterated-GGUF/resolve/main/Huihui-Qwen3-4B-Instruct-2507-abliterated.Q4_K_M.gguf", 2497281312L,
        "Huihui-Qwen3-4B-Instruct-2507-abliterated.Q4_K_M.gguf", true,
    ),
    ModelInfo(
        "Qwen3 4B abliterated (uncensored)", "no refusals; can think before answering",
        HF + "bartowski/mlabonne_Qwen3-4B-abliterated-GGUF/resolve/main/mlabonne_Qwen3-4B-abliterated-Q4_K_M.gguf", 2497280544L,
        "mlabonne_Qwen3-4B-abliterated-Q4_K_M.gguf", true,
    ),
    ModelInfo(
        "Gemma 3 4B abliterated (uncensored)", "Google's Gemma 3 with the refusals removed",
        HF + "mlabonne/gemma-3-4b-it-abliterated-GGUF/resolve/main/gemma-3-4b-it-abliterated.q4_k_m.gguf", 2489894016L,
        "gemma-3-4b-it-abliterated.q4_k_m.gguf", true,
    ),
    ModelInfo(
        "Gemma 3 1B abliterated (small, uncensored)", "very fast, simpler answers",
        HF + "mlabonne/gemma-3-1b-it-abliterated-GGUF/resolve/main/gemma-3-1b-it-abliterated.q4_k_m.gguf", 806057920L,
        "gemma-3-1b-it-abliterated.q4_k_m.gguf", true,
    ),
    ModelInfo(
        "Llama 3.2 3B uncensored", "Meta's Llama 3.2 fine-tuned to not refuse",
        HF + "bartowski/Llama-3.2-3B-Instruct-uncensored-GGUF/resolve/main/Llama-3.2-3B-Instruct-uncensored-Q4_K_M.gguf", 2241003904L,
        "Llama-3.2-3B-Instruct-uncensored-Q4_K_M.gguf", true,
    ),
    // ---- 4 billion parameters, Qwen3.5 and DeepSeek V4 based
    ModelInfo(
        "DeepSeek V4 Pro on Qwen3.5 4B (uncensored)", "Qwen3.5 4B tuned on DeepSeek V4 Pro answers, heretic: no refusals",
        HF + "mradermacher/DeepSeek-V4-Pro-Qwen3.5-4B-UNCENSORED-heretic-GGUF/resolve/main/DeepSeek-V4-Pro-Qwen3.5-4B-UNCENSORED-heretic.Q4_K_M.gguf", 2783449152L,
        "DeepSeek-V4-Pro-Qwen3.5-4B-UNCENSORED-heretic.Q4_K_M.gguf", true,
    ),
    ModelInfo(
        "Huihui Qwen3.5 4B abliterated (uncensored)", "Qwen3.5 4B with the refusals removed",
        HF + "mradermacher/Huihui-Qwen3.5-4B-abliterated-GGUF/resolve/main/Huihui-Qwen3.5-4B-abliterated.Q4_K_M.gguf", 2707514688L,
        "Huihui-Qwen3.5-4B-abliterated.Q4_K_M.gguf", true,
    ),
    // ---- 9 billion parameters: the best answers, but slow on a phone's processor, and they need a lot of memory
    ModelInfo(
        "Huihui Qwopus3.5 9B v3 abliterated (uncensored)", "9B, no refusals (the i1 quantization)",
        HF + "mradermacher/Huihui-Qwopus3.5-9B-v3-abliterated-i1-GGUF/resolve/main/Huihui-Qwopus3.5-9B-v3-abliterated.i1-IQ4_NL.gguf", 5418211552L,
        "Huihui-Qwopus3.5-9B-v3-abliterated.i1-IQ4_NL.gguf", true,
    ),
    ModelInfo(
        "Qwen3.5 9B The Defiant Fable heretic MTP (uncensored)", "9B, no refusals, IQ4_NL, the one from Scorpion for desktop",
        HF + "DavidAU/Qwen3.5-9B-The-Defiant-Fable-Uncensored-Heretic-NEO-IMATRIX-MAX-MTP-GGUF/resolve/main/Qwen3.5-9B-The-Defiant-Fable-Uncnr-Heretic-NEO-MAX-MTP-IQ4_NL.gguf", 6755547360L,
        "Qwen3.5-9B-The-Defiant-Fable-Uncnr-Heretic-NEO-MAX-MTP-IQ4_NL.gguf", true,
    ),
    ModelInfo(
        "Huihui Qwen3.5 9B abliterated (uncensored)", "9B, no refusals",
        HF + "mradermacher/Huihui-Qwen3.5-9B-abliterated-GGUF/resolve/main/Huihui-Qwen3.5-9B-abliterated.Q4_K_M.gguf", 5627045248L,
        "Huihui-Qwen3.5-9B-abliterated.Q4_K_M.gguf", true,
    ),
    ModelInfo(
        "DeepSeek V4.1 Flash 1017 on Qwen 9B", "9B tuned on DeepSeek V4.1 Flash answers",
        HF + "Jackrong/DeepSeek-V4.1-Flash-1017-Distill-Qwen-9B-GGUF/resolve/main/DeepSeek-V4.1-Flash-1017-Distill-Qwen-9B-Q4_K_M.gguf", 5780090880L,
        "DeepSeek-V4.1-Flash-1017-Distill-Qwen-9B-Q4_K_M.gguf",
    ),
    ModelInfo(
        "DeepSeek V4 Flash on Qwen3.5 9B", "9B tuned on DeepSeek V4 Flash answers",
        HF + "Jackrong/Qwen3.5-9B-DeepSeek-V4-Flash-GGUF/resolve/main/Qwen3.5-9B-DeepSeek-V4-Flash-Q4_K_M.gguf", 5629105408L,
        "Qwen3.5-9B-DeepSeek-V4-Flash-Q4_K_M.gguf",
    ),
    ModelInfo(
        "Qwen3 4B", "best answers, but slower; for phones with 8 GB or more",
        "https://huggingface.co/Qwen/Qwen3-4B-GGUF/resolve/main/Qwen3-4B-Q4_K_M.gguf", 2497280256L, "Qwen3-4B-Q4_K_M.gguf",
    ),
    ModelInfo(
        "Qwen2.5 1.5B", "fastest, for older phones",
        "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf", 1117320736L, "qwen2.5-1.5b-instruct-q4_k_m.gguf",
    ),
)

/** What the app lists: in the store builds without the uncensored models. */
val CATALOG = ALL_MODELS.filter { !BuildConfig.STORE || !it.uncensored }

fun sizeText(bytes: Long): String = if (bytes >= 1_000_000_000L) "%.1f GB".format(bytes / 1e9) else "%d MB".format(bytes / 1_000_000L)

class ModelStore(private val context: Context, private val folder: String = "models") {
    val dir: File
        get() = (context.getExternalFilesDir(folder) ?: File(context.filesDir, folder)).also { it.mkdirs() }

    fun fileFor(m: ModelInfo) = File(dir, m.file)

    fun isInstalled(m: ModelInfo): Boolean = fileFor(m).let { it.exists() && it.length() == m.bytes }

    /** True when this model came inside the app (a build made without it, like a quick test build, has none). */
    fun hasBundled(m: ModelInfo): Boolean = m.bundled && try {
        context.assets.list("models")?.contains(m.file) == true
    } catch (_: Exception) {
        false
    }

    /** Copies the built-in model out of the app so the engine can read it as a file. Null when done, or a message. */
    fun extractBundled(m: ModelInfo, onProgress: (Long) -> Unit): String? {
        val target = fileFor(m)
        val part = partOf(m.file)
        try {
            noRoom(m.bytes)?.let { return it }
            context.assets.open("models/" + m.file).use { src ->
                FileOutputStream(part).use { out ->
                    val buf = ByteArray(1024 * 1024)
                    var done = 0L
                    var last = 0L
                    while (true) {
                        val n = src.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val now = System.currentTimeMillis()
                        if (now - last > 200) {
                            last = now
                            onProgress(done)
                        }
                    }
                }
            }
            if (part.length() != m.bytes) return "The built-in model could not be copied completely (is there room on the phone?)."
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) return "The built-in model could not be saved."
            return null
        } catch (e: Exception) {
            part.delete()
            return e.message ?: "The built-in model could not be copied."
        }
    }

    /** Every model file on the phone (the downloaded ones and any that were picked). */
    fun installed(): List<File> = dir.listFiles { f -> f.isFile && f.name.endsWith(".gguf") }?.sortedBy { it.name } ?: emptyList()

    private fun partOf(name: String) = File(dir, "$name.part")

    /** Downloads that were started and not finished. */
    fun unfinished(): List<File> = dir.listFiles { f -> f.isFile && f.name.endsWith(".part") }?.sortedBy { it.name } ?: emptyList()

    /** Null when there is room for [bytes] more, or a message. (Some is left over: a phone that is completely full stops working well.) */
    private fun noRoom(bytes: Long): String? {
        val free = dir.usableSpace
        val need = bytes + 100_000_000L
        return if (free >= need) null else "There is not enough room on the phone: this needs " + sizeText(need) + " and " + sizeText(free) + " is free. Delete something (or a model you no longer use) and try again."
    }

    /** Every model file starts with these four letters. Anything else would only confuse the engine. */
    private fun isModel(f: File): Boolean = try {
        f.inputStream().use { i -> ByteArray(4).let { i.read(it) == 4 && String(it, Charsets.US_ASCII) == "GGUF" } }
    } catch (_: Exception) {
        false
    }

    private class Lost(message: String) : Exception(message)

    /**
     * Downloads a model (continuing a partly downloaded one); null when done, or a message. [cancelled] is asked often. When the connection drops
     * (or the phone puts the app to sleep) it goes on by itself; [onWaiting] tells that it is waiting for that. It gives up after [patience]
     * tries in a row that brought nothing.
     */
    fun download(m: ModelInfo, onProgress: (Long, Long) -> Unit, cancelled: () -> Boolean, onWaiting: () -> Unit = {}, patience: Int = 12, pause: Long = 2000): String? {
        val part = partOf(m.file)
        var failures = 0
        while (true) {
            if (part.length() > m.bytes) part.delete() // not the start of this file
            val before = part.length()
            if (before < m.bytes) {
                noRoom(m.bytes - before)?.let { return it }
                try {
                    fetch(m, part, onProgress, cancelled)?.let { return it }
                } catch (e: Exception) {
                    if (part.length() > before) failures = 0
                    if (++failures > patience) return "The connection keeps dropping. What is here is kept: start the download again to continue."
                    onWaiting()
                    // Longer and longer between the tries, up to half a minute.
                    val until = System.currentTimeMillis() + (pause shl (failures - 1).coerceAtMost(4)).coerceAtMost(30_000)
                    while (System.currentTimeMillis() < until) {
                        if (cancelled()) return STOPPED
                        Thread.sleep(minOf(200, pause))
                    }
                    continue
                }
            }
            if (!isModel(part)) {
                part.delete()
                return "What was downloaded is not a model file. Try again, on another network if you can."
            }
            val target = fileFor(m)
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) return "The model could not be saved."
            onProgress(m.bytes, m.bytes)
            return null
        }
    }

    /** One connection: null when the file is complete, a message when trying again is no use; anything else is thrown and tried again. */
    private fun fetch(m: ModelInfo, part: File, onProgress: (Long, Long) -> Unit, cancelled: () -> Boolean): String? {
        var have = part.length()
        val conn = URL(m.url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15000
            conn.readTimeout = 30000
            conn.instanceFollowRedirects = true
            if (have > 0) conn.setRequestProperty("Range", "bytes=$have-")
            val code = conn.responseCode
            if (code == 416) {
                part.delete()
                throw Lost("start again")
            }
            if (code == 429 || code == 408 || code >= 500) throw Lost("busy: $code")
            if (code != 200 && code != 206) return "The download server answered $code."
            if (code == 200) have = 0L // it sent the whole file again
            conn.inputStream.use { input ->
                FileOutputStream(part, have > 0).use { out ->
                    val buf = ByteArray(256 * 1024)
                    var done = have
                    var last = 0L
                    while (true) {
                        if (cancelled()) return STOPPED
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (done > m.bytes) return "The file on the server is not the one this app knows. Please choose another model."
                        val now = System.currentTimeMillis()
                        if (now - last > 250) {
                            last = now
                            onProgress(done, m.bytes)
                        }
                    }
                }
            }
            if (part.length() < m.bytes) throw Lost("stopped early")
            return null
        } finally {
            conn.disconnect()
        }
    }

    /** Copies a model file the person picked into the app's folder. Returns the saved file and a message (one of them is null). */
    fun copyIn(uri: Uri, onProgress: (Long, Long) -> Unit): Pair<File?, String?> {
        var part: File? = null
        try {
            var name = "model.gguf"
            var size = 0L
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (i >= 0) name = c.getString(i) ?: name
                    val s = c.getColumnIndex(OpenableColumns.SIZE)
                    if (s >= 0 && !c.isNull(s)) size = c.getLong(s)
                }
            }
            if (!name.endsWith(".gguf", ignoreCase = true)) return Pair(null, "That is not a .gguf model file.")
            name = name.replace('/', '_').dropLast(5) + ".gguf"
            noRoom(size)?.let { return Pair(null, it) }
            val target = File(dir, name)
            // Copied under another name first: half a file never looks like a model, and one that is in use is not written over.
            val copy = File(dir, "$name.copy").also { part = it }
            val input = context.contentResolver.openInputStream(uri) ?: return Pair(null, "That file could not be opened.")
            input.use { src ->
                FileOutputStream(copy).use { out ->
                    val buf = ByteArray(256 * 1024)
                    var done = 0L
                    var last = 0L
                    while (true) {
                        val n = src.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val now = System.currentTimeMillis()
                        if (now - last > 250) {
                            last = now
                            onProgress(done, size)
                        }
                    }
                }
            }
            if (!isModel(copy)) return Pair(null, "That file is not a model this app can read.")
            if (target.exists()) target.delete()
            if (!copy.renameTo(target)) return Pair(null, "The file could not be saved.")
            return Pair(target, null)
        } catch (e: Exception) {
            return Pair(null, e.message ?: "The file could not be copied.")
        } finally {
            part?.delete()
        }
    }

    companion object {
        const val STOPPED = "Download stopped. Start it again to continue."
    }
}
