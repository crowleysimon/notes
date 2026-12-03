package com.crowleysimon.notes.ui.screens.note

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.crowleysimon.notes.data.NoteKind
import com.crowleysimon.notes.data.NoteWithItems
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.reminders.ReminderCleanup
import com.crowleysimon.notes.ui.nowTicker
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class NoteViewModel @Inject constructor(
    private val repository: NotesRepository,
    private val cleanup: ReminderCleanup,
    private val clock: Clock,
) : ViewModel() {
    /**
     * Ticks so a reminder row turns red when it passes while the screen is open,
     * rather than staying the colour it was when the screen was composed.
     */
    val now: StateFlow<Long> = nowTicker(clock, intervalMs = 30_000L)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), clock.millis())

    fun observeNote(noteId: String): Flow<NoteWithItems?> = repository.observeNote(noteId)

    fun deleteIfEmptyChecklist(noteId: String) {
        viewModelScope.launch {
            val note = repository.getNote(noteId) ?: return@launch
            if (note.note.kind == NoteKind.CHECKLIST &&
                note.note.body.isBlank() &&
                note.activeItems.isEmpty()
            ) {
                // The reminder goes with the note. This is the Back path off an
                // emptied checklist, so without the cancel the alarm stayed armed
                // and the phone rang for a note that no longer existed -- and
                // rescheduleAll only ever adds, so a reboot would not clear it.
                cleanup.cancelForNote(noteId)
                repository.deleteNote(noteId)
            }
        }
    }

    fun toggleItem(itemId: String) {
        viewModelScope.launch { repository.toggleItem(itemId) }
    }

    fun togglePin(noteId: String) {
        viewModelScope.launch { repository.togglePin(noteId) }
    }

    fun deleteNote(noteId: String) {
        viewModelScope.launch {
            cleanup.cancelForNote(noteId)
            repository.deleteNote(noteId)
        }
    }

    fun convertToChecklist(noteId: String) {
        viewModelScope.launch { repository.convertToChecklist(noteId) }
    }
}
