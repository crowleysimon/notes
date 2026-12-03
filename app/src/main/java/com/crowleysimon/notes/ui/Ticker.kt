package com.crowleysimon.notes.ui

import java.time.Clock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Emits the current time, re-reading it every [intervalMs].
 *
 * Reading the clock goes through the DI-provided [Clock] rather than
 * `System.currentTimeMillis()`, so the wall-clock read happens once in the DI
 * module where it belongs. Screens that colour a reminder as overdue need a
 * ticking value: without one the colour would be fixed at composition and a
 * reminder would not turn red when it passed while the screen was open.
 */
internal fun nowTicker(clock: Clock, intervalMs: Long): Flow<Long> = flow {
    while (true) {
        emit(clock.millis())
        delay(intervalMs)
    }
}
