package tech.scorpionai.phone

/** Turns the marks a model writes (**bold**, # headings, lists, code) into plain text and a list of what is styled where. No Android in here (MarkdownTest). */
object Markdown {
    enum class Kind { BOLD, ITALIC, CODE, BLOCK, HEADING, ITEM, QUOTE, STRIKE }

    /** [level] is the size of a heading (1 is the largest) or how deep a line of a list is. */
    data class Mark(val kind: Kind, val start: Int, val end: Int, val level: Int = 0)

    class Styled(val text: String, val marks: List<Mark>)

    private val HEADING = Regex("^ {0,3}(#{1,6})\\s+(.*?)\\s*#*\\s*$")
    private val BULLET = Regex("^(\\s*)[-*+\\u2022]\\s+(.*)$")
    private val NUMBERED = Regex("^(\\s*)(\\d{1,3})[.)]\\s+(.*)$")
    private val QUOTE = Regex("^ {0,3}>\\s?(.*)$")
    private val LINE = Regex("^ {0,3}([-*_])(?:\\s*\\1){2,}\\s*$")
    private val FENCE = Regex("^\\s*(```+|~~~+)\\s*([^`]*)$")
    private val TABLE_RULE = Regex("^\\s*\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$")

    fun parse(raw: String): Styled {
        val out = StringBuilder()
        val marks = ArrayList<Mark>()
        var fence: String? = null
        var blockAt = 0
        fun newLine() {
            if (out.isNotEmpty()) out.append('\n')
        }
        for (line in raw.replace("\r\n", "\n").trimEnd().split('\n')) {
            val f = FENCE.find(line)
            val open = fence
            if (open != null) {
                if (f != null && f.groupValues[1].startsWith(open) && f.groupValues[2].isBlank()) {
                    if (out.length > blockAt) marks.add(Mark(Kind.BLOCK, blockAt, out.length))
                    fence = null
                } else {
                    if (out.length > blockAt || blockAt == 0) newLine()
                    out.append(line)
                }
                continue
            }
            if (f != null) {
                fence = f.groupValues[1]
                newLine()
                blockAt = out.length
                continue
            }
            if (LINE.matches(line)) {
                newLine()
                continue
            }
            if (line.contains('|') && TABLE_RULE.matches(line)) continue // the line under the heads of a table
            newLine()
            val start = out.length
            val h = HEADING.find(line)
            val b = BULLET.find(line)
            val n = NUMBERED.find(line)
            val q = QUOTE.find(line)
            when {
                h != null -> {
                    inline(h.groupValues[2], out, marks)
                    marks.add(Mark(Kind.HEADING, start, out.length, h.groupValues[1].length))
                }
                b != null -> {
                    out.append("\u2022  ")
                    inline(b.groupValues[2], out, marks)
                    marks.add(Mark(Kind.ITEM, start, out.length, depth(b.groupValues[1])))
                }
                n != null -> {
                    out.append(n.groupValues[2]).append(".  ")
                    inline(n.groupValues[3], out, marks)
                    marks.add(Mark(Kind.ITEM, start, out.length, depth(n.groupValues[1])))
                }
                q != null -> {
                    inline(q.groupValues[1], out, marks)
                    marks.add(Mark(Kind.QUOTE, start, out.length))
                }
                line.trim().let { it.length > 2 && it.startsWith("|") && it.endsWith("|") } ->
                    inline(line.trim().trim('|').split('|').joinToString("  \u00b7  ") { it.trim() }, out, marks) // a row of a table
                else -> inline(line, out, marks)
            }
        }
        if (fence != null && out.length > blockAt) marks.add(Mark(Kind.BLOCK, blockAt, out.length)) // code that is still being written
        return Styled(out.toString(), marks.filter { it.end > it.start })
    }

    private fun depth(indent: String) = (indent.replace("\t", "    ").length / 2).coerceAtMost(4)

    /** The marks inside a line. One that is never closed stays as it was written, so 2 * 3 and snake_case are left alone. */
    private fun inline(s: String, out: StringBuilder, marks: MutableList<Mark>) {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length && s[i + 1] in "\\`*_#~[]>|") {
                out.append(s[i + 1])
                i += 2
                continue
            }
            if (c == '`') {
                val end = s.indexOf('`', i + 1)
                if (end > i + 1) {
                    val at = out.length
                    out.append(s, i + 1, end)
                    marks.add(Mark(Kind.CODE, at, out.length))
                    i = end + 1
                    continue
                }
            }
            if (c == '[') {
                val close = s.indexOf("](", i)
                val end = if (close > 0) s.indexOf(')', close) else -1
                if (end > 0 && !s.substring(i + 1, close).contains('[')) {
                    // A link: its words and its address (a model can make an address up, so it is shown, not opened).
                    val words = s.substring(i + 1, close)
                    val address = s.substring(close + 2, end)
                    inline(words, out, marks)
                    if (address.startsWith("http") && address != words) out.append(" (").append(address).append(")")
                    i = end + 1
                    continue
                }
            }
            val found = STYLES.firstOrNull { (mark, _) -> s.startsWith(mark, i) && opens(s, i, mark) }
            if (found != null) {
                val (mark, kinds) = found
                val end = closing(s, i + mark.length, mark)
                if (end > 0) {
                    val at = out.length
                    inline(s.substring(i + mark.length, end), out, marks)
                    for (k in kinds) marks.add(Mark(k, at, out.length))
                    i = end + mark.length
                    continue
                }
                out.append(mark)
                i += mark.length
                continue
            }
            out.append(c)
            i++
        }
    }

    private val STYLES = listOf(
        "***" to listOf(Kind.BOLD, Kind.ITALIC), "**" to listOf(Kind.BOLD), "__" to listOf(Kind.BOLD), "~~" to listOf(Kind.STRIKE),
        "*" to listOf(Kind.ITALIC), "_" to listOf(Kind.ITALIC),
    )

    private fun opens(s: String, i: Int, mark: String): Boolean {
        val next = s.getOrNull(i + mark.length) ?: return false
        if (next.isWhitespace() || next == mark[0]) return false
        return mark[0] != '_' || i == 0 || !s[i - 1].isLetterOrDigit()
    }

    private fun closing(s: String, from: Int, mark: String): Int {
        var i = s.indexOf(mark, from)
        while (i >= 0) {
            val after = s.getOrNull(i + mark.length)
            val single = mark.length == 1 && (after == mark[0] || s[i - 1] == mark[0]) // part of a longer mark
            val inWord = mark[0] == '_' && after != null && after.isLetterOrDigit()
            if (i > from && !s[i - 1].isWhitespace() && !single && !inWord) return i
            i = s.indexOf(mark, i + 1)
        }
        return -1
    }

    private val CODE_BLOCK = Regex("(?ms)^[ \\t]*(```+|~~~+)[^\\n`]*\\n.*?^[ \\t]*\\1[ \\t]*$")
    private val CODE_START = Regex("(?m)^[ \\t]*(```|~~~)")

    /** The answer without its code, which is no use read aloud. While code is still being written the text stops in front of it. */
    fun withoutCode(raw: String): String {
        val s = CODE_BLOCK.replace(raw, "The code is on the screen.")
        val open = CODE_START.find(s) ?: return s
        return s.substring(0, open.range.first)
    }
}
