package com.crowleysimon.notes.ui.screens.remind

import android.Manifest
import android.app.AlarmManager
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.crowleysimon.notes.R
import com.crowleysimon.notes.reminders.ReminderPreset
import com.crowleysimon.notes.reminders.reminderPresets
import com.crowleysimon.family.ui.components.DpadList
import com.crowleysimon.family.ui.components.FocusableRow
import com.crowleysimon.family.ui.components.HintBar
import com.crowleysimon.family.ui.components.ScreenHeader
import com.crowleysimon.notes.ui.nav.Screen
import com.crowleysimon.notes.ui.nav.saveKey
import com.crowleysimon.notes.ui.screens.note.formatReminderTime

private data class RemindItem(
    val label: String,
    val color: Color = Color.Unspecified,
    val action: () -> Unit,
)

@Composable
fun RemindScreen(
    noteId: String,
    itemId: String?,
    onClose: () -> Unit,
    viewModel: RemindViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val exactAlarmHintShown by viewModel.exactAlarmHintShown.collectAsStateWithLifecycle()
    val currentReminder by remember(noteId, itemId) { viewModel.currentReminder(noteId, itemId) }
        .collectAsStateWithLifecycle(initialValue = null)
    val now by viewModel.now.collectAsStateWithLifecycle()
    val syncError by viewModel.syncError.collectAsStateWithLifecycle()
    var notificationsGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var reminderSavedWithNotificationsOff by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notificationsGranted = granted
        if (granted && reminderSavedWithNotificationsOff) onClose()
    }
    val requestNotificationPermission = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val alarmManager = remember { context.getSystemService(AlarmManager::class.java) }
    var exactAlarmsAvailable by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms(),
        )
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val available =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
        if (available && !exactAlarmsAvailable) viewModel.markExactAlarmHintShown()
        exactAlarmsAvailable = available
    }

    val warnings = buildList {
        if (syncError != null) {
            add(
                RemindItem(
                    "Reminder sync failed; saved and will retry",
                    MaterialTheme.colorScheme.error,
                    action = { viewModel.retrySync() },
                ),
            )
        }
        if (!notificationsGranted) {
            add(
                RemindItem(
                    label = stringResource(
                        if (reminderSavedWithNotificationsOff) {
                            R.string.remind_saved_notifications_off
                        } else {
                            R.string.remind_notifications_off
                        },
                    ),
                    color = MaterialTheme.colorScheme.error,
                ) {
                    context.startActivity(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                    )
                },
            )
        }
        if (!exactAlarmsAvailable && !exactAlarmHintShown) {
            add(
                RemindItem(
                    label = stringResource(R.string.remind_exact_alarm_hint),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                ) {
                    context.startActivity(
                        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                            .setData(Uri.fromParts("package", context.packageName, null)),
                    )
                },
            )
        }
    }

    var selected by rememberSaveable(Screen.Remind(noteId, itemId).saveKey()) {
        // Warnings come first, so this starts on the first warning and falls back
        // to the first preset when there are none.
        mutableIntStateOf(0)
    }

    val finishSaving = {
        requestNotificationPermission()
        if (notificationsGranted) {
            onClose()
        } else {
            reminderSavedWithNotificationsOff = true
            selected = 0
        }
    }

    val items = warnings + reminderPresets.map { preset ->
        RemindItem(presetLabel(preset, now)) {
            if (preset == ReminderPreset.Custom) {
                showCustomPicker(
                    context,
                    noteId,
                    itemId,
                    viewModel,
                    onSaved = finishSaving,
                )
            } else {
                viewModel.applyPreset(noteId, itemId, preset)
                finishSaving()
            }
        }
    } + RemindItem(
        label = stringResource(R.string.remind_clear),
        color = MaterialTheme.colorScheme.error,
    ) {
        viewModel.clearReminder(noteId, itemId)
        onClose()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(title = stringResource(R.string.title_remind))
        currentReminder?.let { at ->
            val overdue = at <= now
            Text(
                text = stringResource(
                    R.string.remind_current,
                    formatReminderTime(at, java.time.ZoneId.systemDefault()),
                ) + if (overdue) stringResource(R.string.remind_overdue_suffix) else "",
                style = MaterialTheme.typography.bodySmall,
                color = if (overdue) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.tertiary
                },
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
            )
        }
        DpadList(
            items = items,
            keyOf = { it.label },
            selectedIndex = selected,
            onSelectedIndexChange = { selected = it },
            onConfirm = { it.action() },
            modifier = Modifier.weight(1f),
        ) { item, focused ->
            FocusableRow(focused = focused, onClick = item.action) {
                Text(
                    text = item.label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = item.color,
                )
            }
        }
        HintBar(hints = emptyList())
    }
}

@Composable
private fun presetLabel(preset: ReminderPreset, nowMillis: Long): String {
    val now = java.time.Instant.ofEpochMilli(nowMillis).atZone(java.time.ZoneId.systemDefault())
    val scheduled = preset.resolve(now)
    return stringResource(
        when (preset) {
            ReminderPreset.InOneHour -> R.string.preset_in_one_hour
            ReminderPreset.Tonight ->
                if (scheduled?.toLocalDate() == now.toLocalDate()) {
                    R.string.preset_tonight
                } else {
                    R.string.preset_tomorrow_six
                }
            ReminderPreset.TomorrowMorning -> R.string.preset_tomorrow
            ReminderPreset.Custom -> R.string.preset_custom
        },
    )
}

private fun showCustomPicker(
    context: Context,
    noteId: String,
    itemId: String?,
    viewModel: RemindViewModel,
    onSaved: () -> Unit,
) {
    // Seeded from the ViewModel's injected clock, not the wall clock, so the picker's
    // defaults are deterministic under test.
    val now = viewModel.customPickerDefaults()
    DatePickerDialog(
        context,
        { _, year, month, day ->
            TimePickerDialog(
                context,
                { _, hour, minute ->
                    viewModel.applyCustom(noteId, itemId, year, month + 1, day, hour, minute)
                    onSaved()
                },
                now.hour,
                now.minute,
                true,
            ).show()
        },
        now.year,
        now.monthValue - 1,
        now.dayOfMonth,
    ).show()
}
