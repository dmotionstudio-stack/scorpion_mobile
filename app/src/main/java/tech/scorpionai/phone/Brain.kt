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
        forget()
        params(Prompt.ANSWER)
        val ok = LlamaBridge.initGenerateModel(path)
        if (ok) {
            loadedPath = path
            thinks = try { LlamaBridge.getModelChatTemplate().orEmpty().let { it.contains("enable_thinking") || it.contains("<think>") } } catch (_: Throwable) { false }
        }
        return ok
    }

    /** Takes the model out of the memory (another one needs the room). */
    @Synchronized
    fun unload() {
        if (loadedPath == null) return
        try { LlamaBridge.shutdown() } catch (_: Throwable) { /* nothing was loaded */ }
        loadedPath = null
        forget()
    }

    private fun params(longest: Int) = LlamaBridge.updateGenerateParams(
        temperature = 0.6f,
        maxTokens = longest,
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

    // What the engine still has in its memory from the last time. Only the part of a new prompt that differs from it has to be read, and
    // reading is most of the wait for the first word.
    private var lastPrompt = ""
    private var unsure = true // true when the memory may not be what it seems: it is emptied before the next answer

    private var thinks = false // a model that would write its reasoning first (its own template says so)

    /** The answers exactly as the model wrote them, by what was kept of them: with the same words the memory still fits. */
    private val written = object : LinkedHashMap<String, String>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 40
    }

    private fun forget() {
        lastPrompt = ""
        unsure = true
        synchronized(written) { written.clear() }
    }

    /** Tells that the answer [raw] is in the conversation as [kept]. A long line of thoughts is not worth its room, though. */
    fun remember(kept: String, raw: String) {
        val whole = (if (thinks) NO_THOUGHTS else "") + raw
        if (whole != kept && whole.length - kept.length <= 80) synchronized(written) { written[kept] = whole }
    }

    private fun promptFor(messages: List<Pair<String, String>>): String {
        val exact = synchronized(written) { messages.map { (role, text) -> Pair(role, if (role == "assistant") written[text] ?: text else text) } }
        val prompt = LlamaBridge.applyChatTemplate(exact, true) ?: chatMl(exact)
        // A model that thinks first would do that for minutes on a phone. With its thoughts begun and ended already, it answers straight away.
        // (Asking it not to, with "/no_think", does not always help.)
        return if (prompt.trimEnd().endsWith("<think>")) prompt.trimEnd().removeSuffix("<think>") + NO_THOUGHTS else if (thinks && prompt.endsWith("<|im_start|>assistant\n")) prompt + NO_THOUGHTS else prompt
    }

    /**
     * Lets the model read the conversation so far ahead of time, so that the next question is answered sooner. Slow like [reply]: on the same thread.
     */
    fun warm(messages: List<Pair<String, String>>) {
        if (loadedPath == null) return
        try {
            val mark = "\u0001"
            read(promptFor(messages + Pair("user", mark)).substringBefore(mark, ""))
        } catch (_: Throwable) {
            unsure = true
        }
    }

    /** Reads the beginning of a prompt into the memory. (The engine always writes something too: it is stopped at the first piece.) */
    private fun read(start: String) {
        if (start.isEmpty()) return
        if (unsure) LlamaBridge.sessionReset()
        unsure = true
        var went = true
        params(8)
        try {
            LlamaBridge.generateContinueStream(start, object : GenStream {
                override fun onDelta(text: String) = LlamaBridge.nativeCancelGenerate()
                override fun onComplete() {}
                override fun onError(message: String) {
                    went = false
                }
            })
        } finally {
            params(Prompt.ANSWER)
        }
        lastPrompt = start
        unsure = !went
    }

    /**
     * Writes an answer to the conversation ([messages] are role to text pairs, "system" first). Blocks until it is finished, so call it from a
     * background thread. [emit] gets each new piece of text; [finish] gets null when done or a message when something went wrong.
     */
    fun reply(messages: List<Pair<String, String>>, emit: (String) -> Unit, finish: (String?) -> Unit) {
        if (stopped) return finish(null)
        var pieces = 0
        var problem: String?
        try {
            val prompt = promptFor(messages)
            // The same question again: the engine reads nothing then, and would go on from the end of the old answer. Going back to just before the
            // question makes it read that again.
            if (!unsure && lastPrompt.startsWith(prompt)) read(prompt.substringBeforeLast(messages.last().second, ""))
            if (stopped) return finish(null)
            problem = run(prompt, !unsure) { pieces++; emit(it) }
            // Some models cannot go back to an earlier point in their memory: then everything is read again.
            if (problem != null && pieces == 0 && !stopped) problem = run(prompt, false) { pieces++; emit(it) }
        } catch (t: Throwable) {
            unsure = true
            problem = t.message ?: "The model stopped unexpectedly."
        }
        finish(problem)
    }

    /** One answer; null when it went well, or a message. With [goOn] what is still in the memory is used. */
    private fun run(prompt: String, goOn: Boolean, emit: (String) -> Unit): String? {
        var problem: String? = null
        var atMost = 0 // tokens written: a piece is one, except that a sign outside plain Latin can take several
        var askedAgain = false
        lastPrompt = prompt
        unsure = true
        val listener = object : GenStream {
            override fun onDelta(text: String) {
                atMost += 1 + text.count { it.code > 127 } * 3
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

            override fun onComplete() {}

            override fun onError(message: String) {
                problem = message
            }
        }
        if (goOn) LlamaBridge.generateContinueStream(prompt, listener) else LlamaBridge.generateStream(prompt, listener)
        // An answer that was cut off at the longest length leaves a last word the engine counts but has not read.
        unsure = problem != null || atMost >= Prompt.ANSWER - 8
        return problem
    }

    // For a model whose file has no chat template of its own.
    private fun chatMl(messages: List<Pair<String, String>>): String = buildString {
        for ((role, text) in messages) append("<|im_start|>").append(role).append('\n').append(text).append("<|im_end|>\n")
        append("<|im_start|>assistant\n")
    }

    private const val NO_THOUGHTS = "<think>\n\n</think>\n\n"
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
