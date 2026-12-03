package com.crowleysimon.notes.ui.screens.edit

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.crowleysimon.notes.data.NoteKind
import com.crowleysimon.notes.data.NoteWithItems
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.reminders.ReminderCleanup
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

@HiltViewModel
class EditViewModel @Inject constructor(
    private val repository: NotesRepository,
    private val cleanup: ReminderCleanup,
) : ViewModel() {
    fun observeNote(noteId: String): Flow<NoteWithItems?> = repository.observeNote(noteId)

    fun save(noteId: String, body: String, onSaved: () -> Unit) =
        save(noteId, null, body, onSaved)

    fun addItem(noteId: String, text: String, onSaved: () -> Unit) {
        viewModelScope.launch {
            if (text.isNotBlank() && repository.getNote(noteId) != null) {
                repository.appendItems(noteId, listOf(text))
            }
            onSaved()
        }
    }

    fun save(noteId: String, itemId: String?, body: String, onSaved: () -> Unit) {
        viewModelScope.launch {
            if (itemId != null) {
                // A blank edit keeps the item; deletion has its own menu action.
                if (body.isNotBlank()) repository.updateItemText(itemId, body)
                onSaved()
                return@launch
            }
            val note = repository.getNote(noteId)
            when {
                note == null -> Unit
                body.isBlank() && note.note.kind == NoteKind.TEXT && note.activeItems.isEmpty() -> {
                    cleanup.cancelForNote(noteId)
                    repository.deleteNote(noteId)
                }
                else -> repository.updateBody(noteId, body)
            }
            onSaved()
        }
    }
}
