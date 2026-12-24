package tech.scorpionai.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.scorpionai.phone.Markdown.Kind

class MarkdownTest {
    private fun text(s: String) = Markdown.parse(s).text
    private fun styled(s: String, k: Kind) = Markdown.parse(s).let { p -> p.marks.filter { it.kind == k }.map { p.text.substring(it.start, it.end) } }

    @Test fun marksInALine() {
        assertEquals("This is bold and leaning, with code.", text("This is **bold** and *leaning*, with `code`."))
        assertEquals(listOf("bold"), styled("This is **bold** and *leaning*, with `code`.", Kind.BOLD))
        assertEquals(listOf("leaning"), styled("This is **bold** and *leaning*, with `code`.", Kind.ITALIC))
        assertEquals(listOf("both"), styled("***both***", Kind.BOLD))
        assertEquals(listOf("a b c"), styled("**a *b* c**", Kind.BOLD))
        assertEquals("a (https://x.org)", text("[a](https://x.org)"))
    }

    @Test fun whatIsNotAMarkStays() {
        for (s in listOf("2 * 3 * 4 = 24", "snake_case_name", "a ** b", "5 > 3", "It costs $5 * 2", "[1] and (2)", "an unclosed **mark", "*", "")) assertEquals(s, text(s))
        assertEquals("a*b*c", text("`a*b*c`"))
    }

    @Test fun lines() {
        val s = "# Title\n\nSome words\n- one\n  - deeper\n* two\n1. first\n2) second\n> said\n---\nend"
        assertEquals("Title\n\nSome words\n\u2022  one\n\u2022  deeper\n\u2022  two\n1.  first\n2.  second\nsaid\n\nend", text(s))
        assertEquals(listOf("Title"), styled(s, Kind.HEADING))
        assertEquals(listOf(0, 1, 0, 0, 0), Markdown.parse(s).marks.filter { it.kind == Kind.ITEM }.map { it.level })
    }

    @Test fun code() {
        val s = "Do this:\n```kotlin\nval a = **b**\n\nprint(a)\n```\nDone"
        assertEquals("Do this:\nval a = **b**\n\nprint(a)\nDone", text(s))
        assertEquals(listOf("val a = **b**\n\nprint(a)"), styled(s, Kind.BLOCK))
        assertEquals(listOf("x = 1"), styled("```\nx = 1", Kind.BLOCK)) // still being written
        assertEquals(listOf("\nx"), styled("```\n\nx\n```", Kind.BLOCK).map { if (it.startsWith("\n")) it else "\n$it" })
    }

    @Test fun table() = assertEquals("Name  \u00b7  Age\nAnn  \u00b7  40", text("| Name | Age |\n|------|:---:|\n| Ann | 40 |"))

    @Test fun codeIsNotReadAloud() {
        assertEquals("Do this:\nThe code is on the screen.\nDone", Markdown.withoutCode("Do this:\n```sh\nls -la\n```\nDone"))
        assertEquals("Do this:\n", Markdown.withoutCode("Do this:\n```sh\nls -l"))
        assertEquals("Use `ls` here", Markdown.withoutCode("Use `ls` here"))
    }

    /** The voice says an answer while it is written: what it was given must never change afterwards. */
    @Test fun whatIsSpokenOnlyGrows() {
        val s = "First words.\n```a\nb = 1\n```\nThen more.\n~~~\nc\n~~~\nThe end."
        var before = ""
        for (i in 0..s.length) {
            val now = Markdown.withoutCode(s.take(i))
            if (now.endsWith("`") || now.endsWith("~")) continue // half a mark: nextSpeech waits for the end of a line
            assertTrue("$i: <$before> <$now>", now.startsWith(before))
            before = now
        }
    }

    @Test fun anythingCanBeParsed() {
        val r = java.util.Random(7)
        repeat(20000) {
            val s = String(CharArray(r.nextInt(40)) { "*_`~#[]()>|-\\ \nab1."[r.nextInt(19)] })
            val p = Markdown.parse(s)
            for (m in p.marks) assertTrue(s, m.start >= 0 && m.start < m.end && m.end <= p.text.length)
            Markdown.withoutCode(s)
        }
    }
}
