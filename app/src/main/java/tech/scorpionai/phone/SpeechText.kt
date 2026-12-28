package tech.scorpionai.phone

/** Turns written text into text that can be spoken. No Android in here, so it is tested on any computer (SpeechTextTest). */
object SpeechText {
    /**
     * Makes written text read like speech: no marks of formatting or pictures, links and short forms said in words, a spaced dash or a bracket as a
     * small pause.
     */
    fun humanize(raw: String): String {
        var s = raw
        s = s.replace(Regex("\\[([^\\]]+)\\]\\(https?://[^)]*\\)"), "$1") // a written link: its words, not its address
        s = s.replace(Regex("https?://\\S+"), "a link")
        s = s.replace(Regex("[[\\p{So}\\p{Cn}\\u200d\\ufe0f]&&[^\\u00b0]]"), " ") // pictures (a degree sign is kept)
        s = s.replace(Regex("(?m)^\\s*[-*+\\u2022]\\s+"), "") // the mark before a line of a list
        s = s.replace(Regex("[*_#`>|~^]"), " ")
        s = s.replace(Regex("(?m)([^\\s.!?:;,])[ \\t]*\\n"), "$1.\n") // a line is a sentence, also when nothing ends it
        s = s.replace(Regex("\\s+"), " ").replace(" ,", ",").trim()
        return s
    }

    /** The parts of [humanize] that put English words in: only for text that is in English. */
    fun english(text: String): String {
        var s = text
        s = s.replace("e.g.", "for example").replace("i.e.", "that is").replace("vs.", "versus").replace("etc.", "and so on")
        s = s.replace(" \u00d7 ", " times ").replace(" \u00f7 ", " divided by ").replace(" = ", " equals ").replace(Regex("(?<=\\d) \\+ (?=\\d)"), " plus ").replace(Regex("(?<=\\d\\)?) - (?=\\d)"), " minus ").replace("\u221a", "the square root of ").replace("\u00b2", " squared").replace("\u00b3", " cubed")
        s = s.replace("&", " and ").replace(Regex("(?<=\\d)\\s*%"), " percent")
        s = s.replace(Regex("\\(([^)]{0,60})\\)"), ", $1,")
        s = s.replace(Regex("\\s[-\\u2013\\u2014]\\s"), ", ").replace("\u2014", ", ")
        s = s.replace(Regex("\\s+"), " ").replace(" ,", ",").replace(",,", ",").replace(Regex(",([.!?])"), "$1").trim()
        return s
    }

    // ---- numbers

    private val ONES = listOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen",
        "sixteen", "seventeen", "eighteen", "nineteen",
    )
    private val TENS = listOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
    private val SCALES = listOf("" to 1L, "thousand" to 1_000L, "million" to 1_000_000L, "billion" to 1_000_000_000L, "trillion" to 1_000_000_000_000L)

    private fun below1000(n: Int): String = when {
        n < 20 -> ONES[n]
        n < 100 -> TENS[n / 10] + if (n % 10 > 0) " " + ONES[n % 10] else ""
        else -> ONES[n / 100] + " hundred" + if (n % 100 > 0) " " + below1000(n % 100) else ""
    }

    private fun digits(s: String): String = s.map { ONES[it - '0'] }.joinToString(" ")

    /** A whole number in words; one that is very long, or starts with a zero, digit by digit. */
    fun whole(s: String): String {
        if (s.length > 15 || (s.length > 1 && s[0] == '0')) return digits(s)
        val n = s.toLong()
        if (n < 1000) return below1000(n.toInt())
        val out = ArrayList<String>()
        for ((name, size) in SCALES.reversed()) {
            val part = (n / size % 1000).toInt()
            if (part > 0) out.add((below1000(part) + " " + name).trim())
        }
        return out.joinToString(" ")
    }

    /** A year the way it is said: nineteen eighty four, twenty twenty six, two thousand nine. */
    private fun year(n: Int): String = when {
        n % 1000 < 10 -> whole(n.toString())
        n % 100 == 0 -> below1000(n / 100) + " hundred"
        n % 100 < 10 -> below1000(n / 100) + " oh " + ONES[n % 100]
        else -> below1000(n / 100) + " " + below1000(n % 100)
    }

    private fun looksLikeYear(s: String) = s.length == 4 && s.toInt() in 1100..2099

    private fun number(s: String): String {
        val dot = s.indexOf('.')
        return if (dot < 0) whole(s) else whole(s.substring(0, dot)) + " point " + digits(s.substring(dot + 1))
    }

    private val IRREGULAR = mapOf(
        "one" to "first", "two" to "second", "three" to "third", "five" to "fifth", "eight" to "eighth", "nine" to "ninth", "twelve" to "twelfth",
    )

    private fun ordinal(words: String): String {
        val last = words.substringAfterLast(' ')
        val th = IRREGULAR[last] ?: if (last.endsWith("y")) last.dropLast(1) + "ieth" else last + "th"
        return words.dropLast(last.length) + th
    }

    private val UNITS = mapOf(
        "km/h" to "kilometers per hour", "mph" to "miles per hour", "km" to "kilometers", "cm" to "centimeters", "mm" to "millimeters", "kg" to "kilograms",
        "mg" to "milligrams", "ml" to "milliliters", "mL" to "milliliters", "lbs" to "pounds", "lb" to "pounds", "ft" to "feet", "KB" to "kilobytes",
        "MB" to "megabytes", "GB" to "gigabytes", "TB" to "terabytes", "GHz" to "gigahertz", "MHz" to "megahertz", "Hz" to "hertz", "ms" to "milliseconds",
        "kWh" to "kilowatt hours", "kW" to "kilowatts", "\u00b0C" to "degrees celsius", "\u00b0F" to "degrees fahrenheit", "\u00b0" to "degrees",
    )
    private val UNIT = Regex("(?<=\\d)\\s?(" + UNITS.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) } + ")(?![A-Za-z])")
    private val COUNTED = (UNITS.values.map { it.substringBefore(' ') } + listOf("dollars", "euros", "people", "times", "calories", "words", "steps", "miles", "meters", "feet", "minutes", "hours", "days", "years", "percent", "points")).toSet()
    private val YEAR = Regex("\\b(?:(?:19|20)\\d{2}|(?<=\\b(?:in|by|of|since|from|until|year|around) )1[1-8]\\d{2})\\b(?!\\s+(?:" + COUNTED.joinToString("|") + ")\\b)")
    private const val NUM = "\\d+(?:\\.\\d+)?"
    private val MONEY = mapOf("$" to Triple("dollar", "cent", "cents"), "\u20ac" to Triple("euro", "cent", "cents"), "\u00a3" to Triple("pound", "penny", "pence"))

    /** Every number of an English text in words (the natural voice cannot say digits: it leaves them out). */
    fun numbers(text: String): String {
        var s = text
        s = s.replace(Regex("\\b24/7\\b"), "twenty four seven")
        s = s.replace(Regex("([$\u20ac\u00a3])\\s?(\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?|$NUM)(?:\\s?(thousand|million|billion|trillion|k|K|M|B)\\b)?")) { m ->
            val (one, cent, cents) = MONEY.getValue(m.groupValues[1])
            val amount = m.groupValues[2].replace(",", "")
            val scale = when (val w = m.groupValues[3]) { "k", "K" -> "thousand"; "M" -> "million"; "B" -> "billion"; else -> w }
            val part = amount.substringAfter('.', "")
            when {
                scale.isNotEmpty() -> number(amount) + " " + scale + " " + one + "s"
                part.length == 2 -> {
                    val big = amount.substringBefore('.')
                    val small = part.toInt()
                    val front = whole(big) + " " + if (big == "1") one else one + "s"
                    val back = whole(small.toString()) + " " + if (small == 1) cent else cents
                    if (small == 0) front else if (big == "0") back else "$front and $back"
                }
                else -> number(amount) + " " + if (amount == "1") one else one + "s"
            }
        }
        // The time of day: 3:30, 09:05, 7:00 PM.
        s = s.replace(Regex("\\b([01]?\\d|2[0-3]):([0-5]\\d)\\b(?!:)(\\s?[AaPp]\\.?[Mm]\\b\\.?)?")) { m ->
            val hour = whole(m.groupValues[1].toInt().toString())
            val minute = m.groupValues[2].toInt()
            val half = m.groupValues[3].trim()
            val middle = if (minute == 0) (if (half.isEmpty()) " o'clock" else "") else if (minute < 10) " oh " + ONES[minute] else " " + below1000(minute)
            hour + middle + if (half.isEmpty()) "" else if (half[0] in "Aa") " AM" else " PM"
        }
        s = s.replace(Regex("(?<=\\d)\\s?([AaPp])\\.?[Mm]\\b")) { m -> if (m.groupValues[1] in "Aa") " AM" else " PM" }
        s = s.replace(Regex("\\b1\\s?(km|kg|cm|GB|MB|lb|ft)\\b")) { m -> "one " + UNITS.getValue(m.groupValues[1]).let { if (it == "feet") "foot" else it.dropLast(1) } }
        s = UNIT.replace(s) { m -> " " + UNITS.getValue(m.groupValues[1]) }
        s = s.replace(Regex("\\b(\\d+)(?:st|nd|rd|th)\\b")) { m -> ordinal(whole(m.groupValues[1])) }
        s = s.replace(Regex("\\b(\\d{2,4})'?s\\b")) { m -> // the 1980s, the 90s
            val words = if (looksLikeYear(m.groupValues[1])) year(m.groupValues[1].toInt()) else whole(m.groupValues[1])
            if (words.endsWith("y")) words.dropLast(1) + "ies" else words + "s"
        }
        s = s.replace(Regex("(?<=\\d)\\s?[-\\u2013]\\s?(?=\\d)"), " to ") // 5-10
        s = s.replace(Regex("(?<=^|\\s)[-\\u2212](?=\\d)"), "minus ")
        s = s.replace(Regex("(?<=\\d)\\s*\\+\\s*(?=\\d)"), " plus ").replace(Regex("(?<=\\d)\\s*[x\\u00d7]\\s*(?=\\d)"), " times ")
        s = s.replace(Regex("(?<=\\d)\\s*/\\s*(?=\\d)"), " over ").replace(Regex("\\s*=\\s*"), " equals ")
        s = s.replace(Regex("\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?(?!\\d)")) { m -> number(m.value.replace(",", "")) } // 1,299,000
        s = s.replace(Regex("(?<=[A-Za-z])-?(?=\\d)"), " ").replace(Regex("(?<=\\d)-?(?=[A-Za-z])"), " ") // GPT-4, 3B
        s = s.replace(Regex("\\d+(?:\\.\\d+)+")) { m ->
            val parts = m.value.split('.')
            if (parts.size == 2) number(m.value) else parts.joinToString(" point ") { whole(it) } // a version: 0.1.12
        }
        // Four digits on their own are mostly a year, unless something is being counted.
        s = s.replace(YEAR) { m -> year(m.value.toInt()) }
        s = s.replace(Regex("\\d+")) { m -> whole(m.value) }
        return s
    }

    /** An English text, ready for the natural voice ([Pronouncer] turns it into sounds). */
    fun forNatural(text: String): String = numbers(english(text))

    // ---- which language

    private val WORD = Regex("[\\p{L}\\p{M}]+(?:['\\u2019][\\p{L}]+)*")

    // The commonest short words of each language, without the ones several of them share.
    private val COMMON: Map<String, Set<String>> = mapOf(
        "en" to "the and is are was you your of to that it for with this have not be can i what how my we they on at from will do",
        "ht" to "mwen ou li yo nan ki pou yon ak pa se gen sa te ap kijan ye nou anpil tout lè tankou men kapab ka fè konsa oswa epi",
        "fr" to "le les des est et une vous je dans pour pas que qui sur avec ce il elle nous sont du au mais être votre plus",
        "es" to "el los las es una y que en por para con no se del como está más pero su muy usted son qué tu puedo",
        "pt" to "o os as é uma e que em para com não se do da como está mais mas seu muito você são um",
        "de" to "der die das ist und ein eine nicht ich sie zu den mit auf für von wie sind es im auch wir",
        "it" to "il gli è una e che di per con non si del come sono più ma suo molto lei della un",
    ).mapValues { (_, v) -> v.split(' ').toSet() }

    /**
     * The language [text] is written in, when it can be told ("en", "fr", "ht" ...); null when it cannot (too short, or none of these). Writing that
     * is not Latin gives its own code, or "other".
     */
    fun language(text: String): String? {
        val letters = text.filter { it.isLetter() }
        if (letters.isEmpty()) return null
        val foreign = letters.count { it.code > 0x24F && it.code !in 0x1E00..0x1EFF }
        if (foreign * 2 > letters.length) {
            for (c in letters) {
                when (Character.UnicodeScript.of(c.code)) {
                    Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> return "ja"
                    Character.UnicodeScript.HANGUL -> return "ko"
                    Character.UnicodeScript.CYRILLIC -> return "ru"
                    Character.UnicodeScript.ARABIC -> return "ar"
                    Character.UnicodeScript.GREEK -> return "el"
                    Character.UnicodeScript.HEBREW -> return "he"
                    Character.UnicodeScript.DEVANAGARI -> return "hi"
                    Character.UnicodeScript.THAI -> return "th"
                    else -> {}
                }
            }
            return if (letters.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }) "zh" else "other"
        }
        val words = WORD.findAll(text.lowercase()).map { it.value }.toList()
        val scores = COMMON.mapValues { (_, set) -> words.count { it in set } }
        val top = scores.maxByOrNull { it.value } ?: return null
        if (top.value < 2) return null
        val second = scores.filterKeys { it != top.key }.values.max()
        return if (top.value > second) top.key else null
    }
}
