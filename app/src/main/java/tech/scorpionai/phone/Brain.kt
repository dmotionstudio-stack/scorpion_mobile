package tech.scorpionai.phone

import com.llamatik.core.platform.GenStream
import com.llamatik.core.platform.LlamaBridge

/** The model on the phone (llama.cpp). Everything here runs on the phone: no server, no network. */
object Brain {
    @Volatile
    var loadedPath: String? = null
        private set

    /** Loads a GGUF model; true when it is ready. Slow (seconds), so call it from a background thread. */
    @Synchronized
    fun load(path: String): Boolean {
        if (loadedPath == path) return true
        if (loadedPath != null) {
            try { LlamaBridge.shutdown() } catch (_: Throwable) { /* nothing was loaded */ }
            loadedPath = null
        }
        LlamaBridge.updateGenerateParams(
            temperature = 0.6f,
            maxTokens = Prompt.ANSWER,
            topP = 0.9f,
            topK = 40,
            repeatPenalty = 1.1f,
            contextLength = Prompt.CONTEXT,
            numThreads = 4,
            useMmap = true,
            flashAttention = false,
            batchSize = 256,
            gpuLayers = 0,
        )
        val ok = LlamaBridge.initGenerateModel(path)
        if (ok) loadedPath = path
        return ok
    }

    @Volatile
    private var stopped = false

    /** Call this before [reply] is handed to its thread: a [stop] from then on counts, also when the model has not started yet. */
    fun ready() {
        stopped = false
    }

    /** Stops the answer being written (the words so far are kept). */
    fun stop() {
        stopped = true
        try { LlamaBridge.nativeCancelGenerate() } catch (_: Throwable) { /* not writing */ }
    }

    /**
     * Writes an answer to the conversation ([messages] are role to text pairs, "system" first). Blocks until it is finished, so call it from a
     * background thread. [emit] gets each new piece of text; [finish] gets null when done or a message when something went wrong.
     */
    fun reply(messages: List<Pair<String, String>>, emit: (String) -> Unit, finish: (String?) -> Unit) {
        if (stopped) return finish(null)
        var prompt = LlamaBridge.applyChatTemplate(messages, true) ?: chatMl(messages)
        // Qwen3.5 style templates end the prompt with an open "<think>": the model would write its reasoning first, which takes minutes on a
        // phone. Closing it makes it answer straight away (the same as the template's own "no thinking" form).
        if (prompt.trimEnd().endsWith("<think>")) prompt = prompt.trimEnd() + "\n\n</think>\n\n"
        var finished = false
        var askedAgain = false
        try {
            LlamaBridge.generateStream(prompt, object : GenStream {
                override fun onDelta(text: String) {
                    if (stopped) {
                        // Asked again, once: the first time may have been before the model began. (Not from in here: this is the model's own thread.)
                        if (!askedAgain) {
                            askedAgain = true
                            Thread { stop() }.start()
                        }
                        return
                    }
                    // A fault in what is done with a piece of text must not travel back into the model's native code (that closes the app).
                    try { emit(text) } catch (_: Throwable) { /* this piece is not shown */ }
                }

                override fun onComplete() {
                    if (!finished) {
                        finished = true
                        try { finish(null) } catch (_: Throwable) { /* the screen is updated by the caller */ }
                    }
                }

                override fun onError(message: String) {
                    if (!finished) {
                        finished = true
                        finish(message)
                    }
                }
            })
        } catch (t: Throwable) {
            if (!finished) {
                finished = true
                finish(t.message ?: "The model stopped unexpectedly.")
            }
        }
        if (!finished) {
            finished = true
            finish(null)
        }
    }

    // For a model whose file has no chat template of its own.
    private fun chatMl(messages: List<Pair<String, String>>): String = buildString {
        for ((role, text) in messages) append("<|im_start|>").append(role).append('\n').append(text).append("<|im_end|>\n")
        append("<|im_start|>assistant\n")
    }

    private val thinkBlock = Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL)
    private val specialToken = Regex("<\\|[a-z_]+\\|>")

    /** The words to show: without a reasoning model's "thinking" part and without special tokens. */
    fun clean(raw: String): String {
        var s = thinkBlock.replace(raw, "")
        val open = s.indexOf("<think>")
        if (open >= 0) s = s.substring(0, open)
        return specialToken.replace(s, "").trimStart()
    }
}
