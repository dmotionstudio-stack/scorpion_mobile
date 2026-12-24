package tech.scorpionai.phone

/** Chooses what the model gets to read of a conversation, so that it always fits its memory. No Android in here (PromptTest). */
object Prompt {
    const val CONTEXT = 4096 // the memory of the model, in tokens (pieces of words): what it reads and what it writes together
    const val ANSWER = 1024 // the longest answer
    private const val SPARE = 160 // the marks around each message, and room for a wrong guess

    /** About how many tokens a text is, rather too many than too few (it is counted exactly only inside the model). */
    fun tokens(s: String): Int {
        // Measured with the built-in model: English is about 4 letters a token, Haitian Creole 2.5, capitals 1.5; other scripts and signs up to 1.3 each.
        var n = 0.0
        for (c in s) n += when {
            c in 'a'..'z' || c == ' ' -> 0.42
            c in 'A'..'Z' -> 0.8
            c.isSurrogate() || c == '\u200d' -> 2.0 // pictures
            else -> 1.4
        }
        return n.toInt() + 1
    }

    class Picked(val messages: List<Pair<String, String>>, /** True when the last message was too long and its middle was left out. */ val shortened: Boolean)

    /**
     * The newest part of the conversation ([history], oldest first), up to about [recent] letters: every answer starts by reading all of it again.
     * It starts with something the person said, and the two take turns: some models accept nothing else.
     */
    fun pick(history: List<Pair<String, String>>, system: String, recent: Int): Picked {
        val room = CONTEXT - ANSWER - SPARE - tokens(system)
        val turns = ArrayList<Pair<String, String>>()
        for (m in history) {
            val last = turns.lastOrNull()
            // Two in a row from the same side (a question that never got an answer): together they are one message.
            if (last != null && last.first == m.first) turns[turns.size - 1] = Pair(m.first, last.second + "\n\n" + m.second) else turns.add(m)
        }
        if (turns.isEmpty()) return Picked(emptyList(), false)
        val (role, text) = turns.last()
        val fitted = shorten(text, room)
        val picked = ArrayList<Pair<String, String>>()
        picked.add(Pair(role, fitted))
        var letters = fitted.length
        var used = tokens(fitted)
        for (i in turns.size - 2 downTo 0) {
            letters += turns[i].second.length
            used += tokens(turns[i].second) + 8
            if (letters > recent || used > room) break
            picked.add(0, turns[i])
        }
        while (picked.size > 1 && picked.first().first != "user") picked.removeAt(0)
        return Picked(picked, fitted.length != text.length)
    }

    /** A text that fits in [room] tokens: its beginning and its end (where the question mostly is), without the middle. */
    private fun shorten(text: String, room: Int): String {
        if (tokens(text) <= room) return text
        var keep = text.length
        while (keep > 200) {
            keep = (keep * 0.92).toInt()
            val head = keep * 2 / 3
            val s = text.take(head) + "\n[...]\n" + text.takeLast(keep - head)
            if (tokens(s) <= room) return s
        }
        return text.take(200)
    }
}
