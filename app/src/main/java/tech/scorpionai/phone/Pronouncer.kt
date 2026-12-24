package tech.scorpionai.phone

import java.io.File
import java.text.Normalizer

/**
 * How English words are pronounced, for the natural voice. The voice engine can look words up itself, but it leaves out, in silence, every word that
 * is not in its list: numbers, short forms (GPU), names, and also ordinary ones ("opens", "what's", "examples": one word in twenty). So the
 * looking up is done here, and what is not in the list is worked out: from the word it comes from (open + s), from the words it is made of
 * (git + hub), or letter by letter. No Android in here, so it is tested on any computer (PronouncerTest).
 */
class Pronouncer(private val file: ByteArray, private val british: Boolean) {
    constructor(file: File, british: Boolean) : this(file.readBytes(), british)

    // Where each word's line starts, found by the word's hash (open addressing): 2 MB, where a map of strings would take 40.
    private val table: IntArray
    private val mask: Int

    init {
        var lines = 1
        for (b in file) if (b == NEWLINE) lines++
        var size = 1024
        while (size < lines * 2) size *= 2
        table = IntArray(size) { -1 }
        mask = size - 1
        var start = 0
        while (start < file.size) {
            var end = start
            var h = SEED
            while (end < file.size && file[end] != SPACE && file[end] != NEWLINE) h = (h xor file[end++].toInt()) * PRIME
            if (end > start && end < file.size && file[end] == SPACE) {
                var slot = spread(h)
                while (table[slot] >= 0) slot = (slot + 1) and mask
                table[slot] = start
            }
            while (end < file.size && file[end] != NEWLINE) end++
            start = end + 1
        }
    }

    private fun spread(h: Int) = (h xor (h ushr 15)) and mask

    /** The sounds of a word that is in the list, or null. */
    fun listed(word: String): String? {
        EXTRA[word]?.let { return it }
        val w = word.toByteArray()
        var h = SEED
        for (b in w) h = (h xor b.toInt()) * PRIME
        var slot = spread(h)
        while (table[slot] >= 0) {
            val at = table[slot]
            if (at + w.size < file.size && file[at + w.size] == SPACE && w.indices.all { file[at + it] == w[it] }) {
                var end = at + w.size + 1
                while (end < file.size && file[end] != NEWLINE) end++
                return String(file, at + w.size + 1, end - at - w.size - 1).filter { it != ' ' && it != '\r' }
            }
            slot = (slot + 1) and mask
        }
        return null
    }

    private val weakI = if (british) "\u026a" else "\u1d7b"

    private fun plural(stem: String): String = stem + when (stem.last()) {
        in "ptkf\u03b8" -> "s"
        in "sz\u0283\u0292\u02a7\u02a4" -> weakI + "z"
        else -> "z"
    }

    // In American English a "t" between vowels is a quick tap (waiting, wanted keeps its t).
    private fun tapped(stem: String): String =
        if (!british && stem.length > 1 && stem.last() == 't' && stem[stem.length - 2] in VOWELS) stem.dropLast(1) + "\u027e" else stem

    private fun past(stem: String): String = when (stem.last()) {
        in "pkfs\u03b8\u0283\u02a7" -> stem + "t"
        'd', 't' -> tapped(stem) + weakI + "d"
        else -> stem + "d"
    }

    /** The word itself, or the first of the words it may come from, that is in the list. */
    private fun first(vararg words: String): String? = words.firstNotNullOfOrNull { if (it.length > 1) listed(it) else null }

    /** A word that is not in the list, from the one it comes from: opens, copied, running, model's, she'll. */
    private fun derived(w: String): String? {
        val quote = w.lastIndexOf('\'')
        if (quote > 0) {
            val stem = listed(w.substring(0, quote)) ?: derived(w.substring(0, quote)) ?: split(w.substring(0, quote))
            if (w.endsWith("n't")) listed(w.dropLast(3))?.let { return it + "\u1d4ant" }
            return when (w.substring(quote + 1)) {
                "s" -> plural(stem)
                "ll" -> stem + "\u1d4al"
                "d" -> stem + "d"
                "ve" -> stem + "v"
                "re" -> stem + "\u0259\u0279"
                "m" -> stem + "m"
                else -> stem + split(w.substring(quote + 1))
            }
        }
        if (w.length < 4) return null
        if (w.endsWith("ies")) first(w.dropLast(3) + "y")?.let { return plural(it) }
        if (w.endsWith("s") && !w.endsWith("ss")) (first(w.dropLast(1)) ?: if (w.endsWith("es")) first(w.dropLast(2)) else null)?.let { return plural(it) }
        if (w.endsWith("ied")) first(w.dropLast(3) + "y")?.let { return past(it) }
        val doubled = { s: String -> if (s.length > 3 && s[s.length - 1] == s[s.length - 2]) s.dropLast(1) else "" }
        if (w.endsWith("ed")) first(w.dropLast(1), w.dropLast(2), doubled(w.dropLast(2)))?.let { return past(it) }
        if (w.endsWith("ing")) first(w.dropLast(3), w.dropLast(3) + "e", doubled(w.dropLast(3)))?.let { return tapped(it) + "\u026a\u014b" }
        if (w.endsWith("ly")) first(w.dropLast(2))?.let { return it + "li" }
        if (w.endsWith("er")) first(w.dropLast(1), w.dropLast(2), doubled(w.dropLast(2)))?.let { return tapped(it) + if (british) "\u0259" else "\u0259\u0279" }
        if (w.endsWith("ness")) first(w.dropLast(4))?.let { return it + "n\u0259s" }
        return null
    }

    /** The word cut into as few and as long known words as there are ("github" is "git hub"), single letters last. */
    private fun split(word: String): String {
        val w = word.filter { it in 'a'..'z' }
        if (w.isEmpty()) return ""
        val cost = IntArray(w.length + 1) { Int.MAX_VALUE / 2 }
        val from = IntArray(w.length + 1)
        cost[0] = 0
        for (end in 1..w.length) for (start in maxOf(0, end - 16) until end) {
            val size = end - start
            if (size > 1 && listed(w.substring(start, end)) == null) continue
            val c = cost[start] + when (size) { 1 -> 7; 2 -> 6; 3 -> 4; else -> 3 }
            if (c < cost[end]) {
                cost[end] = c
                from[end] = start
            }
        }
        val out = ArrayList<String>()
        var end = w.length
        while (end > 0) {
            out.add(0, listed(w.substring(from[end], end)).orEmpty())
            end = from[end]
        }
        return out.joinToString(" ").trim()
    }

    private fun fold(s: String): String =
        if (s.all { it.code < 128 }) s.lowercase() else Normalizer.normalize(s.replace('\u2019', '\''), Normalizer.Form.NFD).replace(MARKS, "").lowercase()

    private fun spell(w: String): String = w.map { listed(it.toString()).orEmpty() }.joinToString(" ")

    /** The sounds of one word as it is written: capitals matter (US, GPU). */
    fun word(written: String): String {
        val w = fold(written)
        // A short form in capitals, also in the plural (GPUs): letter by letter, unless it is said as a word (NASA).
        val capitals = written.removeSuffix("s")
        if (capitals.length in 2..5 && capitals.all { it in 'A'..'Z' } && (capitals in SPELLED || listed(capitals.lowercase()) == null)) {
            return spell(capitals.lowercase()).let { if (written.length > capitals.length) plural(it) else it }
        }
        return listed(w) ?: derived(w) ?: split(w)
    }

    /** The sounds of an English text (numbers already in words), in pieces the voice can take at once (it has room for about 500 sounds). */
    fun sounds(text: String): List<String> {
        val pieces = ArrayList<String>()
        val now = StringBuilder()
        val marks = PART.findAll(text).toList()
        fun nextIsVowel(from: Int): Boolean {
            val next = marks.drop(from).firstOrNull()?.value ?: return false
            return next[0].isLetter() && word(next).firstOrNull { it !in STRESS } in VOWEL_SET
        }
        fun close() {
            val s = now.toString().trim()
            if (s.any { it.isLetter() }) pieces.add(s)
            now.clear()
        }
        for ((i, m) in marks.withIndex()) {
            val v = m.value
            if (!v[0].isLetter()) {
                val mark = when (v[0]) { '\u2026' -> "\u2026"; in ".,!?;:" -> v[0].toString(); else -> "" }
                if (mark.isNotEmpty() && now.isNotEmpty() && now.last() !in ".,!?;:\u2026") now.append(mark)
                // A piece is heard only once all of it is made: the first one is short, so that the voice starts soon, and the others are made meanwhile.
                val sentence = v[0] in ".!?\u2026"
                if (now.length > if (pieces.isEmpty()) (if (sentence) 12 else 25) else (if (sentence) 40 else 110)) close()
                continue
            }
            if (now.length > 400) close()
            if (now.isNotEmpty()) now.append(' ')
            now.append(
                when (v) {
                    // The small words change with what follows: a door, the door, the open door.
                    "a", "A" -> "\u0250"
                    "the", "The" -> if (nextIsVowel(i + 1)) "\u00f0i" else "\u00f0\u0259"
                    "to", "To" -> if (nextIsVowel(i + 1)) "t\u028a" else "t\u0259"
                    else -> if ('-' in v) listed(fold(v)) ?: v.split('-').joinToString(" ") { word(it) } else word(v)
                },
            )
        }
        close()
        return pieces
    }

    companion object {
        private const val SEED = -2128831035
        private const val PRIME = 16777619
        private const val SPACE = ' '.code.toByte()
        private const val NEWLINE = '\n'.code.toByte()
        private const val VOWELS = "AIOWYaeiou\u0251\u0250\u0254\u0259\u025b\u025c\u026a\u028a\u028c\u00e6\u0252\u1d7b\u0279"
        private val VOWEL_SET: Set<Char?> = VOWELS.filter { it != '\u0279' }.toSet()
        private const val STRESS = "\u02c8\u02cc"
        private val MARKS = Regex("\\p{M}")
        private val PART = Regex("\\p{L}[\\p{L}\\p{M}]*(?:['\\u2019-]\\p{L}[\\p{L}\\p{M}]*)*|[.,!?;:\\u2026]+")

        // Written in capitals and said letter by letter, though there is a word that is spelled the same.
        private val SPELLED = setOf("US", "IT", "UK", "EU", "UN", "PC", "ID", "OS", "IP", "PR", "HR", "AR", "ER", "PE", "AM", "PM")

        // Words of this app and of its subject that are not in the list, nor made of words that are.
        private val EXTRA = mapOf(
            "qwen" to "kw\u02c8\u025bn", "wifi" to "w\u02c8If\u02ccI", "multi" to "m\u02c8\u028clti", "non" to "n\u02c8\u0251n", "app" to "\u02c8\u00e6p",
            "config" to "k\u02c8\u0251nf\u026a\u0261", "iphone" to "\u02c8If\u02ccOn", "ipad" to "\u02c8Ip\u02cc\u00e6d", "ios" to "\u02cc I\u02ccO\u02c8\u025bs".replace(" ", ""),
            "ayisyen" to "\u02ccIisj\u02c8\u025bn", "kreyol" to "k\u0279\u02c8Aj\u0254l",
        )
    }
}
