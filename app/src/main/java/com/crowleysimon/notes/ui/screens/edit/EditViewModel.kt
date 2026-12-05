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

    fun save(noteId: String, body: String, onResult: (Boolean) -> Unit) =
        save(noteId, null, body, onResult)

    /**
     * Reports true only when the typed text was actually appended (or there
     * was no text to lose). A non-blank item whose note was deleted while
     * the editor was open must report false instead of a false success, so
     * the caller keeps the draft on screen rather than silently dropping it.
     */
    fun addItem(noteId: String, text: String, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            if (text.isBlank()) {
                onResult(true)
                return@launch
            }
            if (repository.getNote(noteId) == null) {
                onResult(false)
                return@launch
            }
            onResult(repository.appendItems(noteId, listOf(text)).isNotEmpty())
        }
    }

    fun save(noteId: String, itemId: String?, body: String, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            if (itemId != null) {
                // A blank edit keeps the item; deletion has its own menu action.
                if (body.isBlank()) {
                    onResult(true)
                    return@launch
                }
                val target = repository.getNote(noteId)
                if (target?.activeItems?.any { it.id == itemId } != true) {
                    onResult(false)
                    return@launch
                }
                repository.updateItemText(itemId, body)
                onResult(true)
                return@launch
            }
            val note = repository.getNote(noteId)
            if (note == null) {
                // Nothing typed was lost on a blank body; non-blank text
                // whose note is gone is a failure the caller must surface.
                onResult(body.isBlank())
                return@launch
            }
            when {
                body.isBlank() && note.note.kind == NoteKind.TEXT && note.activeItems.isEmpty() -> {
                    cleanup.cancelForNote(noteId)
                    repository.deleteNote(noteId)
                }
                else -> repository.updateBody(noteId, body)
            }
            onResult(true)
        }
    }
}
