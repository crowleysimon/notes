package com.crowleysimon.notes.reminders

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.crowleysimon.notes.R
import com.crowleysimon.notes.data.NotesRepository
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@AndroidEntryPoint
class ReminderReceiver : BroadcastReceiver() {
    @Inject lateinit var repository: NotesRepository
    @Inject lateinit var notifications: ReminderNotifications
    @Inject @ApplicationContext lateinit var appContext: Context
    @Inject lateinit var actionHandler: ReminderActionHandler

    override fun onReceive(context: Context, intent: Intent) {
        // The immutable PendingIntent carries the exact target and token through AlarmManager.
        // A canceled PendingIntent's data URI may be stripped before its last delivery.
        val uri = intent.data
        val noteId = intent.getStringExtra(EXTRA_NOTE_ID) ?: uri?.pathSegments?.firstOrNull() ?: return
        val itemId = intent.getStringExtra(EXTRA_ITEM_ID) ?: uri?.pathSegments?.getOrNull(1)
            ?.takeUnless { it == "note" || it == "none" }
        val dueAt = intent.getLongExtra(EXTRA_REMINDER_AT, NO_REMINDER_AT).takeUnless { it == NO_REMINDER_AT }
            ?: uri?.getQueryParameter("reminderAt")?.toLongOrNull()
        val action = intent.action
        val result = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                handle(action, noteId, itemId, dueAt)
            } finally {
                result.finish()
            }
        }
    }

    internal suspend fun handle(action: String?, noteId: String, itemId: String?, expectedAt: Long?) {
        // Missing tokens cannot establish that this broadcast belongs to the current reminder.
        val dueAt = expectedAt ?: return
        if (!repository.isReminderCurrent(noteId, itemId, dueAt)) return
        when (action) {
            null -> deliver(noteId, itemId, dueAt)
            ACTION_SNOOZE, ACTION_MARK_DONE -> actionHandler.handle(action, noteId, itemId, dueAt)
        }
    }

    private suspend fun deliver(noteId: String, itemId: String?, dueAt: Long) {
        if (!notifications.canPost()) {
            // No actions are available without a visible notification. Atomically consume the
            // exact delivered token and enqueue its desired null state; a later clear or cancel
            // could overrun a newer reminder written after this transaction.
            repository.consumeReminder(noteId, itemId, expectedAt = dueAt, markDone = true)
            return
        }
        val details = actionHandler.deliver(noteId, itemId, dueAt) ?: return
        // A visible notification keeps the exact due-time token valid for its Snooze/Mark-done
        // actions even when its platform callbacks are delayed (no permission callback/binder call).
        notifications.show(
            noteId = noteId,
            itemId = itemId,
            dueAt = dueAt,
            text = details.body.ifBlank { appContext.getString(R.string.notification_reminder) },
            noteTitle = details.title,
        )
    }

    companion object {
        const val ACTION_SNOOZE = "com.crowleysimon.notes.action.SNOOZE"
        const val ACTION_MARK_DONE = "com.crowleysimon.notes.action.MARK_DONE"
        const val EXTRA_NOTE_ID = "com.crowleysimon.notes.extra.NOTE_ID"
        const val EXTRA_ITEM_ID = "com.crowleysimon.notes.extra.ITEM_ID"
        const val EXTRA_REMINDER_AT = "com.crowleysimon.notes.extra.REMINDER_AT"
    }
}
