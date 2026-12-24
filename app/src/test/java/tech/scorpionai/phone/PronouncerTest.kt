package tech.scorpionai.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PronouncerTest {
    // A few lines as they are in the voice's own files (sounds apart, one word a line).
    private val lines = "open \u02c8 O p \u1d4a n\ngit \u0261 \u02c8 \u026a t\nhub h \u02c8 \u028c b\nwait w \u02c8 A t\ncopy k \u02c8 \u0251 p i\nbox b \u02c8 \u0251 k s\n" +
        "g \u02a4 \u02c8 i\np p \u02c8 i\nu j \u02c8 u\ns \u02c8 \u025b s\nus \u02cc \u028c s\nnasa n \u02c8 \u00e6 s \u0259\nwhat w \u02cc \u028c t\ndoor d \u02c8 \u0254 \u0279\n" +
        "stop s t \u02c8 \u0251 p\ncafe k \u00e6 f \u02c8 A\nshe \u0283 i\n"
    private val us = Pronouncer(lines.toByteArray(), false)

    @Test fun listedWords() {
        assertEquals("\u02c8Op\u1d4an", us.word("open"))
        assertEquals("\u02c8Op\u1d4an", us.word("Open"))
        assertEquals("\u0283i", us.word("she")) // the last line
        assertNull(us.listed("ope"))
        assertNull(us.listed("opens"))
    }

    @Test fun formsOfListedWords() {
        assertEquals("\u02c8Op\u1d4anz", us.word("opens"))
        assertEquals("\u02c8Op\u1d4and", us.word("opened"))
        assertEquals("b\u02c8\u0251ks\u1d7bz", us.word("boxes"))
        assertEquals("k\u02c8\u0251piz", us.word("copies"))
        assertEquals("k\u02c8\u0251pid", us.word("copied"))
        assertEquals("st\u02c8\u0251pt", us.word("stopped"))
        assertEquals("w\u02c8A\u027e\u026a\u014b", us.word("waiting"))
        assertEquals("w\u02cc\u028cts", us.word("what's"))
        assertEquals("w\u02cc\u028cts", us.word("What\u2019s"))
        assertEquals("\u0283i\u1d4al", us.word("she'll"))
    }

    @Test fun madeUpAndShortForms() {
        assertEquals("\u0261\u02c8\u026at h\u02c8\u028cb", us.word("GitHub"))
        assertEquals("\u02a4\u02c8i p\u02c8i j\u02c8u", us.word("GPU"))
        assertEquals("\u02a4\u02c8i p\u02c8i j\u02c8uz", us.word("GPUs"))
        assertEquals("j\u02c8u \u02c8\u025bs", us.word("US"))
        assertEquals("\u02cc\u028cs", us.word("us"))
        assertEquals("n\u02c8\u00e6s\u0259", us.word("NASA"))
        assertEquals("k\u00e6f\u02c8A", us.word("caf\u00e9"))
    }

    @Test fun smallWordsFollowTheNextOne() {
        assertEquals(listOf("\u00f0\u0259 d\u02c8\u0254\u0279, \u00f0i \u02c8Op\u1d4an d\u02c8\u0254\u0279."), us.sounds("The door, the open door."))
        assertEquals(listOf("\u0250 d\u02c8\u0254\u0279"), us.sounds("a door"))
    }

    @Test fun longTextComesInPiecesThatFit() {
        val pieces = us.sounds("Open the door, stop. ".repeat(80) + "open ".repeat(300))
        assertTrue(pieces.size > 3)
        assertTrue(pieces.all { it.length in 1..480 })
        assertEquals(emptyList<String>(), us.sounds("... !!"))
        assertEquals(emptyList<String>(), us.sounds(""))
    }
}
