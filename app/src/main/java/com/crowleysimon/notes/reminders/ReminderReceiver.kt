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
        val expectedAt = intent.getLongExtra(EXTRA_REMINDER_AT, NO_REMINDER_AT).takeUnless { it == NO_REMINDER_AT }
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                handle(intent.action, noteId, itemId, expectedAt)
            } finally {
                pendingResult.finish()
            }
        }
    }

    /** expectedAt is mandatory for alarm delivery: action broadcasts do not arrive with a due time. */
    suspend fun handle(action: String?, noteId: String, itemId: String?, expectedAt: Long? = null) {
        if (action == ACTION_SNOOZE || action == ACTION_MARK_DONE) {
            actionHandler.handle(action, noteId, itemId)
            return
        }
        val effectiveAt = expectedAt
        if (effectiveAt == null || !repository.isReminderCurrent(noteId, itemId, effectiveAt)) {
            // A stale/cleared/edited or forged delivery must not change current desired state or notify.
            notifications.cancel(noteId, itemId)
            return
        }
        val note = repository.getNote(noteId)
        val item = itemId?.let { id -> note?.activeItems?.firstOrNull { it.id == id } }
        if (note == null || (itemId != null && (item == null || item.checked))) {
            notifications.cancel(noteId, itemId)
            return
        }
        val text = item?.text ?: note.note.body
        val title = note.note.body.lineSequence().firstOrNull { it.isNotBlank() }
            ?: appContext.getString(if (itemId != null) R.string.notification_checklist else R.string.notification_note)
        if (itemId != null) repository.setItemReminder(itemId, null) else repository.setNoteReminder(noteId, null)
        if (!notifications.canPost()) return
        notifications.show(noteId, itemId, text.ifBlank { appContext.getString(R.string.notification_reminder) }, title)
    }

    companion object {
        const val EXTRA_NOTE_ID = "noteId"
        const val EXTRA_ITEM_ID = "itemId"
        const val EXTRA_REMINDER_AT = "reminderAt"
        const val ACTION_SNOOZE = "com.crowleysimon.notes.SNOOZE"
        const val ACTION_MARK_DONE = "com.crowleysimon.notes.MARK_DONE"
    }
}
