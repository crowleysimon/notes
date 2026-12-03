package com.crowleysimon.notes.reminders

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.crowleysimon.notes.MainActivity
import com.crowleysimon.notes.R
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ReminderNotifications @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    fun ensureChannel() {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.notification_channel_reminders),
                    NotificationManager.IMPORTANCE_HIGH,
                ),
            )
        }
    }

    fun canPost(): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    fun show(noteId: String, itemId: String?, text: String, noteTitle: String) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannel()
        val contentIntent = PendingIntent.getActivity(
            context,
            noteId.hashCode(),
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_NOTE_ID, noteId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(noteTitle)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .addAction(0, context.getString(R.string.notification_snooze), actionIntent(noteId, itemId, ReminderReceiver.ACTION_SNOOZE))
            .addAction(0, context.getString(R.string.notification_mark_done), actionIntent(noteId, itemId, ReminderReceiver.ACTION_MARK_DONE))
            .build()
        NotificationManagerCompat.from(context).notify(notificationId(noteId, itemId), notification)
    }

    fun cancel(noteId: String, itemId: String?) {
        NotificationManagerCompat.from(context).cancel(notificationId(noteId, itemId))
    }

    private fun actionIntent(noteId: String, itemId: String?, action: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            "$noteId:$itemId:$action".hashCode(),
            Intent(context, ReminderReceiver::class.java)
                .setAction(action)
                .putExtra(ReminderReceiver.EXTRA_NOTE_ID, noteId)
                .putExtra(ReminderReceiver.EXTRA_ITEM_ID, itemId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun notificationId(noteId: String, itemId: String?): Int =
        "$noteId:${itemId ?: ""}".hashCode()

    companion object {
        const val CHANNEL_ID = "reminders"
    }
}
