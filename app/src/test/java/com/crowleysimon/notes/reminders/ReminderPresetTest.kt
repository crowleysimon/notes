package com.crowleysimon.notes.reminders

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class ReminderPresetTest {
    private val utc = ZoneId.of("UTC")

    @Test
    fun `in one hour adds one hour`() {
        val now = ZonedDateTime.of(2026, 9, 11, 10, 0, 0, 0, utc)
        assertEquals(
            ZonedDateTime.of(2026, 9, 11, 11, 0, 0, 0, utc),
            ReminderPreset.InOneHour.resolve(now),
        )
    }

    @Test
    fun `tonight before six is today at six`() {
        val now = ZonedDateTime.of(2026, 9, 11, 15, 30, 0, 0, utc)
        assertEquals(
            ZonedDateTime.of(2026, 9, 11, 18, 0, 0, 0, utc),
            ReminderPreset.Tonight.resolve(now),
        )
    }

    @Test
    fun `tonight after six is tomorrow at six`() {
        val now = ZonedDateTime.of(2026, 9, 11, 19, 0, 0, 0, utc)
        assertEquals(
            ZonedDateTime.of(2026, 9, 12, 18, 0, 0, 0, utc),
            ReminderPreset.Tonight.resolve(now),
        )
    }

    @Test
    fun `tomorrow morning is next calendar day at nine`() {
        val now = ZonedDateTime.of(2026, 9, 11, 23, 30, 0, 0, utc)
        assertEquals(
            ZonedDateTime.of(2026, 9, 12, 9, 0, 0, 0, utc),
            ReminderPreset.TomorrowMorning.resolve(now),
        )
    }

    @Test
    fun `custom has no automatic resolution`() {
        val now = ZonedDateTime.of(2026, 9, 11, 10, 0, 0, 0, utc)
        assertEquals(null, ReminderPreset.Custom.resolve(now))
    }
}
