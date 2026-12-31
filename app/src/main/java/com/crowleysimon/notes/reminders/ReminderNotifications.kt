package com.crowleysimon.notes.reminders

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.crowleysimon.notes.MainActivity
import com.crowleysimon.notes.R
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.data.ReminderTarget
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ReminderNotifications @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: NotesRepository,
) {
    private val manager by lazy { NotificationManagerCompat.from(context) }

    fun ensureChannel() {
        if (context.getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL_ID) == null) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.notification_channel_reminders),
                    NotificationManager.IMPORTANCE_HIGH,
                ),
            )
        }
    }

    fun canPost(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED && manager.areNotificationsEnabled()

    suspend fun show(noteId: String, itemId: String?, dueAt: Long, text: String, noteTitle: String) {
        if (!canPost()) return
        val target = ReminderTarget(noteId, itemId, "", "")
        if (repository.reminderOperation(target) == null) repository.cancelReminder(target)
        val operation = requireNotNull(repository.reminderOperation(target))
        ensureChannel()
        val contentIntent = PendingIntent.getActivity(
            context,
            operation.requestCode,
            Intent(context, MainActivity::class.java)
                .setData(Uri.Builder().scheme("notes-open").authority("note").appendPath(noteId).build())
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_NOTE_ID, noteId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(noteTitle)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .addAction(
                0,
                context.getString(R.string.notification_snooze),
                action(operation.requestCode, noteId, itemId, dueAt, ReminderReceiver.ACTION_SNOOZE),
            )
            .addAction(
                0,
                context.getString(R.string.notification_mark_done),
                action(operation.requestCode, noteId, itemId, dueAt, ReminderReceiver.ACTION_MARK_DONE),
            )
        try {
            manager.notify(operation.notificationId, builder.build())
        } catch (_: SecurityException) {
            // The runtime permission can be revoked after canPost() and before notify().
        }
    }

    suspend fun cancel(noteId: String, itemId: String?) {
        repository.reminderOperation(ReminderTarget(noteId, itemId, "", ""))?.let {
            manager.cancel(it.notificationId)
        }
    }

    suspend fun dismiss(noteId: String, itemId: String?) = cancel(noteId, itemId)

    /** Remove an alarm/notification created by the legacy fragile Java hash identity. */
    fun cancelLegacy(noteId: String, itemId: String?) {
        val request = AlarmReminderScheduler.legacyRequest(ReminderTarget(noteId, itemId, "", ""))
        manager.cancel(request)
        val intent = Intent(context, ReminderReceiver::class.java)
            .putExtra(ReminderReceiver.EXTRA_NOTE_ID, noteId)
            .putExtra(ReminderReceiver.EXTRA_ITEM_ID, itemId)
        PendingIntent.getBroadcast(
            context,
            request,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )?.let {
            (context.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager).cancel(it)
            it.cancel()
        }
    }

    private fun action(
        request: Int,
        noteId: String,
        itemId: String?,
        dueAt: Long,
        action: String,
    ): PendingIntent = PendingIntent.getBroadcast(
        context,
        request,
        Intent(context, ReminderReceiver::class.java).setAction(action)
            .setData(actionUri(action, noteId, itemId, dueAt))
            .putExtra(ReminderReceiver.EXTRA_NOTE_ID, noteId)
            .putExtra(ReminderReceiver.EXTRA_ITEM_ID, itemId)
            .putExtra(ReminderReceiver.EXTRA_REMINDER_AT, dueAt),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val CHANNEL_ID = "reminders"

        internal fun actionUri(action: String, noteId: String, itemId: String?, dueAt: Long): Uri =
            Uri.Builder().scheme("notes-action").authority(action)
                .appendPath(noteId)
                .appendPath(itemId ?: "note")
                .appendQueryParameter("reminderAt", dueAt.toString())
                .build()
    }
}
