package com.kachat.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The glue iOS puts between a date and its time, taken from the locale's long date-time pattern. */
class IosDateTextTest {
    @Test
    fun `the glue is what sits between the long date and the short time`() {
        assertEquals(" 'at' ", IosDateText.atGlue("MMMM d, y 'at' h:mm a", "MMMM d, y", "h:mm a"))
        assertEquals(" ", IosDateText.atGlue("d MMMM y HH:mm", "d MMMM y", "HH:mm"))
    }

    @Test
    fun `a pattern that isn't the date then the time gives no glue`() {
        assertNull(IosDateText.atGlue("h:mm a 'on' MMMM d, y", "MMMM d, y", "h:mm a"))
        assertNull(IosDateText.atGlue("MMMM d, yh:mm a", "MMMM d, y", "h:mm a"))
    }
}
