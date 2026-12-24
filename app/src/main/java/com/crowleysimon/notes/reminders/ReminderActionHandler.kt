package com.crowleysimon.notes.reminders

import android.content.Context
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.data.ReminderTarget
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import dagger.hilt.android.qualifiers.ApplicationContext

@Singleton
class ReminderActionHandler @Inject constructor(
    private val repository: NotesRepository,
    private val scheduler: ReminderScheduler,
    private val notifications: ReminderNotifications,
    private val clock: Clock,
    @ApplicationContext private val context: Context,
) {
    data class ReminderDetails(val title: String, val body: String)

    suspend fun deliver(noteId: String, itemId: String?): ReminderDetails? {
        val target = repository.consumeReminder(noteId, itemId, markDone = false)
        if (target == null) return null
        if (itemId == null) notifications.dismiss(noteId, null)
        return ReminderDetails(target.noteTitle, target.text)
    }

    suspend fun handle(action: String?, noteId: String, itemId: String?) {
        val target = repository.consumeReminder(noteId, itemId, markDone = false)
        if (target == null) {
            notifications.cancel(noteId, itemId)
            return
        }
        when (action) {
            ReminderReceiver.ACTION_SNOOZE -> {
                val at = clock.millis() + SNOOZE_MILLIS
                val snoozed = repository.snoozeReminder(target.noteId, target.itemId, at)
                notifications.cancel(noteId, itemId)
                if (snoozed != null) {
                    try { scheduler.schedule(snoozed, at) }
                    catch (_: Exception) { /* Desired state/outbox survives for retry. */ }
                }
            }
            ReminderReceiver.ACTION_MARK_DONE -> {
                repository.consumeReminder(noteId, itemId, markDone = true)
                notifications.cancel(noteId, itemId)
                try { scheduler.cancel(target) }
                catch (_: Exception) { /* Outbox remains pending until reconciliation succeeds. */ }
            }
        }
    }


    companion object { const val SNOOZE_MILLIS = 10 * 60 * 1000L }
}
