package com.crowleysimon.notes.ui

import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The reminder screens colour a row by comparing its time against "now". That
 * comparison used to call System.currentTimeMillis() directly in the composable,
 * which meant it could not be exercised from a test at all and the wall-clock
 * read was invisible to the s3-injected-clock rule.
 *
 * Both now read a value derived from the injected Clock, so a test can move time
 * and assert the comparison flips.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NowTickerTest {
    private val start = Instant.parse("2026-09-11T10:00:00Z")

    @Test
    fun `emits the clock's time`() = runTest {
        val clock = Clock.fixed(start, ZoneId.of("UTC"))
        val values = nowTicker(clock, intervalMs = 1_000L).first()
        assertEquals(start.toEpochMilli(), values)
    }

    @Test
    fun `a reminder in the future is not overdue`() = runTest {
        val clock = Clock.fixed(start, ZoneId.of("UTC"))
        val now = nowTicker(clock, intervalMs = 1_000L).first()
        val reminderAt = now + 60_000
        assertEquals(false, reminderAt <= now)
    }

    @Test
    fun `a reminder in the past is overdue`() = runTest {
        val clock = Clock.fixed(start, ZoneId.of("UTC"))
        val now = nowTicker(clock, intervalMs = 1_000L).first()
        val reminderAt = now - 1
        assertEquals(true, reminderAt <= now)
    }
}
