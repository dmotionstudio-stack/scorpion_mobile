package tech.scorpionai.phone

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.Month
import java.time.Period
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * What the app answers by itself, exactly and at once: sums, days and times, timers and alarms. A small language model guesses at these.
 * A sentence has to match as a whole; anything else goes to the model. No Android in here (ToolsTest).
 */
object Tools {
    sealed class Result {
        /** What is shown (and said). */
        abstract val text: String
    }

    class Say(override val text: String) : Result()
    class Timer(val seconds: Int, val label: String?, override val text: String) : Result()
    class Alarm(val hour: Int, val minute: Int, val days: List<DayOfWeek>, override val text: String) : Result()
    class Show(val alarms: Boolean, override val text: String) : Result()

    /** [h24] is how the phone shows the time, [dayFirst] how its language writes a date (24/12 or 12/24). */
    fun answer(raw: String, now: LocalDateTime, h24: Boolean = false, dayFirst: Boolean = false): Result? {
        if (raw.length > 160 || raw.contains('\n')) return null
        return try {
            val s = tidy(raw)
            if (s.isEmpty()) null else Ask(now, h24, dayFirst).run { timer(s) ?: alarm(s) ?: day(s) } ?: Sums.answer(s)
        } catch (_: Exception) {
            null // a number too long, a day that does not exist: the model may try
        }
    }

    private val POLITE = Regex("^(?:(?:hey |ok |okay )?scorpion|please|(?:can|could|would|will) you(?: please)?|tell me|do you know|i want you to|hey|ok|okay)[ ,]+")

    private fun tidy(raw: String): String {
        var s = raw.lowercase(Locale.ROOT).replace('\u2019', '\'').replace('\u00a0', ' ').replace('\u202f', ' ').replace(Regex("\\s+"), " ").trim()
        s = s.trimEnd('?', '!', '.', ' ', ',')
        while (true) {
            val t = POLITE.replaceFirst(s, "")
            if (t == s) break
            s = t
        }
        s = s.replace(Regex(",? (?:please|for me|thanks|thank you)$"), "").replace(Regex("\\b([ap])\\.? ?m\\b\\.?"), "$1m")
        return words(s).trim()
    }

    private val SMALL = listOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen", "fourteen",
        "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
    ).withIndex().associate { it.value to it.index }
    private val TENS = listOf("twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety").withIndex().associate { it.value to (it.index + 2) * 10 }
    private val NUMBER_WORD = (SMALL.keys + TENS.keys).joinToString("|")
    private val NUMBER = Regex("\\b(?:$NUMBER_WORD)(?:[ -](?:$NUMBER_WORD|hundred|thousand|million|and(?= (?:$NUMBER_WORD))))*\\b")

    /** Numbers in words become digits ("twenty five" is 25); "ten thirty" stays two numbers. */
    private fun words(s: String): String = NUMBER.replace(s) { m ->
        val out = ArrayList<Long>()
        var total = 0L
        var part = 0L
        var last = Long.MAX_VALUE // the size of the word before: only a smaller one goes on with the same number
        fun flush() {
            if (last != Long.MAX_VALUE) out.add(total + part)
            total = 0
            part = 0
            last = Long.MAX_VALUE
        }
        var and = false
        for (w in m.value.split(' ', '-')) {
            when {
                w == "and" -> {
                    and = true
                    // ("two and three" are two numbers, "two hundred and three" is one.)
                    if (part < 100 && total == 0L) return@replace m.value
                    continue
                }
                w == "hundred" -> {
                    part *= 100
                    last = 100
                }
                w == "thousand" || w == "million" -> {
                    total += part * (if (w == "thousand") 1000 else 1_000_000)
                    part = 0
                    last = 1000
                }
                else -> {
                    val n = (SMALL[w] ?: TENS.getValue(w)).toLong()
                    val fits = last == Long.MAX_VALUE || (last >= 100 && n < last) || (last in 20..90 && n in 1..9)
                    if (!fits) flush()
                    part += n
                    last = if (n == 0L) 1 else n
                }
            }
        }
        flush()
        if (and && out.size > 1) m.value else out.joinToString(" ")
    }

    // ---------------------------------------------------------------- days, times, timers and alarms

    private class Ask(val now: LocalDateTime, val h24: Boolean, val dayFirst: Boolean) {
        val today: LocalDate = now.toLocalDate()

        fun say(t: LocalTime): String = t.format(DateTimeFormatter.ofPattern(if (h24) "HH:mm" else "h:mm a", Locale.ENGLISH))
        fun say(d: LocalDate): String = d.format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.ENGLISH))
        fun count(n: Long, unit: String) = "$n $unit" + if (n == 1L) "" else "s"

        // ---- lengths of time

        private val amount = "(?:\\d+(?:\\.\\d+)?|an?|half an?|a half|a quarter of an|a couple of|a few)"
        private val unit = "(?:hours?|hrs?|h|minutes?|mins?|min|m|seconds?|secs?|sec|s)"
        val length = "$amount[ -]?$unit(?: and a half)?(?:(?:,| and|, and)? $amount ?$unit)*"
        private val piece = Regex("($amount)[ -]?($unit)( and a half)?(?![a-z])")

        fun seconds(s: String): Int? {
            var sum = 0.0
            for (m in piece.findAll(s)) {
                val size = when (m.groupValues[2][0]) {
                    'h' -> 3600
                    'm' -> 60
                    else -> 1
                }
                val n = when (val a = m.groupValues[1]) {
                    "a", "an" -> 1.0
                    "half an", "half a", "a half" -> 0.5
                    "a quarter of an" -> 0.25
                    "a couple of" -> 2.0
                    "a few" -> return null
                    else -> a.toDouble()
                }
                sum += (n + if (m.groupValues[3].isEmpty()) 0.0 else 0.5) * size
            }
            return Math.round(sum).toInt()
        }

        fun lengthText(total: Int): String {
            val parts = listOf(total / 3600 to "hour", total / 60 % 60 to "minute", total % 60 to "second").filter { it.first > 0 }.map { count(it.first.toLong(), it.second) }
            return if (parts.size < 2) parts.joinToString() else parts.dropLast(1).joinToString(", ") + " and " + parts.last()
        }

        private val wantsTimer = listOf(
            Regex("(?:(?:set|start|make|create|give me|put on|begin)(?: up)? )?(?:an? |the |another )?($length) timer(?: (?:for|called|named) (.+))?"),
            Regex("(?:(?:set|start|make|create|give me|put on|begin)(?: up)? )?(?:an? |the |another )?timer (?:for |of |to )?($length)(?: (?:for|called|named) (.+))?"),
            Regex("wake me(?: up)? in ($length)()"),
            Regex("remind me in ($length)(?: (?:to|that|about) (.+))?"),
            Regex("remind me (?:to|that|about) (.+) in ($length)"),
        )

        fun timer(s: String): Result? {
            if (Regex("(?:set|start)(?: up)? (?:a |the )?timer").matches(s)) return Say("For how long? For example: set a timer for 10 minutes.")
            if (Regex("(?:show|cancel|stop|delete|pause|remove|open|how long is left on|how much time is left on|end|clear)(?: me)?(?: my| the| all| all my| all the)? timers?").matches(s)) {
                return Show(false, "Here are your timers, in your phone's clock.")
            }
            for ((i, r) in wantsTimer.withIndex()) {
                val m = r.matchEntire(s) ?: continue
                val (len, what) = if (i == 4) Pair(m.groupValues[2], m.groupValues[1]) else Pair(m.groupValues[1], m.groupValues[2])
                val total = seconds(len) ?: return null
                if (total < 1) return null
                if (total > 24 * 3600) return Say("A timer can be 24 hours at most.")
                val label = what.trim().takeIf { it.isNotEmpty() }?.let { w -> w.take(60).replaceFirstChar { it.uppercase() } } ?: if (i == 2) "Wake up" else null
                val end = now.plusSeconds(total.toLong())
                // (A phone's clock keeps running through a change to or from summer time: only how long it takes is certain then.)
                return Timer(total, label, "Timer set for " + lengthText(total) + (if (label == null) "" else ": $label") + "." + if (total >= 600) " It ends at " + say(end.toLocalTime()) + "." else "")
            }
            return null
        }

        // ---- times of the day

        private val part = "(?: (?:in the |this |tomorrow )?(morning|afternoon|evening)| (?:at )?(night)| (tonight))?"
        val clock = "(?:(noon|midday)|(midnight)|(?:(half past|quarter past|quarter to) )?(\\d{1,2})(?:[:. ]([0-5]\\d))?(?: ?o'?clock)?(?: ?(am|pm))?$part)"

        /** The time a match of [clock] says, the groups counted from [at]; [morning] when an hour without am or pm is in the morning. Null when it is no time. */
        fun time(g: List<String>, at: Int, morning: Boolean): LocalTime? {
            if (g[at].isNotEmpty()) return LocalTime.NOON
            if (g[at + 1].isNotEmpty()) return LocalTime.MIDNIGHT
            var h = g[at + 3].toInt()
            var m = g[at + 4].ifEmpty { "0" }.toInt()
            if (g[at + 2].isNotEmpty() && g[at + 4].isNotEmpty()) return null
            val late = g[at + 5] == "pm" || g[at + 6] == "afternoon" || g[at + 6] == "evening" || g[at + 8].isNotEmpty() || (g[at + 7].isNotEmpty() && h in 5..11)
            val early = g[at + 5] == "am" || g[at + 6] == "morning" || (g[at + 7].isNotEmpty() && (h < 5 || h == 12))
            if (h > 23 || ((g[at + 5].isNotEmpty()) && h !in 1..12)) return null
            when (g[at + 2]) {
                "half past" -> m = 30
                "quarter past" -> m = 15
                "quarter to" -> {
                    m = 45
                    h = if (h == 1) 12 else if (h == 0) 23 else h - 1
                }
            }
            if (late && h < 12) h += 12 else if (early && h == 12) h = 0
            // "At 7", said without more, is the next 7 o'clock that comes (a phone set to 24 hours means what it says).
            if (!late && !early && h in 1..12 && !h24 && !morning) {
                val one = LocalTime.of(h % 12, m)
                val two = LocalTime.of(h % 12 + 12, m)
                return if (now.toLocalTime() < one) one else if (now.toLocalTime() < two) two else one
            }
            return LocalTime.of(h, m)
        }

        private val names = DayOfWeek.values().associateBy { it.name.lowercase() }
        private val dayName = names.keys.joinToString("|")
        private val onDays = "(?: (?:on |every |each |for )?(today|tomorrow|every ?day|daily|(?:the )?weekdays|every weekday|(?:the )?weekends?|(?:$dayName)s?(?:(?:,| and|, and) (?:$dayName)s?)*))?"
        private val wantsAlarm = listOf(
            Regex("(?:set|make|create|add|put on)(?: up)?(?: an?| the| another| my)?(?: ($dayName|daily|weekday|weekend))? alarm(?: clock)?$onDays (?:for |at |to )?$clock$onDays"),
            Regex("alarm$onDays (?:for |at )?$clock$onDays"),
            Regex("(?:set|make|create|add)(?: up)?(?: an?| another)? $clock alarm$onDays"),
            Regex("wake me(?: up)?$onDays (?:at |by )?$clock$onDays"),
        )

        fun alarm(s: String): Result? {
            if (Regex("(?:set|make|create|add)(?: up)? (?:an |the )?alarm(?: clock)?").matches(s)) return Say("For what time? For example: set an alarm for 7 in the morning.")
            if (Regex("(?:show|cancel|stop|delete|remove|turn off|open|what are|what|clear)(?: me)?(?: my| the| all| all my| all the)? alarms?(?: (?:are set|do i have))?").matches(s)) {
                return Show(true, "Here are your alarms, in your phone's clock.")
            }
            for ((i, r) in wantsAlarm.withIndex()) {
                val g = r.matchEntire(s)?.groupValues ?: continue
                // Where the time is, and the days (before it, or after it).
                val at = listOf(3, 2, 1, 2)[i]
                val said = (if (i == 0) listOf(g[1], g[2]) else if (i == 2) emptyList() else listOf(g[1])) + g[at + 9]
                val which = said.filter { it.isNotEmpty() }
                if (which.size > 1) return null
                var on = which.firstOrNull().orEmpty().removePrefix("the ")
                if (on.isEmpty() && s.contains("tomorrow morning")) on = "tomorrow"
                val t = time(g, at, i == 3) ?: return null
                val once = i == 0 && g[1].isEmpty() && !Regex("\\b(?:every|each|days|weekends|" + names.keys.joinToString("|") { it + "s" } + ")\\b").containsMatchIn(s)
                val days: List<DayOfWeek> = when {
                    on.isEmpty() || on == "today" || on == "tomorrow" -> emptyList()
                    on.startsWith("every") && !on.contains("week") || on == "daily" -> DayOfWeek.values().toList()
                    on.contains("weekday") -> DayOfWeek.values().toList().take(5)
                    on.contains("weekend") -> DayOfWeek.values().toList().drop(5)
                    else -> names.filterKeys { Regex("\\b${it}s?\\b").containsMatchIn(on) }.values.toList()
                }
                val next = if (t > now.toLocalTime()) today else today.plusDays(1)
                // The phone's clock takes a time and days that repeat, not a date: one alarm on a later day would go off on the wrong one.
                if ((on == "tomorrow" && next == today) || (on == "today" && next != today)) {
                    return Say(if (on == "today") "It is already past " + say(t) + " today." else "Your phone's clock would ring at " + say(t) + " today, not tomorrow. Ask me again after " + say(t) + ", or set it in the clock yourself.")
                }
                if (days.size == 1 && (once || (i != 0 && !Regex("\\b(?:every|each)\\b|days\\b").containsMatchIn(s))) && next.dayOfWeek != days[0]) {
                    val d = days[0].name.lowercase().replaceFirstChar { it.uppercase() }
                    return Say("Your phone's clock can only take an alarm for the next 24 hours, or one that repeats. For every $d, say: set an alarm for " + say(t) + " every $d.")
                }
                val repeats = !(days.size == 1 && next.dayOfWeek == days[0] && !Regex("\\b(?:every|each)\\b|days\\b").containsMatchIn(s) && !(i == 0 && g[1].isNotEmpty()))
                val list = if (repeats) days else emptyList()
                val whenText = when {
                    list.isEmpty() -> if (next == today) " today" else " tomorrow"
                    list.size == 7 -> " every day"
                    list.size == 5 && DayOfWeek.SATURDAY !in list && DayOfWeek.SUNDAY !in list -> " on weekdays"
                    else -> " every " + list.map { d -> d.name.lowercase().replaceFirstChar { it.uppercase() } }.let { if (it.size < 2) it[0] else it.dropLast(1).joinToString(", ") + " and " + it.last() }
                }
                return Alarm(t.hour, t.minute, list, "Alarm set for " + say(t) + whenText + ".")
            }
            return null
        }

        // ---- days

        private val months = Month.values().flatMap { m -> listOf(m.name.lowercase() to m, m.name.lowercase().take(3) to m) }.toMap() + ("sept" to Month.SEPTEMBER)
        private val month = "(?:" + months.keys.sortedByDescending { it.length }.joinToString("|") + ")"
        private val special = mapOf<String, (Int) -> LocalDate>(
            "christmas" to { y -> LocalDate.of(y, 12, 25) }, "christmas day" to { y -> LocalDate.of(y, 12, 25) }, "xmas" to { y -> LocalDate.of(y, 12, 25) },
            "christmas eve" to { y -> LocalDate.of(y, 12, 24) }, "new year's eve" to { y -> LocalDate.of(y, 12, 31) }, "new years eve" to { y -> LocalDate.of(y, 12, 31) },
            "new year" to { y -> LocalDate.of(y, 1, 1) }, "new year's" to { y -> LocalDate.of(y, 1, 1) }, "new years" to { y -> LocalDate.of(y, 1, 1) },
            "new year's day" to { y -> LocalDate.of(y, 1, 1) }, "new years day" to { y -> LocalDate.of(y, 1, 1) }, "the new year" to { y -> LocalDate.of(y, 1, 1) },
            "valentine's day" to { y -> LocalDate.of(y, 2, 14) }, "valentines day" to { y -> LocalDate.of(y, 2, 14) }, "halloween" to { y -> LocalDate.of(y, 10, 31) },
            "thanksgiving" to { y -> LocalDate.of(y, 11, 1).with(TemporalAdjusters.dayOfWeekInMonth(4, DayOfWeek.THURSDAY)) },
            "easter" to ::easter, "easter sunday" to ::easter, "good friday" to { y -> easter(y).minusDays(2) },
        )
        val date = "(?:today|tomorrow|yesterday|(?:this |next |last )?(?:$dayName)|\\d{4}-\\d{1,2}-\\d{1,2}|\\d{1,2}[/.]\\d{1,2}(?:[/.]\\d{4})?|" +
            "(?:the )?\\d{1,2}(?:st|nd|rd|th)?(?: of)? $month(?:,? \\d{4})?|$month (?:the )?\\d{1,2}(?:st|nd|rd|th)?(?:,? \\d{4})?|" +
            "(?:" + special.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) } + ")(?: (?:this year|next year|\\d{4}))?)"

        private fun easter(y: Int): LocalDate {
            val a = y % 19
            val b = y / 100
            val c = y % 100
            val h = (19 * a + b - b / 4 - (b - (b + 8) / 25 + 1) / 3 + 15) % 30
            val l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7
            val m = (a + 11 * h + 22 * l) / 451
            val n = h + l - 7 * m + 114
            return LocalDate.of(y, n / 31, n % 31 + 1)
        }

        /** The day a text names. Without a year it is the next one, or with [past] the last one there was. */
        fun find(s: String, past: Boolean = false): LocalDate? {
            when (s) {
                "today" -> return today
                "tomorrow" -> return today.plusDays(1)
                "yesterday" -> return today.minusDays(1)
            }
            fun near(of: (Int) -> LocalDate): LocalDate {
                val d = of(today.year)
                return if (past) (if (d > today) of(today.year - 1) else d) else if (d < today) of(today.year + 1) else d
            }
            names[s.substringAfterLast(' ')]?.let { d ->
                return if (past || s.startsWith("last ")) today.with(TemporalAdjusters.previous(d)) else today.with(TemporalAdjusters.next(d))
            }
            for ((k, f) in special) {
                if (s == k) return near(f)
                if (s.startsWith("$k ")) when (val y = s.removePrefix("$k ")) {
                    "this year" -> return f(today.year)
                    "next year" -> return f(today.year + 1)
                    else -> y.toIntOrNull()?.let { return f(it) }
                }
            }
            Regex("(\\d{4})-(\\d{1,2})-(\\d{1,2})").matchEntire(s)?.destructured?.let { (y, m, d) -> return LocalDate.of(y.toInt(), m.toInt(), d.toInt()) }
            Regex("(\\d{1,2})[/.](\\d{1,2})(?:[/.](\\d{4}))?").matchEntire(s)?.destructured?.let { (a, b, y) ->
                val first = if (a.toInt() > 12) true else if (b.toInt() > 12) false else dayFirst || s.contains('.')
                val d = if (first) a.toInt() else b.toInt()
                val m = if (first) b.toInt() else a.toInt()
                return if (y.isEmpty()) near { LocalDate.of(it, m, d) } else LocalDate.of(y.toInt(), m, d)
            }
            val name = Regex("\\b$month\\b").find(s)?.value ?: return null
            val n = Regex("\\d+").findAll(s).map { it.value.toInt() }.toList()
            val m = months.getValue(name)
            return if (n.size > 1) LocalDate.of(n[1], m, n[0]) else near { LocalDate.of(it, m, n[0]) }
        }

        private fun away(d: LocalDate): String {
            val n = ChronoUnit.DAYS.between(today, d)
            return when (n) {
                0L -> "That is today."
                1L -> "That is tomorrow."
                -1L -> "That was yesterday."
                else -> if (n > 0) "That is in " + count(n, "day") + "." else "That was " + count(-n, "day") + " ago."
            }
        }

        private fun named(s: String, d: LocalDate): String {
            val name = special.keys.sortedByDescending { it.length }.firstOrNull { s == it || s.startsWith("$it ") } ?: return say(d)
            return name.split(' ').joinToString(" ") { w -> if (w == "the") w else w.replaceFirstChar { it.uppercase() } } + ", " + say(d)
        }

        private fun shift(n: Long, unit: String): LocalDate = when (unit[0]) {
            'd' -> today.plusDays(n)
            'w' -> today.plusWeeks(n)
            'm' -> today.plusMonths(n)
            else -> today.plusYears(n)
        }

        fun day(s: String): Result? {
            if (Regex("(?:what time is it|what's the time|what is the time|whats the time|the time|time|what time it is|what is the current time|what's the current time|current time)(?: now| right now)?").matches(s)) return Say("It is " + say(now.toLocalTime()) + ".")
            if (Regex("(?:what(?:'s| is|s)?(?: the)?(?: current)? (?:day|date)(?: is it| it is| is today)?(?: today| now)?|what(?:'s| is|s) today(?:'s|s)? (?:date|day)|what(?:'s| is) today|what day of the week is it(?: today)?|today's date|what(?:'s| is|s) the date(?: and time)?(?: today)?)").matches(s)) {
                return Say("Today is " + say(today) + "." + if (s.contains("and time")) " It is " + say(now.toLocalTime()) + "." else "")
            }
            Regex("what (?:day|date|day of the week)(?: of the week)? (is|was|will be|will it be|is it)(?: it)?(?: on)? ($date)(?: be| on| fall on)?").matchEntire(s)?.destructured?.let { (verb, d) ->
                val day = find(d, verb == "was") ?: return null
                return Say(named(d, day) + ". " + away(day))
            }
            Regex("when (?:is|was|will) ($date)(?: be)?").matchEntire(s)?.destructured?.let { (d) ->
                val day = find(d, s.startsWith("when was")) ?: return null
                return Say(named(d, day) + ". " + away(day))
            }
            Regex("(?:how (?:many days|many weeks|long)(?: is it| are there| is there| are left| left| do we have| to go)?|days|weeks)(?: left)? (?:until|till|til|to|before) ($date)").matchEntire(s)?.destructured?.let { (d) ->
                val day = find(d) ?: return null
                return Say(until(day, named(d, day), s.contains("week")))
            }
            Regex("how many (days|weeks)(?: is it| has it been| have passed| ago)? (?:since|was|from) ($date)").matchEntire(s)?.destructured?.let { (u, d) ->
                val day = find(d, true) ?: return null
                val n = ChronoUnit.DAYS.between(day, today)
                if (n < 0) return Say(until(day, named(d, day), u == "weeks"))
                return Say(count(n, "day") + weeks(n, u == "weeks") + " since " + named(d, day) + ".")
            }
            Regex("how (?:many days|many weeks|long)(?: is it| are there| is there)? (?:between|from) ($date) (?:and|to|until|till) ($date)").matchEntire(s)?.destructured?.let { (a, b) ->
                val x = find(a) ?: return null
                var y = find(b) ?: return null
                if (y < x && !Regex("\\d{4}").containsMatchIn(b)) y = y.plusYears(1)
                val n = Math.abs(ChronoUnit.DAYS.between(x, y))
                return Say(count(n, "day") + weeks(n, s.contains("week")) + " between " + say(x) + " and " + say(y) + ".")
            }
            val span = "(\\d{1,5}|an?) (days?|weeks?|months?|years?)"
            Regex("(?:what(?:'s| is| will be| was)?(?: the)? (?:day|date)(?: of the week)?(?: is it| will it be| is| was it| was| would it be)? )(?:in $span(?: from now| from today|'s? time)?|$span (from now|from today|after today|ago|before today))").matchEntire(s)?.groupValues?.let { g ->
                val back = g[5] == "ago" || g[5] == "before today"
                val n = (g[1] + g[3]).let { if (it.startsWith("a")) 1L else it.toLong() }
                val unit = (g[2] + g[4]).trimEnd('s')
                val d = shift(if (back) -n else n, unit)
                return Say(say(d) + ". That " + (if (back) "was " + count(n, unit) + " ago." else "is " + count(n, unit) + " from today."))
            }
            Regex("how old (?:am i|is (?:someone|somebody|a person)|would i be|is (?:he|she)|are they)(?:,? (?:if|who))?(?: i| he| she| they)?(?: was| were| is| am)? born on ($date)").matchEntire(s)?.destructured?.let { (d) ->
                val born = find(d, true) ?: return null
                if (!Regex("\\d{4}").containsMatchIn(d) || born > today) return null
                return Say(count(Period.between(born, today).years.toLong(), "year") + " old, born on " + say(born) + ".")
            }
            Regex("how (?:long|many (?:hours|minutes))(?: is it| are there| is there| left)? (?:until|till|til|to|before) $clock").matchEntire(s)?.groupValues?.let { g ->
                val t = time(g, 1, false) ?: return null
                var end = today.atTime(t)
                if (end <= now) end = end.plusDays(1)
                val minutes = (Duration.between(now, end).seconds + 59) / 60
                return Say(lengthText((minutes * 60).toInt()) + " until " + say(t) + (if (end.toLocalDate() == today) "" else " tomorrow") + ".")
            }
            return null
        }

        private fun weeks(n: Long, asked: Boolean): String =
            if ((asked || n >= 14) && n >= 7) " (" + count(n / 7, "week") + (if (n % 7 > 0) " and " + count(n % 7, "day") else "") + ")" else ""

        private fun until(day: LocalDate, name: String, asked: Boolean): String {
            val n = ChronoUnit.DAYS.between(today, day)
            return when {
                n == 0L -> "That is today: $name."
                n < 0 -> "That was " + count(-n, "day") + " ago: $name."
                else -> count(n, "day") + weeks(n, asked) + " until $name."
            }
        }
    }

    // ---------------------------------------------------------------- sums

    private object Sums {
        private val ASKED = Regex("^(?:what(?:'s| is|s| does)|calculate|compute|work out|how much is|how much|solve|evaluate|add up|count up)(?: the (?:sum|result|answer)(?: of| to)?)?\\s+")

        fun answer(text: String): Result? {
            var s = text.trimEnd('=', ' ')
            val asked = ASKED.containsMatchIn(s)
            s = ASKED.replaceFirst(s, "").removeSuffix(" equal").removeSuffix(" equal to").removeSuffix(" equals").removeSuffix(" make")
            s = s.replace(Regex("(?<=\\d),(?=\\d{3}(?:\\D|$))"), "")
            if (Regex("\\d,\\d").containsMatchIn(s)) return null // a comma for the decimals, or a list: not certain
            tip(s)?.let { return it }
            // Numbers that only look like a sum: 24/7, a date, a telephone number.
            if (Regex("[\\d-]+(?:/\\d+)+|\\d+(?:-\\d+)+").matches(s) && !Regex("^(?:calculate|compute|work out|solve|evaluate)").containsMatchIn(text) && !text.endsWith("=")) return null
            val money = Regex("[$\u20ac\u00a3]").findAll(s).map { it.value }.toSet()
            if (money.size > 1) return null
            s = s.replace(Regex("[$\u20ac\u00a3](?=\\d)"), "").replace(Regex("(?<=\\d) (?:dollars|euros|pounds)\\b"), "")
            s = s.replace("divided by", "/").replace("multiplied by", "*").replace("to the power of", "^").replace("**", "^").replace("raised to", "^")
                .replace(Regex("\\bplus\\b"), "+").replace(Regex("\\bminus\\b"), "-").replace(Regex("\\b(?:times|x)\\b|(?<=\\d)x(?=\\d)|[\u00d7\u22c5\u00b7]"), "*").replace(Regex("\\bover\\b|\u00f7"), "/")
                .replace('\u2212', '-').replace('\u2013', '-').replace(Regex("\\bsquared\\b|\u00b2"), "^2").replace(Regex("\\bcubed\\b|\u00b3"), "^3")
                .replace(Regex("(?:the )?square root of|\\bsqrt\\b"), "\u221a").replace(Regex(" ?(?:percent|per cent)\\b"), "%").replace(Regex("% of (?=[\\d(\u221a])"), "% * ")
            if (!Regex("[\\d.+\\-*/^%()\u221a ]+").matches(s) || !s.any { it.isDigit() } || !Regex("[+*/^%\u221a]|\\d ?- ?[\\d(]").containsMatchIn(s)) return null
            if (Regex("\\d \\d").containsMatchIn(s)) return null
            if (Regex("\\d+%").matches(s.trim())) return null
            val p = Parser(s.replace(" ", ""))
            val v = try { p.all() } catch (_: ZeroException) { return Say("Dividing by zero has no answer.") } catch (_: RootException) { return Say("There is no ordinary number that is the square root of a negative number.") } ?: return null
            if (!asked && !p.used) return null
            val shown = s.replace(Regex("% \\* "), "% of ").replace("*", " \u00d7 ").replace("/", " \u00f7 ").replace(Regex("(?<=[\\d)%])\\s*([+-])"), " $1 ").replace(Regex("\u221a\\s*"), "\u221a").replace(Regex(" ?\\^ ?"), "^")
                .replace(Regex("\\^2(?!\\d)"), "\u00b2").replace(Regex("\\^3(?!\\d)"), "\u00b3").replace(Regex("\\s+"), " ").replace("( ", "(").replace(" )", ")").trim()
            val sign = money.firstOrNull()
            val exact = round(v)
            return Say(Regex("\\d{4,}(?![\\d.]*[.]\\d)").replace(shown) { group(it.value) } + (if (exact.second) " = " else " is about ") + (if (sign == null) number(exact.first) else cash(sign, v)))
        }

        /** "20% tip on $45": the tip, and what is paid in all. */
        private fun tip(s: String): Result? {
            Regex("(?:an? |the )?(\\d+(?:\\.\\d+)?) ?(?:%|percent) tip (?:on|for|of) ([$\u20ac\u00a3]?)(\\d+(?:\\.\\d+)?)(?: (?:dollars|euros|pounds))?").matchEntire(s)?.destructured?.let { (p, sign, of) ->
                val t = BigDecimal(of) * BigDecimal(p).movePointLeft(2)
                return Say("The tip is " + cash(sign, t) + ", so " + cash(sign, BigDecimal(of) + t.setScale(2, RoundingMode.HALF_UP)) + " in all.")
            }
            Regex("(\\d+(?:\\.\\d+)?) ?(?:%|percent) off(?: of)? ([$\u20ac\u00a3]?)(\\d+(?:\\.\\d+)?)(?: (?:dollars|euros|pounds))?").matchEntire(s)?.destructured?.let { (p, sign, of) ->
                val off = BigDecimal(of) * BigDecimal(p).movePointLeft(2)
                return Say(cash(sign, BigDecimal(of) - off) + ". That is " + cash(sign, off) + " less.")
            }
            return null
        }

        private fun cash(sign: String, v: BigDecimal): String {
            val r = v.setScale(2, RoundingMode.HALF_UP)
            return (if (r.signum() < 0) "-" else "") + sign + number(r.abs(), if (r.stripTrailingZeros().scale() <= 0) 0 else 2)
        }

        private fun round(v: BigDecimal): Pair<BigDecimal, Boolean> {
            val s = v.stripTrailingZeros()
            if (s.scale() <= 8) return Pair(s, true)
            // Something small keeps its first digits, not only zeros.
            val r = if (v.abs() < BigDecimal("0.001")) v.round(MathContext(4)) else v.setScale(6, RoundingMode.HALF_UP)
            return Pair(r.stripTrailingZeros(), false)
        }

        private fun number(v: BigDecimal, places: Int? = null): String {
            val s = (if (places == null) v else v.setScale(places)).toPlainString()
            val whole = s.substringBefore('.')
            return group(whole) + if (s.contains('.')) "." + s.substringAfter('.') else ""
        }

        private fun group(s: String): String {
            val minus = s.startsWith("-")
            return (if (minus) "-" else "") + s.removePrefix("-").reversed().chunked(3).joinToString(",").reversed()
        }
    }

    private class ZeroException : Exception()
    private class RootException : Exception()

    /** Works out a sum with the usual order: powers, then times and divide, then plus and minus. "50 + 10%" adds a tenth, as a calculator does. */
    private class Parser(private val s: String) {
        private var i = 0
        private val exactly = MathContext(40)
        var used = false // whether anything was worked out

        fun all(): BigDecimal? = sum().first.takeIf { i == s.length && (it.signum() == 0 || it.precision() - it.scale() in -12..40) }

        private fun next() = s.getOrNull(i)

        private fun bad(): Nothing = throw NumberFormatException()

        private fun sum(): Pair<BigDecimal, Boolean> {
            var (v, percent) = product()
            while (next() == '+' || next() == '-') {
                val plus = s[i++] == '+'
                var (w, p) = product()
                if (p) w = v.multiply(w, exactly)
                v = if (plus) v.add(w, exactly) else v.subtract(w, exactly)
                percent = false
                used = true
            }
            return Pair(v, percent)
        }

        /** The value, and whether it was a percentage by itself. */
        private fun product(): Pair<BigDecimal, Boolean> {
            var (v, percent) = signed()
            while (true) {
                val c = next()
                if (c == '*' || c == '/') i++ else if (c != '(' && c != '\u221a') return Pair(v, percent)
                val w = signed().first
                if (c == '/') {
                    if (w.signum() == 0) throw ZeroException()
                    v = v.divide(w, exactly)
                } else {
                    v = v.multiply(w, exactly)
                }
                percent = false
                used = true
            }
        }

        private fun signed(): Pair<BigDecimal, Boolean> {
            if (next() == '-') {
                i++
                return signed().let { Pair(it.first.negate(), it.second) }
            }
            return power()
        }

        private fun power(): Pair<BigDecimal, Boolean> {
            var v = atom()
            if (next() == '^') {
                i++
                val minus = next() == '-'
                if (minus) i++
                val e = power().first
                val n = try { e.intValueExact() } catch (_: ArithmeticException) { bad() }
                if (n > 400) bad()
                v = v.pow(n, exactly)
                if (minus) {
                    if (v.signum() == 0) throw ZeroException()
                    v = BigDecimal.ONE.divide(v, exactly)
                }
                used = true
            }
            if (next() == '%') {
                i++
                return Pair(v.movePointLeft(2), true)
            }
            return Pair(v, false)
        }

        private fun atom(): BigDecimal {
            when (next()) {
                '(' -> {
                    i++
                    val v = sum().first
                    if (next() != ')') bad()
                    i++
                    return v
                }
                '\u221a' -> {
                    i++
                    val v = atom()
                    if (v.signum() < 0) throw RootException()
                    used = true
                    return v.sqrtOf()
                }
            }
            val from = i
            while (next()?.let { it.isDigit() || it == '.' } == true) i++
            return BigDecimal(s.substring(from, i)) // (nothing there, or two points: not a number, and it is thrown)
        }

        /** (Android has BigDecimal.sqrt only from version 13 on.) */
        private fun BigDecimal.sqrtOf(): BigDecimal {
            if (signum() == 0) return BigDecimal.ZERO
            var x = BigDecimal(Math.sqrt(toDouble()))
            if (x.signum() == 0) bad()
            repeat(4) { x = x.add(divide(x, exactly), exactly).divide(BigDecimal(2), exactly) }
            val r = x.setScale(12, RoundingMode.HALF_UP).stripTrailingZeros()
            return if (r.multiply(r).compareTo(this) == 0) r else x
        }
    }
}
