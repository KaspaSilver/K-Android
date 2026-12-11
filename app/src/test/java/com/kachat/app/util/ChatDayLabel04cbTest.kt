package com.kachat.app.util

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.Calendar
import java.util.Locale

/** iOS 04cbe8d9: older dates show the year, and a room's day divider is Today / Yesterday / that label. */
class ChatDayLabel04cbTest {
    private lateinit var savedLocale: Locale

    @Before fun setUp() {
        savedLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
    }

    @After fun tearDown() = Locale.setDefault(savedLocale)

    private fun at(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        Calendar.getInstance().apply { clear(); set(year, month, day, hour, 0) }.timeInMillis

    @Test
    fun `this year reads month and day, another year adds the year`() {
        val now = at(2026, Calendar.DECEMBER, 11)
        assertEquals("Mar 4", ChatTimeFormat.chatDayLabel(at(2026, Calendar.MARCH, 4), now))
        assertEquals("Dec 31, 2025", ChatTimeFormat.chatDayLabel(at(2025, Calendar.DECEMBER, 31), now))
        assertEquals("Dec 31, 1969", ChatTimeFormat.chatDayLabel(at(1969, Calendar.DECEMBER, 31), now))
    }

    @Test
    fun `a room's divider is Today, Yesterday, then the day label`() {
        val now = System.currentTimeMillis()
        assertEquals("Today", ChatTimeFormat.roomDateDivider(now, "Today", "Yesterday"))
        assertEquals("Yesterday", ChatTimeFormat.roomDateDivider(now - 24L * 60 * 60 * 1000, "Today", "Yesterday"))
        val lastYear = Calendar.getInstance().apply { add(Calendar.YEAR, -1); set(Calendar.MONTH, Calendar.JUNE); set(Calendar.DAY_OF_MONTH, 2) }
        assertEquals("Jun 2, ${lastYear.get(Calendar.YEAR)}", ChatTimeFormat.roomDateDivider(lastYear.timeInMillis, "Today", "Yesterday"))
    }
}
