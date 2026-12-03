package com.crowleysimon.notes.ui.screens.dictate

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.reminders.ReminderCleanup
import com.crowleysimon.notes.voice.VoiceCapture
import com.crowleysimon.notes.voice.VoiceState
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

sealed interface CaptureMode {
    data object Listening : CaptureMode
    data object Saving : CaptureMode

    /**
     * A stop that heard nothing. Capture is over — the microphone is off — so
     * the user gets an explicit way to try again instead of a silent restart.
     */
    data object NothingHeard : CaptureMode

    /**
     * A save that timed out or threw. It keeps the captured words so Retry can
     * write the same transcript without asking the user to dictate again.
     */
    data class SaveFailed(
        val appendToNoteId: String?,
        val text: String,
        val utterances: List<String>,
        val onTypedNoteCreated: ((String) -> Unit)? = null,
    ) : CaptureMode

    data class Saved(val noteId: String, val appendedItemIds: List<String>) : CaptureMode
}

@HiltViewModel
class DictateViewModel @Inject constructor(
    private val repository: NotesRepository,
    private val voice: VoiceCapture,
    private val cleanup: ReminderCleanup,
) : ViewModel() {
    val voiceState: StateFlow<VoiceState> = voice.state
    val transcript: StateFlow<String> = voice.transcript
    val amplitude: StateFlow<Float> = voice.amplitude

    private val _mode = MutableStateFlow<CaptureMode>(CaptureMode.Listening)
    val mode: StateFlow<CaptureMode> = _mode.asStateFlow()

    private val _permissionDenied = MutableStateFlow(false)
    val permissionDenied: StateFlow<Boolean> = _permissionDenied.asStateFlow()

    private val _permissionPending = MutableStateFlow(true)
    val permissionPending: StateFlow<Boolean> = _permissionPending.asStateFlow()

    fun onPermissionDenied() {
        _permissionDenied.value = true
    }

    fun startListening() {
        _permissionDenied.value = false
        _permissionPending.value = false
        _mode.value = CaptureMode.Listening
        voice.start()
    }

    /** OK from the "Nothing heard" state: reopen the microphone deliberately. */
    fun tryAgain() {
        if (_mode.value != CaptureMode.NothingHeard) return
        startListening()
    }

    fun stopAndSave(appendToNoteId: String?) {
        if (!_mode.compareAndSet(CaptureMode.Listening, CaptureMode.Saving)) return
        viewModelScope.launch {
            try {
                voice.stop()
                withTimeoutOrNull(FLUSH_TIMEOUT_MILLIS) {
                    voice.state.first { it == VoiceState.Idle }
                }
                val text = voice.transcript.value.trim()
                if (text.isEmpty()) {
                    // Close the engine if the flush timed out; the stop must not
                    // leave the microphone open behind a screen that has nothing
                    // to save.
                    voice.cancel()
                    _mode.compareAndSet(CaptureMode.Saving, CaptureMode.NothingHeard)
                    return@launch
                }
                val utterances = voice.utterances.value.map { it.trim() }.filter { it.isNotEmpty() }
                save(appendToNoteId, text, utterances)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                reportSaveFailure(appendToNoteId)
            }
        }
    }

    fun retrySave() {
        val failed = _mode.value as? CaptureMode.SaveFailed ?: return
        if (!_mode.compareAndSet(failed, CaptureMode.Saving)) return
        viewModelScope.launch {
            try {
                if (failed.onTypedNoteCreated != null) {
                    saveTypedNote(failed.text, failed.onTypedNoteCreated)
                } else {
                    save(failed.appendToNoteId, failed.text, failed.utterances)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _mode.compareAndSet(CaptureMode.Saving, failed)
            }
        }
    }

    fun discardSave() {
        if (_mode.value !is CaptureMode.SaveFailed) return
        voice.cancel()
        _mode.value = CaptureMode.Listening
    }

    /**
     * Bounds the repository write. A timeout returns null, which becomes the
     * same retryable state as a thrown exception, so Saving can never outlive
     * a hung DAO call. The watchdog waits on the real-time scheduler: a
     * virtual-time timeout can fire in a unit test while a real DAO write is
     * still in flight, which would make a healthy save fail.
     */
    private suspend fun <T> runBoundedWrite(block: suspend () -> T): T? {
        val write = viewModelScope.async { block() }
        val completed = withContext(Dispatchers.Default) {
            withTimeoutOrNull(SAVE_TIMEOUT_MILLIS) { write.await() }
        }
        if (completed == null) {
            write.cancel()
        }
        return completed
    }

    private suspend fun save(appendToNoteId: String?, text: String, utterances: List<String>) {
        val saved = runBoundedWrite {
            if (appendToNoteId != null) {
                CaptureMode.Saved(
                    appendToNoteId,
                    repository.appendItems(
                        appendToNoteId,
                        utterances.ifEmpty { listOf(text) },
                    ),
                )
            } else {
                CaptureMode.Saved(repository.createTextNote(text), emptyList())
            }
        } ?: CaptureMode.SaveFailed(appendToNoteId, text, utterances)
        _mode.compareAndSet(CaptureMode.Saving, saved)
    }

    private suspend fun saveTypedNote(text: String, onCreated: (String) -> Unit) {
        val noteId = runBoundedWrite { repository.createTextNote(text) }
        if (noteId != null) {
            _mode.compareAndSet(CaptureMode.Saving, CaptureMode.Saved(noteId, emptyList()))
            onCreated(noteId)
        } else {
            _mode.compareAndSet(
                CaptureMode.Saving,
                CaptureMode.SaveFailed(
                    appendToNoteId = null,
                    text = text,
                    utterances = emptyList(),
                    onTypedNoteCreated = onCreated,
                ),
            )
        }
    }

    private fun reportSaveFailure(appendToNoteId: String?) {
        val text = voice.transcript.value.trim()
        if (text.isEmpty()) {
            voice.cancel()
            _mode.compareAndSet(CaptureMode.Saving, CaptureMode.Listening)
            return
        }
        _mode.compareAndSet(
            CaptureMode.Saving,
            CaptureMode.SaveFailed(
                appendToNoteId = appendToNoteId,
                text = text,
                utterances = voice.utterances.value.map { it.trim() }.filter { it.isNotEmpty() },
            ),
        )
    }

    fun undo() {
        val saved = _mode.value as? CaptureMode.Saved ?: return
        viewModelScope.launch {
            if (saved.appendedItemIds.isNotEmpty()) {
                saved.appendedItemIds.forEach { itemId ->
                    cleanup.cancelForItem(saved.noteId, itemId)
                    repository.deleteItem(itemId)
                }
            } else {
                cleanup.cancelForNote(saved.noteId)
                repository.deleteNote(saved.noteId)
            }
            voice.cancel()
            startListening()
        }
    }

    fun createTypedNote(onCreated: (String) -> Unit) = createTypedNote(null, onCreated)

    fun createTypedNote(appendToNoteId: String?, onCreated: (String) -> Unit) {
        // The typed fallback is also the escape from "Nothing heard"; both are
        // capture states, so both may hand over to Saving.
        if (!_mode.compareAndSet(CaptureMode.Listening, CaptureMode.Saving) &&
            !_mode.compareAndSet(CaptureMode.NothingHeard, CaptureMode.Saving)
        ) {
            return
        }
        viewModelScope.launch {
            if (appendToNoteId != null) {
                // Add item opens an item editor for this checklist; no note is
                // created. Mirrors stopAndSave's append mode.
                onCreated(appendToNoteId)
            } else {
                val text = voice.transcript.value.trim()
                try {
                    saveTypedNote(text, onCreated)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    _mode.compareAndSet(
                        CaptureMode.Saving,
                        CaptureMode.SaveFailed(
                            appendToNoteId = null,
                            text = text,
                            utterances = emptyList(),
                            onTypedNoteCreated = onCreated,
                        ),
                    )
                }
            }
        }
    }

    fun onLeave(appendToNoteId: String?) {
        when {
            _mode.value !is CaptureMode.Listening -> Unit
            voice.transcript.value.isBlank() -> cancel()
            else -> stopAndSave(appendToNoteId)
        }
    }

    fun cancel() {
        voice.cancel()
    }

    override fun onCleared() {
        voice.cancel()
    }

    companion object {
        const val FLUSH_TIMEOUT_MILLIS = 1_500L
        const val SAVE_TIMEOUT_MILLIS = 5_000L
    }
}
