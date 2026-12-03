package com.crowleysimon.notes.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.data.ReminderTarget
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AlarmReminderScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val alarmManager: AlarmManager,
    private val repository: NotesRepository,
) : ReminderScheduler {
    override fun schedule(target: ReminderTarget, atMillis: Long) {
        val pendingIntent = pendingIntent(target, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pendingIntent)
        } else {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pendingIntent)
        }
    }

    override fun cancel(target: ReminderTarget) {
        val pendingIntent = pendingIntent(target, PendingIntent.FLAG_NO_CREATE) ?: return
        alarmManager.cancel(pendingIntent)
    }

    override suspend fun rescheduleAll() {
        repository.futureReminders().forEach { schedule(it.target, it.atMillis) }
        repository.refreshStatusSnapshot()
    }

    private fun pendingIntent(target: ReminderTarget, flags: Int): PendingIntent? {
        val intent = Intent(context, ReminderReceiver::class.java)
            .putExtra(ReminderReceiver.EXTRA_NOTE_ID, target.noteId)
            .putExtra(ReminderReceiver.EXTRA_ITEM_ID, target.itemId)
        return PendingIntent.getBroadcast(
            context,
            requestCode(target),
            intent,
            flags or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun requestCode(target: ReminderTarget): Int =
        "${target.noteId}:${target.itemId ?: ""}".hashCode()
}
