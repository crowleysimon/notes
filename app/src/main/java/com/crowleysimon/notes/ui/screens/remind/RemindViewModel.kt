package com.crowleysimon.notes.ui.screens.remind

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.crowleysimon.notes.ui.nowTicker
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.data.ReminderTarget
import com.crowleysimon.notes.reminders.ReminderPreset
import com.crowleysimon.notes.reminders.ReminderScheduler
import com.crowleysimon.notes.settings.SettingsStore
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.LocalDateTime
import java.time.ZonedDateTime
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class RemindViewModel @Inject constructor(
    private val repository: NotesRepository,
    private val scheduler: ReminderScheduler,
    private val clock: Clock,
    private val settings: SettingsStore,
) : ViewModel() {
    /** Ticks so a reminder that passes while the screen is open reads as overdue. */
    val now: StateFlow<Long> = nowTicker(clock, intervalMs = 30_000L)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), clock.millis())

    val exactAlarmHintShown: StateFlow<Boolean> = settings.exactAlarmHintShown
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun markExactAlarmHintShown() {
        viewModelScope.launch { settings.setExactAlarmHintShown(true) }
    }

    val syncError = repository.observeReminderError()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun retrySync() {
        viewModelScope.launch { scheduler.rescheduleAll() }
    }

    fun applyPreset(noteId: String, itemId: String?, preset: ReminderPreset) {
        val resolved = preset.resolve(ZonedDateTime.now(clock)) ?: return
        apply(noteId, itemId, resolved.toInstant().toEpochMilli())
    }

    fun applyCustom(
        noteId: String,
        itemId: String?,
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
    ) {
        val at = LocalDateTime.of(year, month, day, hour, minute).atZone(clock.zone)
        apply(noteId, itemId, at.toInstant().toEpochMilli())
    }

    /**
     * The date and time the custom reminder picker opens on. Read through the injected
     * [clock] rather than the wall clock, so the picker's defaults are pinned by the
     * tests instead of by whatever day the suite happens to run on.
     */
    fun customPickerDefaults(): LocalDateTime = LocalDateTime.now(clock)

    fun clearReminder(noteId: String, itemId: String?) {
        apply(noteId, itemId, null)
    }

    fun currentReminder(noteId: String, itemId: String?): Flow<Long?> =
        repository.observeNote(noteId).map { note ->
            if (itemId != null) {
                note?.activeItems?.firstOrNull { it.id == itemId }?.reminderAt
            } else {
                note?.note?.reminderAt
            }
        }

    private fun apply(noteId: String, itemId: String?, atMillis: Long?) {
        viewModelScope.launch {
            val target = ReminderTarget(noteId, itemId, "", "")
            if (itemId != null) {
                repository.setItemReminder(itemId, atMillis)
            } else {
                repository.setNoteReminder(noteId, atMillis)
            }
            if (atMillis == null) scheduler.cancel(target) else scheduler.schedule(target, atMillis)
        }
    }
}
