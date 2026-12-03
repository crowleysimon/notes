package com.crowleysimon.notes.reminders

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Re-arms reminders when the user grants the exact-alarm permission. Android does not
 * send a broadcast when the permission is revoked (the system deletes the alarms and
 * kills the app), so MainActivity also reschedules on start.
 */
@AndroidEntryPoint
class ExactAlarmPermissionReceiver : BroadcastReceiver() {
    @Inject lateinit var scheduler: ReminderScheduler

    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                handle()
            } finally {
                pendingResult.finish()
            }
        }
    }

    suspend fun handle() {
        scheduler.rescheduleAll()
    }
}
