package com.crowleysimon.notes.ui.screens.list

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.crowleysimon.notes.data.NoteListItem
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.reminders.ReminderCleanup
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class ListViewModel @Inject constructor(
    private val repository: NotesRepository,
    private val cleanup: ReminderCleanup,
) : ViewModel() {
    val notes: StateFlow<List<NoteListItem>> = repository.observeNotes()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val selectedNoteId = MutableStateFlow<String?>(null)

    val selectedIndex: StateFlow<Int> = combine(notes, selectedNoteId) { list, id ->
        val index = id?.let { selected -> list.indexOfFirst { it.id == selected } } ?: -1
        index.coerceAtLeast(0)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    fun select(index: Int) {
        selectedNoteId.value = notes.value.getOrNull(index)?.id
    }

    fun togglePin(noteId: String) {
        viewModelScope.launch { repository.togglePin(noteId) }
    }

    fun delete(noteId: String) {
        viewModelScope.launch {
            cleanup.cancelForNote(noteId)
            repository.deleteNote(noteId)
        }
    }
}
