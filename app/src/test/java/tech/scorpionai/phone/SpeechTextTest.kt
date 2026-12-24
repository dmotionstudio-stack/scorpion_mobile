package tech.scorpionai.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTextTest {
    private fun says(expected: String, written: String) = assertEquals(expected, SpeechText.numbers(SpeechText.english(written)))

    @Test fun wholeNumbers() {
        says("forty two", "42")
        says("zero", "0")
        says("one thousand two hundred ninety nine", "1,299")
        says("one million", "1000000")
        says("zero zero seven", "007")
        says("one thousand two hundred thirty four kilometers", "1234 km")
        says("two thousand people", "2000 people")
        says("in seventeen eighty nine", "in 1789")
    }

    @Test fun decimalsAndVersions() {
        says("three point one four", "3.14")
        says("Version zero point one point twelve", "Version 0.1.12")
        says("It is five.", "It is 5.")
    }

    @Test fun years() {
        says("in twenty twenty six", "in 2026")
        says("in nineteen eighty four", "in 1984")
        says("in two thousand nine", "in 2009")
        says("in nineteen oh five", "in 1905")
        says("the nineteen eighties", "the 1980s")
    }

    @Test fun money() {
        says("five dollars", "\$5")
        says("one dollar", "\$1")
        says("three dollars and fifty cents", "\$3.50")
        says("two point five million dollars", "\$2.5 million")
        says("ninety nine cents", "\$0.99")
        says("one thousand two hundred euros", "\u20ac1,200")
    }

    @Test fun timeAndOrder() {
        says("at three thirty", "at 3:30")
        says("at nine oh five AM", "at 9:05 AM")
        says("at seven o'clock", "at 7:00")
        says("at seven PM", "at 7pm")
        says("the first, twenty second and thirtieth", "the 1st, 22nd and 30th")
    }

    @Test fun unitsAndSums() {
        says("twenty degrees celsius", "20\u00b0C")
        says("one kilometer", "1 km")
        says("eight gigabytes", "8GB")
        says("fifty percent", "50%")
        says("five to ten", "5-10")
        says("two plus two equals four", "2 + 2 = 4")
        says("minus five", "-5")
        says("GPT four", "GPT-4")
    }

    @Test fun noDigitIsEverLeft() {
        for (s in listOf("1/2", "3x4", "10:75", "v2beta3", "1.2.3.4", "99999999999999999999", "12:30:45", "5'11", "#1", "a1b2c3", "1e9", "\$1.234")) {
            assertFalse(s, SpeechText.numbers(s).any { it.isDigit() })
        }
    }

    @Test fun formattingIsNotRead() {
        assertEquals("Hello there. Second line.", SpeechText.humanize("**Hello** there\n- Second line."))
        assertEquals("See the site now", SpeechText.humanize("See [the site](https://example.com/a?b=1) now"))
        assertEquals("Nice", SpeechText.humanize("Nice \uD83D\uDE00\uD83D\uDC4D"))
        assertEquals("It is 20\u00b0C", SpeechText.humanize("It is 20\u00b0C"))
    }

    @Test fun languages() {
        assertEquals("en", SpeechText.language("I'm doing great, thank you! How can I help you today?"))
        assertEquals("ht", SpeechText.language("Mwen byen, m\u00e8si! Kijan mwen ka ede ou jodi a?"))
        assertEquals("fr", SpeechText.language("Je suis un assistant et je peux vous aider dans votre travail."))
        assertEquals("es", SpeechText.language("Hola, puedo ayudarte con lo que necesites para el trabajo y los estudios."))
        assertEquals("ru", SpeechText.language("\u041f\u0440\u0438\u0432\u0435\u0442"))
        assertEquals("zh", SpeechText.language("\u4f60\u597d"))
        assertNull(SpeechText.language("Paris."))
        assertTrue(SpeechText.language("42") == null)
    }
}
