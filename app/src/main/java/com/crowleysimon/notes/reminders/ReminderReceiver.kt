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
import kotlinx.coroutines.launch

@AndroidEntryPoint
class ReminderReceiver : BroadcastReceiver() {
    @Inject lateinit var repository: NotesRepository
    @Inject lateinit var notifications: ReminderNotifications
    @Inject lateinit var actionHandler: ReminderActionHandler
    @Inject @ApplicationContext lateinit var appContext: Context

    override fun onReceive(context: Context, intent: Intent) {
        val noteId = intent.getStringExtra(EXTRA_NOTE_ID) ?: return
        val itemId = intent.getStringExtra(EXTRA_ITEM_ID)
        val action = intent.action
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                handle(action, noteId, itemId)
            } finally {
                pendingResult.finish()
            }
        }
    }

    suspend fun handle(action: String?, noteId: String, itemId: String?) {
        if (action == ACTION_SNOOZE || action == ACTION_MARK_DONE) {
            actionHandler.handle(action, noteId, itemId)
            return
        }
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
        if (item?.checked == true) {
            repository.setItemReminder(item.id, null)
            return
        }
        val text = item?.text ?: note.note.body
        val title = note.note.body.lineSequence().firstOrNull { it.isNotBlank() }
            ?: if (itemId != null) {
                appContext.getString(R.string.notification_checklist)
            } else {
                appContext.getString(R.string.notification_note)
            }
        // Clear the fired reminder before posting, and regardless of whether a
        // notification can be posted: a stored past `reminderAt` would otherwise
        // keep the list row marked Overdue forever with no notification to
        // dismiss and no alarm left to clear it.
        if (itemId != null) {
            repository.setItemReminder(itemId, null)
        } else {
            repository.setNoteReminder(noteId, null)
        }
        if (!notifications.canPost()) return
        notifications.show(noteId, itemId, text.ifBlank { appContext.getString(R.string.notification_reminder) }, title)
    }

    companion object {
        const val EXTRA_NOTE_ID = "noteId"
        const val EXTRA_ITEM_ID = "itemId"
        const val ACTION_SNOOZE = "com.crowleysimon.notes.SNOOZE"
        const val ACTION_MARK_DONE = "com.crowleysimon.notes.MARK_DONE"
    }
}
