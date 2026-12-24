package tech.scorpionai.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptTest {
    private fun u(s: String) = Pair("user", s)
    private fun a(s: String) = Pair("assistant", s)

    @Test fun aShortChatIsReadWhole() {
        val h = listOf(u("Hi"), a("Hello"), u("How are you?"))
        val p = Prompt.pick(h, "Be nice.", 2500)
        assertEquals(h, p.messages)
        assertFalse(p.shortened)
    }

    @Test fun aLongChatStartsWithTheUser() {
        val h = (1..40).flatMap { listOf(u("Question $it " + "x".repeat(200)), a("Answer $it " + "y".repeat(300))) } + u("The last one")
        val p = Prompt.pick(h, "s", 2500).messages
        assertEquals("user", p.first().first)
        assertEquals(u("The last one"), p.last())
        assertTrue(p.sumOf { it.second.length } <= 2500)
        assertTrue(p.size > 3)
        assertTrue(Prompt.pick(h, "s", 9000).messages.size > p.size)
    }

    @Test fun twoInARowBecomeOne() = assertEquals(listOf(u("One\n\nTwo")), Prompt.pick(listOf(u("One"), u("Two")), "s", 2500).messages)

    @Test fun aVeryLongMessageFits() {
        for (word in listOf("word ", "123 ", "\u00e9t\u00e9 ", "\u4f60\u597d", "{};= ")) {
            val p = Prompt.pick(listOf(a("before"), u("START " + word.repeat(20000) + " What is this?")), "system", 2500)
            assertTrue(p.shortened)
            assertEquals(1, p.messages.size)
            assertTrue(p.messages[0].second.startsWith("START"))
            assertTrue(p.messages[0].second.endsWith("What is this?"))
            assertTrue(Prompt.tokens(p.messages[0].second) + Prompt.ANSWER < Prompt.CONTEXT)
        }
    }

    /** What the built-in model really counted for these, 40 times over: the guess must never be lower. */
    @Test fun theGuessIsNeverTooLow() {
        assertTrue(Prompt.tokens("Mwen byen, m\u00e8si! Kijan mwen ka ede ou jodi a? Nou te ale nan mache a pou nou achte manje ak dlo. ".repeat(40)) >= 1561)
        assertTrue(Prompt.tokens("QXZJ KVWP HTTPS XQ ".repeat(100)) >= 901)
        assertTrue(Prompt.tokens("3.14159 2026-12-23 14:05:59 ; ".repeat(100)) >= 2900)
    }

    @Test fun nothingSaid() = assertTrue(Prompt.pick(emptyList(), "s", 2500).messages.isEmpty())
}
