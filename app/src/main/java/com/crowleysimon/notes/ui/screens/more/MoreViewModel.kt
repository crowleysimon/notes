package com.crowleysimon.notes.ui.screens.more

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.crowleysimon.notes.data.NoteWithItems
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.reminders.ReminderCleanup
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

@HiltViewModel
class MoreViewModel @Inject constructor(
    private val repository: NotesRepository,
    private val cleanup: ReminderCleanup,
) : ViewModel() {
    fun observeNote(noteId: String): Flow<NoteWithItems?> = repository.observeNote(noteId)

    fun createTextNote(onCreated: (String) -> Unit) {
        viewModelScope.launch { onCreated(repository.createTextNote("")) }
    }

    fun createChecklist(onCreated: (String) -> Unit) {
        viewModelScope.launch { onCreated(repository.createChecklist("")) }
    }

    fun togglePin(noteId: String) {
        viewModelScope.launch { repository.togglePin(noteId) }
    }

    fun convertToChecklist(noteId: String) {
        viewModelScope.launch { repository.convertToChecklist(noteId) }
    }

    fun deleteNote(noteId: String) {
        viewModelScope.launch {
            cleanup.cancelForNote(noteId)
            repository.deleteNote(noteId)
        }
    }

    fun deleteItem(noteId: String, itemId: String) {
        viewModelScope.launch {
            cleanup.cancelForItem(noteId, itemId)
            repository.deleteItem(itemId)
        }
    }
}
