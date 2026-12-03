package com.crowleysimon.notes.reminders

import com.crowleysimon.notes.data.ReminderTarget

interface ReminderScheduler {
    fun schedule(target: ReminderTarget, atMillis: Long)
    fun cancel(target: ReminderTarget)
    suspend fun rescheduleAll()
}
