package com.crowleysimon.notes.reminders

import android.content.Context
import com.crowleysimon.notes.R
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.data.ReminderTarget
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ReminderActionHandler @Inject constructor(
    private val repository: NotesRepository,
    private val scheduler: ReminderScheduler,
    private val notifications: ReminderNotifications,
    private val clock: Clock,
    @ApplicationContext private val context: Context,
) {
    suspend fun handle(action: String?, noteId: String, itemId: String?) {
        val note = repository.getNote(noteId)
        if (note == null) {
            notifications.cancel(noteId, itemId)
            return
        }
        val item = itemId?.let { id -> note.activeItems.firstOrNull { it.id == id } }
        if (itemId != null && item == null) {
            notifications.cancel(noteId, itemId)
            return
        }
        when (action) {
            ReminderReceiver.ACTION_SNOOZE -> {
                val at = clock.millis() + SNOOZE_MILLIS
                if (itemId != null) {
                    repository.setItemReminder(itemId, at)
                } else {
                    repository.setNoteReminder(noteId, at)
                }
                val target = ReminderTarget(
                    noteId = noteId,
                    itemId = itemId,
                    text = item?.text ?: note.note.body,
                    noteTitle = note.note.body.ifBlank { context.getString(R.string.notification_note) },
                )
                scheduler.schedule(target, at)
                notifications.cancel(noteId, itemId)
            }

            ReminderReceiver.ACTION_MARK_DONE -> {
                if (itemId != null) {
                    repository.setItemChecked(itemId, true)
                    repository.setItemReminder(itemId, null)
                } else {
                    repository.setNoteReminder(noteId, null)
                }
                notifications.cancel(noteId, itemId)
            }
        }
    }

    companion object {
        const val SNOOZE_MILLIS = 10 * 60 * 1000L
    }
}
