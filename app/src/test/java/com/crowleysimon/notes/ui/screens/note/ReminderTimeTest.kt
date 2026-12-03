package com.crowleysimon.notes.ui.screens.note

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class ReminderTimeTest {
    @Test
    fun `reminder time is formatted in English with the year`() {
        val at = Instant.parse("2026-09-11T10:00:00Z").toEpochMilli()

        assertEquals("Fri 11 Sep 2026, 10:00", formatReminderTime(at, ZoneId.of("UTC")))
    }
}
