package com.crowleysimon.notes.reminders

import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.data.ReminderTarget
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ReminderCleanup @Inject constructor(
    private val repository: NotesRepository,
    private val scheduler: ReminderScheduler,
    private val notifications: ReminderNotifications,
) {
    suspend fun cancelForNote(noteId: String) {
        val note = repository.getNote(noteId)
        note?.items?.forEach { item -> cancel(noteId, item.id) }
        cancel(noteId, null)
    }

    suspend fun cancelForItem(noteId: String, itemId: String) {
        cancel(noteId, itemId)
    }

    private suspend fun cancel(noteId: String, itemId: String?) {
        scheduler.cancel(ReminderTarget(noteId, itemId, "", ""))
        notifications.cancel(noteId, itemId)
    }
}
