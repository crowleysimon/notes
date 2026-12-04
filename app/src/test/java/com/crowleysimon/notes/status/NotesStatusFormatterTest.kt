package com.crowleysimon.notes.status

import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotesStatusFormatterTest {
    private val zone = ZoneId.of("UTC")
    // Tuesday 2026-09-15 10:00 UTC
    private val now = ZonedDateTime.of(2026, 9, 15, 10, 0, 0, 0, zone)

    @Test
    fun `returns null when there are no active reminders`() {
        val snapshot = NotesStatusFormatter.format(
            reminders = emptyList(),
            nowEpochMs = now.toInstant().toEpochMilli(),
            zone = zone,
            locale = Locale.US,
        )
        assertNull(snapshot)
    }

    @Test
    fun `formats same-day reminder with title and 24-hour time`() {
        val due = now.withHour(14).withMinute(0).toInstant().toEpochMilli()
        val snapshot = NotesStatusFormatter.format(
            reminders = listOf(ActiveReminder(title = "Call vet", dueEpochMs = due)),
            nowEpochMs = now.toInstant().toEpochMilli(),
            zone = zone,
            locale = Locale.US,
        )
        assertEquals(
            NotesStatusSnapshot(
                text = "Call vet 14:00",
                dueEpochMs = due,
                title = "Call vet",
            ),
            snapshot,
        )
    }

    @Test
    fun `formats different-day reminder with short weekday and time`() {
        // Thursday 2026-09-17 14:00 UTC
        val due = now.plusDays(2).withHour(14).withMinute(0).toInstant().toEpochMilli()
        val snapshot = NotesStatusFormatter.format(
            reminders = listOf(ActiveReminder(title = "Call vet", dueEpochMs = due)),
            nowEpochMs = now.toInstant().toEpochMilli(),
            zone = zone,
            locale = Locale.US,
        )
        assertEquals(
            NotesStatusSnapshot(
                text = "Call vet Thu 14:00",
                dueEpochMs = due,
                title = "Call vet",
            ),
            snapshot,
        )
    }

    @Test
    fun `picks earliest active reminder including overdue unacknowledged ones`() {
        val overdue = now.minusHours(1).toInstant().toEpochMilli() // 09:00
        val soon = now.plusHours(2).toInstant().toEpochMilli() // 12:00
        val later = now.plusDays(1).toInstant().toEpochMilli()

        val snapshot = NotesStatusFormatter.format(
            reminders = listOf(
                ActiveReminder(title = "Later task", dueEpochMs = later),
                ActiveReminder(title = "Overdue task", dueEpochMs = overdue),
                ActiveReminder(title = "Soon task", dueEpochMs = soon),
            ),
            nowEpochMs = now.toInstant().toEpochMilli(),
            zone = zone,
            locale = Locale.US,
        )
        assertEquals("Overdue task 09:00", snapshot?.text)
        assertEquals(overdue, snapshot?.dueEpochMs)
        assertEquals("Overdue task", snapshot?.title)
    }

    @Test
    fun `truncates long titles sensibly while keeping full sanitized title`() {
        val due = now.withHour(16).withMinute(30).toInstant().toEpochMilli()
        val longTitle = "Pick up prescription from the downtown pharmacy before closing"
        val snapshot = NotesStatusFormatter.format(
            reminders = listOf(ActiveReminder(title = longTitle, dueEpochMs = due)),
            nowEpochMs = now.toInstant().toEpochMilli(),
            zone = zone,
            locale = Locale.US,
        )!!
        assertEquals(longTitle, snapshot.title)
        assertTrue("expected ellipsis in '${snapshot.text}'", snapshot.text.contains("…"))
        assertTrue("expected time suffix in '${snapshot.text}'", snapshot.text.endsWith(" 16:30"))
        assertTrue(
            "expected concise strip text <= 30 chars, got ${snapshot.text.length}: '${snapshot.text}'",
            snapshot.text.length <= 30,
        )
    }

    @Test
    fun `sanitizes multiline and blank titles`() {
        val due = now.withHour(11).withMinute(5).toInstant().toEpochMilli()
        val multiline = NotesStatusFormatter.format(
            reminders = listOf(ActiveReminder(title = "\n  Buy   milk \nsecond line", dueEpochMs = due)),
            nowEpochMs = now.toInstant().toEpochMilli(),
            zone = zone,
            locale = Locale.US,
        )
        assertEquals("Buy milk 11:05", multiline?.text)
        assertEquals("Buy milk", multiline?.title)

        val blank = NotesStatusFormatter.format(
            reminders = listOf(ActiveReminder(title = "   \n  ", dueEpochMs = due)),
            nowEpochMs = now.toInstant().toEpochMilli(),
            zone = zone,
            locale = Locale.US,
        )
        assertEquals("Reminder 11:05", blank?.text)
        assertEquals("Reminder", blank?.title)
    }

    @Test
    fun `uses provided fallback title for blank reminder titles`() {
        val due = now.withHour(11).withMinute(5).toInstant().toEpochMilli()
        val format = try {
            NotesStatusFormatter::class.java.getMethod(
                "format",
                List::class.java,
                Long::class.javaPrimitiveType,
                ZoneId::class.java,
                Locale::class.java,
                String::class.java,
            )
        } catch (e: NoSuchMethodException) {
            throw AssertionError(
                "NotesStatusFormatter.format should accept a fallbackTitle parameter",
                e,
            )
        }
        val snapshot = format.invoke(
            NotesStatusFormatter,
            listOf(ActiveReminder(title = "   \n  ", dueEpochMs = due)),
            now.toInstant().toEpochMilli(),
            zone,
            Locale.US,
            "Recordatorio",
        ) as NotesStatusSnapshot?
        assertEquals("Recordatorio 11:05", snapshot?.text)
        assertEquals("Recordatorio", snapshot?.title)
    }
}
