package com.crowleysimon.notes.reminders

import com.crowleysimon.notes.data.ReminderTarget
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface ReminderScheduler {
    suspend fun schedule(target: ReminderTarget, atMillis: Long)
    suspend fun cancel(target: ReminderTarget)
    suspend fun rescheduleAll()
}
