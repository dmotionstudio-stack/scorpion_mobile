package tech.scorpionai.phone

import java.util.Locale

/** A document as text: [pages] are page number to text (0 when it has no pages). */
class Document(val name: String, val pages: List<Pair<Int, String>>) {
    val letters: Int get() = pages.sumOf { it.second.length }

    /** The whole text, when the model can keep all of it in mind; null when it is too long for that. */
    val whole: String? by lazy {
        if (letters > Passages.WHOLE * 3) null else pages.joinToString("\n\n") { (n, t) -> (if (n > 0) "[page $n]\n" else "") + t }.takeIf { Prompt.tokens(it) <= Passages.WHOLE }
    }
    val pieces: List<Passages.Piece> by lazy { Passages.split(pages) }
}

/** Finds the parts of a long document that a question is about: the model can read only a few pages at a time. No Android in here (PassagesTest). */
object Passages {
    const val WHOLE = 1500 // a document of up to this many tokens is read whole
    const val PARTS = 550 // from a longer one, about this many tokens for each question: a phone reads them in some ten to twenty seconds
    const val OVERVIEW = 1100 // and for a question about all of it
    private const val SIZE = 700 // letters in a piece

    class Piece(val at: Int, val page: Int, val text: String) {
        val words: Map<String, Int> by lazy { stems(text).groupingBy { it }.eachCount() }
        val length: Int by lazy { words.values.sum() }
    }

    class Choice(val text: String, /** Where it is from. */ val pages: List<Int>, /** True when nothing fitted the question, or it is about the whole document: parts from all over. */ val spread: Boolean)

    /** Cuts the pages into pieces, at the end of a paragraph or a sentence where there is one. */
    fun split(pages: List<Pair<Int, String>>): List<Piece> {
        val out = ArrayList<Piece>()
        for ((n, text) in pages) {
            var rest = text.trim()
            while (rest.isNotEmpty()) {
                var cut = rest.length
                if (cut > SIZE * 5 / 4) {
                    val part = rest.substring(0, SIZE)
                    cut = part.lastIndexOf("\n\n").takeIf { it > SIZE / 2 } ?: (part.lastIndexOfAny(listOf(". ", ".\n", "? ", "! ", "\u3002")).takeIf { it > SIZE / 2 }?.plus(1))
                        ?: part.lastIndexOfAny(charArrayOf(' ', '\n')).takeIf { it > SIZE / 2 } ?: SIZE
                    if (rest[cut - 1].isHighSurrogate()) cut--
                }
                out.add(Piece(out.size, n, rest.substring(0, cut).trim()))
                rest = rest.substring(cut).trim()
            }
        }
        return out
    }

    private val COMMON = ("a an and are as at be been but by can could did do does for from had has have how i if in into is it its me my of on or our she he so such tell that the their them then there these " +
        "they this to us was we were what when where which who whom why will with would you your about document file pdf text page say says said please any all also than " +
        "le la les un une des du de et est que qui dans pour sur ce cette il elle ou au aux en se el los las una y es por con para del al").split(' ').toSet()
    private val ODD = mapOf("paid" to "pay", "children" to "child", "men" to "man", "women" to "woman", "people" to "person", "bought" to "buy", "sold" to "sell", "began" to "begin", "sent" to "send", "kept" to "keep", "left" to "leave", "made" to "make", "given" to "give", "gave" to "give", "lost" to "lose", "feet" to "foot")

    private val WORD = Regex("[\\p{L}\\p{M}\\p{N}]+")

    // Words that ask for the same thing: they count half as much as the word itself.
    private val ALIKE = listOf("pay cost price fee amount charge", "phone telephone mobile number", "email mail address", "begin start", "end finish expire", "buy purchase", "pet dog cat animal", "rent lease", "doctor physician", "car vehicle", "job work", "allowed permitted may", "cancel terminate", "month monthly", "salary wage pay")
        .map { g -> g.split(' ').flatMap { stems(it) }.toSet() }

    /** The words that count, in a form where "payment", "payments" and "paying" are near enough the same. */
    fun stems(s: String): List<String> = WORD.findAll(s.lowercase(Locale.ROOT)).map { it.value }.filter { (it.length > 1 || it[0].isDigit() || it[0].code > 0x2E80) && it !in COMMON }.map { w ->
        ODD[w] ?: if (w.length < 5 || w.any { it.isDigit() }) w.removeSuffix("s") else listOf("ments", "ment", "ly", "ings", "ing", "ies", "ied", "ed", "es", "s", "y", "e").firstOrNull { w.endsWith(it) && w.length - it.length >= 3 }?.let { w.removeSuffix(it) } ?: w
    }.toList()

    private val ABOUT_ALL = Regex(
        "\\b(?:summar\\w+|overview|outline|tl;?dr|key points?|main (?:points?|ideas?|topics?)|what(?:'s| is) (?:this|it|the (?:document|file|pdf|book|text|report))(?: all)? about|r[e\u00e9]sum\\w*|rezime\\w*|resum\\w+)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val PAGE = Regex("\\b(?:page|paj|p\u00e1gina)s? (\\d{1,5})\\b", RegexOption.IGNORE_CASE)

    /** The parts for a [question], up to [room] tokens, in the order of the document. [earlier] is the question before it ("and who pays that?" says little by itself). */
    fun choose(pieces: List<Piece>, question: String, earlier: String = "", room: Int = 0): Choice {
        if (pieces.isEmpty()) return Choice("", emptyList(), true)
        val named = PAGE.findAll(question).map { it.groupValues[1].toInt() }.toSet()
        val there = pieces.filter { it.page > 0 && it.page in named }
        if (there.isNotEmpty()) return take(there, if (room > 0) room else OVERVIEW, false)
        if (!ABOUT_ALL.containsMatchIn(question)) {
            val asked = HashMap<String, Double>()
            for (w in stems(earlier)) asked[w] = 0.35
            for (w in stems(question)) {
                for (g in ALIKE) if (w in g) for (other in g) asked[other] = maxOf(asked[other] ?: 0.0, 0.5)
            }
            for (w in stems(question)) asked[w] = 1.0
            val average = pieces.sumOf { it.length }.toDouble() / pieces.size
            val rare = asked.keys.associateWith { w -> val n = pieces.count { w in it.words }; Math.log(1 + (pieces.size - n + 0.5) / (n + 0.5)) }
            // (How well a piece fits: rare words count more, and a word said ten times not ten times as much. The usual BM25 formula.)
            val scores = pieces.map { p -> asked.entries.sumOf { (w, weight) -> val f = (p.words[w] ?: 0).toDouble(); weight * rare.getValue(w) * f * 2.2 / (f + 1.2 * (0.25 + 0.75 * p.length / average)) } }
            val best = scores.max()
            if (best > 0) {
                val order = pieces.indices.filter { scores[it] > best * 0.2 }.sortedByDescending { scores[it] }
                // What follows the best piece often finishes what it says.
                val wanted = LinkedHashSet<Int>()
                wanted.add(order[0])
                if (order[0] + 1 < pieces.size) wanted.add(order[0] + 1)
                wanted.addAll(order)
                return take(wanted.map { pieces[it] }, if (room > 0) room else PARTS, false)
            }
        }
        // About all of it: the beginning, and then parts at even distances.
        val most = if (room > 0) room else if (ABOUT_ALL.containsMatchIn(question)) OVERVIEW else PARTS
        val n = (most / (SIZE * 0.35)).toInt().coerceIn(1, pieces.size)
        return take((0 until n).map { pieces[(it.toLong() * (pieces.size - 1) / (n - 1).coerceAtLeast(1)).toInt()] }.distinct(), most, true)
    }

    private fun take(wanted: List<Piece>, room: Int, spread: Boolean): Choice {
        val got = ArrayList<Piece>()
        var used = 0
        for (p in wanted) {
            val t = Prompt.tokens(p.text) + 8
            if (used + t > room && got.isNotEmpty()) continue
            used += t
            got.add(p)
        }
        got.sortBy { it.at }
        val out = StringBuilder()
        var before: Piece? = null
        for (p in got) {
            if (before != null && p.at == before.at + 1 && p.page == before.page) out.append(' ') else {
                if (out.isNotEmpty()) out.append("\n\n")
                if (p.page > 0) out.append("[page ").append(p.page).append("]\n") else if (before != null) out.append("[...]\n")
            }
            out.append(p.text)
            before = p
        }
        return Choice(out.toString(), got.map { it.page }.filter { it > 0 }.distinct(), spread)
    }

    /** "From report.pdf, pages 3, 4 and 9" for under an answer. */
    fun source(name: String, c: Choice): String {
        val p = c.pages
        val where = if (p.isEmpty()) "" else if (p.size == 1) ", page ${p[0]}" else ", pages " + p.dropLast(1).joinToString(", ") + " and " + p.last()
        return if (c.spread) "Read only parts of $name$where." else "From $name$where."
    }
}
