package com.crowleysimon.notes.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.data.ReminderOperationEntity
import com.crowleysimon.notes.data.ReminderTarget
import com.crowleysimon.notes.data.key
import com.crowleysimon.notes.data.target
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
class AlarmReminderScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val alarmManager: AlarmManager,
    private val repository: NotesRepository,
    private val clock: Clock,
) : ReminderScheduler {
    private val fullReconciliation = Mutex()
    private val targetLocks = ConcurrentHashMap<String, Mutex>()
    internal var commands: AlarmCommands = AndroidAlarmCommands(alarmManager)

    override suspend fun schedule(target: ReminderTarget, atMillis: Long) {
        val desired = repository.reminderOperation(target)
        if (desired?.reminderAt != atMillis) {
            // Direct scheduler callers are the desired-state entry point too. Normal UI callers
            // have already committed the same value atomically, so do not bump that revision twice.
            if (target.itemId == null) {
                repository.setNoteReminder(target.noteId, atMillis)
            } else {
                repository.setItemReminder(target.itemId, atMillis)
            }
        }
        reconcileTarget(target)
    }

    override suspend fun cancel(target: ReminderTarget) {
        // Clearing is a desired-state change, not only an AlarmManager call. In particular,
        // editor cleanup invokes this before soft-deleting the note/item.
        if (target.itemId == null) {
            repository.setNoteReminder(target.noteId, null)
        } else {
            repository.setItemReminder(target.itemId, null)
        }
        if (repository.reminderOperation(target) == null) repository.cancelReminder(target)
        reconcileTarget(target)
    }

    override suspend fun rescheduleAll() = fullReconciliation.withLock {
        // Reapply every desired state: appliedRevision does not prove an alarm survived boot or a grant change.
        repository.reminderOperations().forEach { reconcileTarget(it.target()) }
        repository.refreshStatusSnapshot()
    }

    private suspend fun reconcileTarget(target: ReminderTarget) {
        val mutex = targetLocks.getOrPut(target.key()) { Mutex() }
        mutex.withLock {
            while (true) {
                val operation = repository.reminderOperation(target) ?: return@withLock
                if (operation.error != null && operation.appliedRevision == operation.revision) {
                    // Do not spin indefinitely when the alarm subsystem remains unavailable.
                    return@withLock
                }
                apply(operation)
                val current = repository.reminderOperation(target) ?: return@withLock
                if (current.error != null || current.appliedRevision == current.revision) return@withLock
            }
        }
    }

    private suspend fun apply(operation: ReminderOperationEntity) {
        try {
            val target = operation.target()
            // Legacy alarms have no URI. Cancel both old identity schemes exactly once per target.
            val legacyCode = legacyRequest(target)
            val legacyIntent = Intent(context, ReminderReceiver::class.java)
                .putExtra(ReminderReceiver.EXTRA_NOTE_ID, target.noteId)
            target.itemId?.let { legacyIntent.putExtra(ReminderReceiver.EXTRA_ITEM_ID, it) }
            PendingIntent.getBroadcast(
                context, legacyCode, legacyIntent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            )?.let {
                commands.cancel(it)
                it.cancel()
            }
            ReminderNotifications(context, repository).cancelLegacy(target.noteId, target.itemId)

            val at = operation.reminderAt
            val current = at != null && repository.isReminderCurrent(target.noteId, target.itemId, at)
            if (current && at > clock.millis()) {
                val pending = pendingIntentAt(operation, at, PendingIntent.FLAG_UPDATE_CURRENT)!!
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                    commands.schedule(at, pending, exact = false)
                } else {
                    commands.schedule(at, pending, exact = true)
                }
            } else {
                pendingIntentAt(operation, at, PendingIntent.FLAG_NO_CREATE)?.let { commands.cancel(it) }
                ReminderNotifications(context, repository).cancel(target.noteId, target.itemId)
            }
            // Only mark the applied revision; a concurrent new desire is picked up by the loop above.
            repository.markReminderApplied(operation)
        } catch (error: Exception) {
            // The transaction that changed the note has already committed. Keep desired state and expose error.
            repository.markReminderFailed(operation, error)
        }
    }

    internal fun pendingIntentAt(
        operation: ReminderOperationEntity,
        at: Long?,
        flags: Int,
    ): PendingIntent? {
        val intent = Intent(context, ReminderReceiver::class.java)
            .setData(reminderUri(operation))
            .putExtra(ReminderReceiver.EXTRA_NOTE_ID, operation.noteId)
            .putExtra(ReminderReceiver.EXTRA_ITEM_ID, operation.itemId)
            .putExtra(ReminderReceiver.EXTRA_REMINDER_AT, at ?: NO_REMINDER_AT)
        return PendingIntent.getBroadcast(context, operation.requestCode, intent, flags or PendingIntent.FLAG_IMMUTABLE)
    }

    /** Complete encoded UUIDs make identity independent of the numeric collision-prone allocation. */
    internal fun reminderUri(operation: ReminderOperationEntity): Uri = Uri.Builder()
        .scheme("notes-reminder")
        .authority(if (operation.itemId == null) "note" else "item")
        .appendPath(operation.noteId)
        .appendPath(operation.itemId ?: "none")
        .build()

    companion object {
        internal fun legacyRequest(target: ReminderTarget): Int =
            "${target.noteId}:${target.itemId ?: ""}".hashCode()
    }
}

internal interface AlarmCommands {
    fun schedule(atMillis: Long, operation: PendingIntent, exact: Boolean)
    fun cancel(operation: PendingIntent)
}

internal class AndroidAlarmCommands(private val alarmManager: AlarmManager) : AlarmCommands {
    override fun schedule(atMillis: Long, operation: PendingIntent, exact: Boolean) {
        if (exact) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, operation)
        } else {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, operation)
        }
    }

    override fun cancel(operation: PendingIntent) = alarmManager.cancel(operation)
}

const val NO_REMINDER_AT = Long.MIN_VALUE
