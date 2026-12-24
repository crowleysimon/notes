package com.crowleysimon.notes.reminders

import android.content.Context
import com.crowleysimon.notes.data.NotesRepository
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ReminderActionHandler @Inject constructor(
    private val repository: NotesRepository,
    private val scheduler: ReminderScheduler,
    private val notifications: ReminderNotifications,
    private val clock: Clock,
) {
    data class ReminderDetails(val title: String, val body: String)

    suspend fun deliver(noteId: String, itemId: String?, dueAt: Long): ReminderDetails? {
        val target = repository.consumeReminder(noteId, itemId, expectedAt = dueAt, markDone = false)
            ?: return null
        if (itemId == null) notifications.dismiss(noteId, null)
        return ReminderDetails(target.noteTitle, target.text)
    }

    suspend fun handle(action: String?, noteId: String, itemId: String?, expectedAt: Long) {
        when (action) {
            ReminderReceiver.ACTION_SNOOZE -> {
                val at = clock.millis() + SNOOZE_MILLIS
                // The conditional write and revalidation in one transaction prevents an old
                // button from moving a reminder whose target time has since changed.
                val snoozed = repository.snoozeReminder(noteId, itemId, expectedAt, at) ?: return
                notifications.cancel(noteId, itemId)
                try { scheduler.schedule(snoozed, at) }
                catch (_: Exception) { /* Desired state/outbox survives for retry. */ }
            }
            ReminderReceiver.ACTION_MARK_DONE -> {
                val target = repository.consumeReminder(
                    noteId,
                    itemId,
                    expectedAt,
                    markDone = true,
                ) ?: return
                notifications.cancel(noteId, itemId)
                try { scheduler.cancel(target) }
                catch (_: Exception) { /* Outbox remains pending until reconciliation succeeds. */ }
            }
        }
    }

    companion object { const val SNOOZE_MILLIS = 10 * 60 * 1000L }
}
