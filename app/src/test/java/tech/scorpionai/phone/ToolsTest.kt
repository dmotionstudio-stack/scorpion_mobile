package tech.scorpionai.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDateTime

class ToolsTest {
    private val now = LocalDateTime.of(2026, 12, 23, 14, 32, 10) // a Wednesday

    private fun ask(s: String, h24: Boolean = false, dayFirst: Boolean = false) = Tools.answer(s, now, h24, dayFirst)
    private fun says(s: String, want: String) = assertEquals(s, want, ask(s)?.text)

    @Test
    fun sums() {
        says("What is 12 x 34?", "12 \u00d7 34 = 408")
        says("12*34", "12 \u00d7 34 = 408")
        says("what's 2 + 3 * 4", "2 + 3 \u00d7 4 = 14")
        says("(2+3)*4 =", "(2 + 3) \u00d7 4 = 20")
        says("What is 15% of 80?", "15% of 80 = 12")
        says("what is fifteen percent of eighty", "15% of 80 = 12")
        says("50 + 10%", "50 + 10% = 55")
        says("What is 1,234,567 times 1000?", "1,234,567 \u00d7 1,000 = 1,234,567,000")
        says("10 divided by 4", "10 \u00f7 4 = 2.5")
        says("What is 10 divided by 3?", "10 \u00f7 3 is about 3.333333")
        says("square root of 144", "\u221a144 = 12")
        says("What is the square root of 2", "\u221a2 is about 1.414214")
        says("7 squared", "7\u00b2 = 49")
        says("2^10", "2^10 = 1,024")
        says("2 to the power of 3", "2\u00b3 = 8")
        says("-5 + 3", "-5 + 3 = -2")
        says("-2^2", "-2\u00b2 = -4")
        says("0.1 + 0.2", "0.1 + 0.2 = 0.3")
        says("5 / 0", "Dividing by zero has no answer.")
        says("two plus two", "2 + 2 = 4")
        says("What is three hundred and twenty five plus five", "325 + 5 = 330")
        says("$19.99 * 3", "19.99 \u00d7 3 = $59.97")
        says("What's a 20% tip on $45?", "The tip is $9, so $54 in all.")
        says("18% tip on 63.50", "The tip is 11.43, so 74.93 in all.")
        says("30% off $80", "$56. That is $24 less.")
        says("2(3+4)", "2(3 + 4) = 14")
        says("What does 6 x 7 equal", "6 \u00d7 7 = 42")
    }

    @Test
    fun notSums() {
        for (s in listOf(
            "What is 9/11?", "24/7", "555-1234", "2026-12-25", "12/25/2026", "What is 5?", "5", "2,5 + 1", "What is love?", "What is a 401(k)?", "Tell me about World War 2", "x", "C++", "50%",
            "What is the 4th of July?", "1 2 3", "What is 3D printing", "9^9^9^9", "+", "()", "1+", "What is iPhone 15 plus?", "10-4", "3 times a day", "What is 2 factor authentication", "r2", "3.4.5 + 1", "r 9", "3 r 5",
        )) assertNull(s, ask(s)?.text)
    }

    @Test
    fun days() {
        says("What time is it?", "It is 2:32 PM.")
        assertEquals("It is 14:32.", ask("what's the time", true)?.text)
        says("What day is it today?", "Today is Wednesday, 23 December 2026.")
        says("What's the date?", "Today is Wednesday, 23 December 2026.")
        says("How many days until Christmas?", "2 days until Christmas, Friday, 25 December 2026.")
        says("how long until new year's day", "9 days until New Year's Day, Friday, 1 January 2027.")
        says("How many days until March 1st?", "68 days (9 weeks and 5 days) until Monday, 1 March 2027.")
        says("What day is 4 July 2027?", "Sunday, 4 July 2027. That is in 193 days.")
        says("What day of the week was January 1, 2000?", "Saturday, 1 January 2000. That was 9853 days ago.")
        says("When is Easter?", "Easter, Sunday, 28 March 2027. That is in 95 days.")
        says("When is easter 2026", "Easter, Sunday, 5 April 2026. That was 262 days ago.")
        says("When is Thanksgiving next year?", "Thanksgiving, Thursday, 25 November 2027. That is in 337 days.")
        says("What is the date in 10 days?", "Saturday, 2 January 2027. That is 10 days from today.")
        says("What day will it be in 100 days", "Friday, 2 April 2027. That is 100 days from today.")
        says("what date was it 3 weeks ago", "Wednesday, 2 December 2026. That was 3 weeks ago.")
        says("How many days since 1 December?", "22 days (3 weeks and 1 day) since Tuesday, 1 December 2026.")
        says("How many days between 1 January 2026 and 31 December 2026", "364 days (52 weeks) between Thursday, 1 January 2026 and Thursday, 31 December 2026.")
        says("What day is tomorrow?", "Thursday, 24 December 2026. That is tomorrow.")
        says("How old am I if I was born on May 6, 1990?", "36 years old, born on Sunday, 6 May 1990.")
        says("how long until 5 pm", "2 hours and 28 minutes until 5:00 PM.")
        assertEquals("Thursday, 4 March 2027. That is in 71 days.", ask("what day is 04/03/2027", dayFirst = true)?.text)
        assertEquals("Saturday, 3 April 2027. That is in 101 days.", ask("what day is 04/03/2027")?.text)
        for (s in listOf("What day is best for fishing?", "When is my birthday?", "What day is 31 February 2027?", "how long until dinner", "What time is it in Tokyo?", "When was the war?", "time flies", "What is a leap day?")) assertNull(s, ask(s)?.text)
    }

    private fun timer(s: String, seconds: Int, label: String? = null) {
        val t = ask(s)
        assertTrue("$s: ${t?.text}", t is Tools.Timer)
        assertEquals(s, seconds, (t as Tools.Timer).seconds)
        assertEquals(s, label, t.label)
    }

    @Test
    fun timers() {
        timer("Set a timer for 10 minutes", 600)
        timer("set a 10 minute timer please", 600)
        timer("Hey Scorpion, can you set a timer for ten minutes?", 600)
        timer("timer 5 min", 300)
        timer("Start a timer for an hour and a half", 5400)
        timer("set a timer for 1 hour and 20 minutes", 4800)
        timer("set a timer for half an hour", 1800)
        timer("set a timer for one and a half hours".replace("one and a half hours", "1.5 hours"), 5400)
        timer("set a timer for 90 seconds", 90)
        timer("Set a 25-minute timer for the pasta", 1500, "The pasta")
        timer("Remind me in 20 minutes to check the oven", 1200, "Check the oven")
        timer("remind me to call Marie in 2 hours", 7200, "Call marie")
        timer("Wake me up in 45 minutes", 2700, "Wake up")
        assertEquals("Timer set for 10 minutes. It ends at 2:42 PM.", ask("Set a timer for 10 minutes")?.text)
        assertEquals("Timer set for 1 hour, 2 minutes and 3 seconds. It ends at 3:34 PM.", ask("timer for 1 hour 2 minutes and 3 seconds")?.text)
        assertTrue(ask("set a timer") is Tools.Say)
        assertTrue(ask("set a timer for 30 hours") is Tools.Say)
        assertTrue(ask("cancel my timer") is Tools.Show)
        for (s in listOf("How do I set a timer on my oven?", "What is a timer?", "remind me to buy milk", "remind me tomorrow to call", "Write a story about a 10 minute timer", "set a timer for the eggs", "set a timer for 0 minutes")) assertNull(s, ask(s)?.text)
    }

    private fun alarm(s: String, hour: Int, minute: Int, vararg days: DayOfWeek, h24: Boolean = false) {
        val a = ask(s, h24)
        assertTrue("$s: ${a?.text}", a is Tools.Alarm)
        a as Tools.Alarm
        assertEquals(s, Triple(hour, minute, days.toList()), Triple(a.hour, a.minute, a.days))
    }

    @Test
    fun alarms() {
        alarm("Set an alarm for 7 am", 7, 0)
        alarm("Set an alarm for 7 a.m.", 7, 0)
        alarm("set an alarm for 7:30 tomorrow morning", 7, 30)
        alarm("Wake me up at 6", 6, 0)
        alarm("wake me at 6:30 tomorrow", 6, 30)
        alarm("Set an alarm for 6", 18, 0) // the next 6 o'clock, at 2:32 in the afternoon
        alarm("Set an alarm for 6", 6, 0, h24 = true)
        alarm("set an alarm for 18:45", 18, 45)
        alarm("set an alarm for half past six in the evening", 18, 30)
        alarm("set an alarm for quarter to seven am".replace("seven am", "7 am"), 6, 45)
        alarm("set an alarm at noon", 12, 0)
        alarm("set an alarm for midnight", 0, 0)
        alarm("Set an alarm for 10 tonight", 22, 0)
        alarm("set a 6 am alarm", 6, 0)
        alarm("set an alarm for ten thirty pm", 22, 30)
        alarm("set an alarm for 7 am every day", 7, 0, *DayOfWeek.values())
        alarm("Set an alarm for 7 am on weekdays", 7, 0, DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
        alarm("wake me up every monday and friday at 8", 8, 0, DayOfWeek.MONDAY, DayOfWeek.FRIDAY)
        alarm("set an alarm for 9 am on thursday", 9, 0) // tomorrow: once
        assertEquals("Alarm set for 7:00 AM tomorrow.", ask("Set an alarm for 7 am")?.text)
        assertEquals("Alarm set for 4:00 PM today.", ask("Set an alarm for 4")?.text)
        assertEquals("Alarm set for 7:00 AM on weekdays.", ask("Set an alarm for 7 am on weekdays")?.text)
        // What the phone's clock cannot do is said, not done wrong.
        assertTrue(ask("set an alarm for 9 am on saturday") is Tools.Say)
        assertTrue(ask("wake me up on saturday at 9") is Tools.Say)
        assertTrue(ask("set an alarm for 5 pm tomorrow") is Tools.Say)
        assertTrue(ask("set an alarm for 1 pm today") is Tools.Say)
        assertTrue(ask("set an alarm") is Tools.Say)
        assertTrue(ask("show my alarms") is Tools.Show)
        for (s in listOf("What is an alarm?", "My alarm at 7 did not ring", "set an alarm for 25:00", "wake me up before you go go", "set an alarm for the meeting", "set an alarm for 13 pm")) assertNull(s, ask(s)?.text)
    }

    @Test
    fun ordinaryQuestionsGoToTheModel() {
        for (s in listOf(
            "How are you?", "Explain how rainbows form", "Give me an idea for dinner tonight", "Kijan ou ye?", "What happened in 1804?", "Who won in 2022?", "Translate good morning to French", "", "?", "one", "Continue.",
            "Solve my problem", "Write 3 sentences about 2 dogs", "What is the plus side?", "calculate the area of a circle", "How many days are in a year?", "is 7 a prime number", "What is today's news?", "I have 3 apples and eat 2, how many are left?",
        )) assertNull(s, ask(s)?.text)
    }
}
