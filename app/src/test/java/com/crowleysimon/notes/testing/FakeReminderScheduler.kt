package com.crowleysimon.notes.testing

import com.crowleysimon.notes.data.ReminderTarget
import com.crowleysimon.notes.reminders.ReminderScheduler

class FakeReminderScheduler : ReminderScheduler {
    val scheduled = mutableListOf<Pair<ReminderTarget, Long>>()
    val cancelled = mutableListOf<ReminderTarget>()
    var rescheduleAllCalls = 0

    override suspend fun schedule(target: ReminderTarget, atMillis: Long) {
        scheduled += target to atMillis
    }

    override suspend fun cancel(target: ReminderTarget) {
        cancelled += target
    }

    override suspend fun rescheduleAll() {
        rescheduleAllCalls++
    }
}
