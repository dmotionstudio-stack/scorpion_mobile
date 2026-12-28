package tech.scorpionai.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PassagesTest {
    private fun filler(n: Int) = (1..12).joinToString(" ") { "On page $n the committee talked about ordinary matters of the season, number $it." }
    private val pages = (1..60).map { n ->
        Pair(n, filler(n) + when (n) {
            17 -> "\n\nThe deposit is 450 euros. Deposits are returned within thirty days after the keys are given back."
            30 -> "\n\nThe yearly fee is 35 euros for adults and 12 euros for children."
            42 -> "\n\nPets are allowed only with written permission of the landlord."
            else -> ""
        })
    }
    private val doc = Document("lease.pdf", pages)

    @Test fun findsThePart() {
        val c = Passages.choose(doc.pieces, "How much is the deposit?")
        assertTrue(c.text, c.text.contains("450 euros"))
        assertTrue(17 in c.pages)
        assertTrue(Prompt.tokens(c.text) <= Passages.PARTS + 60)
        assertTrue(Passages.choose(doc.pieces, "May I keep a pet?").text.contains("Pets are allowed"))
        assertTrue("other words", Passages.choose(doc.pieces, "How much does a child pay per year?").text.contains("12 euros"))
        assertTrue("goes on from the question before", Passages.choose(doc.pieces, "And when do I get it back?", "How much is the deposit?").text.contains("thirty days"))
        assertEquals("From lease.pdf, pages 17 and 18.", Passages.source("lease.pdf", Passages.Choice("", listOf(17, 18), false)))
    }

    @Test fun aNamedPageOrTheWhole() {
        assertEquals(listOf(5), Passages.choose(doc.pieces, "What does page 5 say?").pages)
        for (q in listOf("Summarize this", "What is this document about?", "zzz qqq")) {
            val c = Passages.choose(doc.pieces, q)
            assertTrue(q, c.spread)
            assertEquals(q, 1, c.pages.first())
            assertEquals(q, 60, c.pages.last())
        }
    }

    @Test fun shortDocumentsAreReadWhole() {
        assertNull(doc.whole)
        assertNotNull(Document("a.txt", listOf(Pair(0, "Hello there."))).whole)
        val c = Passages.choose(Passages.split(listOf(Pair(0, "One. ".repeat(900)))), "One?")
        assertTrue(c.pages.isEmpty())
        assertFalse(c.text.contains("[page"))
    }

    @Test fun nothingIsLostInSplitting() {
        val text = (1..3000).joinToString(" ") { "w$it" }
        assertEquals(text, Passages.split(listOf(Pair(1, text))).joinToString(" ") { it.text })
        assertEquals(5000, Passages.split(listOf(Pair(1, "x".repeat(5000)))).sumOf { it.text.length })
        assertTrue(Passages.split(emptyList()).isEmpty())
        assertTrue(Passages.choose(emptyList(), "x").spread)
    }
}
