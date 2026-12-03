package com.crowleysimon.notes.testing

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/**
 * A [Clock] the tier-4 tests can pin and advance, delegating to the system clock
 * until a test calls one of the controls. Installed compilation-wide by
 * `TestAppModule`, so every existing test sees production-like time until pinned.
 *
 * Tests that pin must call [reset] in teardown: Robolectric keeps static state
 * for the duration of a test class.
 */
class MutableTestClock(private var delegate: Clock = Clock.systemDefaultZone()) : Clock() {
    override fun getZone(): ZoneId = delegate.zone

    override fun withZone(zone: ZoneId): Clock = MutableTestClock(delegate.withZone(zone))

    override fun instant(): Instant = delegate.instant()

    fun pin(instant: Instant, zone: ZoneId = delegate.zone) {
        delegate = Clock.fixed(instant, zone)
    }

    fun advanceBy(duration: Duration) {
        delegate = Clock.offset(delegate, duration)
    }

    fun reset() {
        delegate = Clock.systemDefaultZone()
    }
}
