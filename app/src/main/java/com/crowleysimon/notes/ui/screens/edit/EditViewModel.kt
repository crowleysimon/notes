package com.crowleysimon.notes.ui.screens.edit

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.crowleysimon.notes.data.NoteKind
import com.crowleysimon.notes.data.NoteWithItems
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.data.TextSaveResult
import com.crowleysimon.notes.reminders.ReminderCleanup
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

@HiltViewModel
class EditViewModel @Inject constructor(
    private val repository: NotesRepository,
    private val cleanup: ReminderCleanup,
    private val savedState: SavedStateHandle,
) : ViewModel() {
    private val inFlight = AtomicBoolean(false)

    fun observeNote(noteId: String): Flow<NoteWithItems?> = repository.observeNote(noteId)

    fun save(noteId: String, body: String, onResult: (Boolean) -> Unit) = save(noteId, null, body, onResult)

    fun addItem(noteId: String, text: String, onResult: (Boolean) -> Unit) {
        addItem(noteId, text, operationId(noteId, "item")) { result -> onResult(result == TextSaveResult.Saved) }
    }

    fun addItem(noteId: String, text: String, attemptId: String, onResult: (TextSaveResult) -> Unit) {
        if (!inFlight.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                val result = try {
                    if (text.isNotBlank() && repository.getNote(noteId) != null) {
                        val items = repository.appendItems(noteId, listOf(text), attemptId)
                        if (items.isNotEmpty() || repository.getWriteOperation(attemptId) != null) {
                            TextSaveResult.Saved
                        } else {
                            TextSaveResult.Missing
                        }
                    } else if (text.isBlank()) {
                        TextSaveResult.Saved
                    } else {
                        TextSaveResult.Missing
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    TextSaveResult.Failed
                }
                if (result == TextSaveResult.Saved) savedState.remove<String>(key(noteId, "item"))
                onResult(result)
            } finally {
                inFlight.set(false)
            }
        }
    }

    fun save(noteId: String, itemId: String?, body: String, onResult: (Boolean) -> Unit) {
        save(noteId, itemId, body, null, operationId(noteId, itemId ?: "note")) {
            onResult(it == TextSaveResult.Saved)
        }
    }

    fun save(
        noteId: String,
        itemId: String?,
        body: String,
        expectedRevision: Long?,
        attemptId: String,
        onResult: (TextSaveResult) -> Unit,
    ) {
        if (!inFlight.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                val result = try {
                    if (itemId != null) {
                        val target = repository.getNote(noteId)
                        when {
                            body.isBlank() -> TextSaveResult.Saved
                            target?.activeItems?.any { it.id == itemId } != true -> TextSaveResult.Missing
                            else -> {
                                repository.updateItemText(itemId, body)
                                TextSaveResult.Saved
                            }
                        }
                    } else {
                        val note = repository.getNote(noteId)
                        when {
                            note == null -> if (body.isBlank()) TextSaveResult.Saved else TextSaveResult.Missing
                            body.isBlank() && note.note.kind == NoteKind.TEXT && note.activeItems.isEmpty() -> {
                                cleanup.cancelForNote(noteId)
                                repository.deleteNote(noteId)
                                TextSaveResult.Saved
                            }
                            else -> repository.updateText(noteId, body, expectedRevision ?: note.note.revision)
                        }
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    TextSaveResult.Failed
                }
                if (result == TextSaveResult.Saved) savedState.remove<String>(key(noteId, itemId ?: "note"))
                onResult(result)
            } finally {
                inFlight.set(false)
            }
        }
    }

    /** Recreated editors must retain the operation token as well as the user-entered text. */
    fun operationId(noteId: String, itemId: String): String = savedState[key(noteId, itemId)] ?: run {
        UUID.randomUUID().toString().also { savedState[key(noteId, itemId)] = it }
    }

    private fun key(noteId: String, itemId: String) = "editorOperation:$noteId:$itemId"
}
