package com.crowleysimon.notes.ui.screens.dictate

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.reminders.ReminderCleanup
import java.util.UUID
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
        val operationId: String? = null,
        val reconciling: Boolean = false,
    ) : CaptureMode

    data class Saved(val noteId: String, val appendedItemIds: List<String>) : CaptureMode
}

@HiltViewModel
class DictateViewModel @Inject constructor(
    private val repository: NotesRepository,
    private val voice: VoiceCapture,
    private val cleanup: ReminderCleanup,
    private val savedState: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
    val voiceState: StateFlow<VoiceState> = voice.state
    val transcript: StateFlow<String> = voice.transcript
    val amplitude: StateFlow<Float> = voice.amplitude

    private data class BoundedWrite<T>(val value: T?, val pending: Boolean)

    private val _mode = MutableStateFlow<CaptureMode>(CaptureMode.Listening)
    private var pendingDiscard: (() -> Unit)? = null
    private var pendingBack: (() -> Unit)? = null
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
        if (failed.reconciling || pendingDiscard != null) return
        if (!_mode.compareAndSet(failed, CaptureMode.Saving)) return
        viewModelScope.launch {
            try {
                if (failed.onTypedNoteCreated != null) {
                    saveTypedNote(failed.text, failed.onTypedNoteCreated, failed.operationId)
                } else {
                    save(failed.appendToNoteId, failed.text, failed.utterances, failed.operationId)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _mode.compareAndSet(CaptureMode.Saving, failed)
            }
        }
    }

    fun discardSave(onDiscarded: () -> Unit = {}) {
        val failed = _mode.value as? CaptureMode.SaveFailed ?: return
        if (pendingDiscard != null || pendingBack != null) return
        if (failed.reconciling) {
            // Navigation cannot report a discard while a transactional write can still commit.
            // Keep the operation and its SavedState token until its result is known.
            pendingDiscard = onDiscarded
            return
        }
        savedState.remove<String>(PENDING_OPERATION_KEY)
        voice.cancel()
        _mode.value = CaptureMode.Listening
        onDiscarded()
    }

    fun backFromFailed(onBack: () -> Unit) {
        val failed = _mode.value as? CaptureMode.SaveFailed ?: return onBack()
        if (pendingDiscard != null || pendingBack != null) return
        if (failed.reconciling) {
            // Back must not hide a commit either. Unlike Discard, a definite failure retains
            // the failed draft and only performs the requested navigation.
            pendingBack = onBack
        } else {
            onBack()
        }
    }

    private suspend fun <T : Any> runBoundedWrite(
        token: String,
        block: suspend () -> T,
        onCompleted: (T) -> Unit,
    ): BoundedWrite<T> {
        val write = viewModelScope.async { block() }
        val completed = withContext(Dispatchers.Default) {
            withTimeoutOrNull(SAVE_TIMEOUT_MILLIS) { write.await() }
        }
        // A timeout and the write can complete at the same boundary. Reading an already
        // completed deferred distinguishes that commit from a genuinely unresolved write.
        if (completed == null && write.isCompleted) return BoundedWrite(write.await(), pending = false)
        val pending = completed == null
        if (pending) {
            // Do not offer Retry until the original operation has committed or failed. Cancellation is
            // not evidence that a transactional write rolled back; the persisted token closes that gap.
            viewModelScope.launch {
                try {
                    onCompleted(write.await())
                } catch (_: CancellationException) {
                    finishPendingFailure(token)
                } catch (_: Exception) {
                    finishPendingFailure(token)
                }
            }
        }
        return BoundedWrite(completed, pending)
    }

    private fun beginOperation(): String = savedState[PENDING_OPERATION_KEY]
        ?: UUID.randomUUID().toString().also { savedState[PENDING_OPERATION_KEY] = it }

    private fun showSaved(operationId: String, saved: CaptureMode.Saved): Boolean {
        val state = _mode.value
        if (state !is CaptureMode.Saving && state !is CaptureMode.SaveFailed) return false
        if (!finishOperation(operationId)) return false
        // A late confirmed write is always terminal, including after requested Discard. The
        // user must see Saved with Undo/Edit/Done rather than navigate away from hidden data.
        pendingDiscard = null
        pendingBack = null
        _mode.value = saved
        return true
    }

    private fun finishPendingFailure(operationId: String) {
        if (!finishOperation(operationId)) return
        val onDiscarded = pendingDiscard
        val onBack = pendingBack
        pendingDiscard = null
        pendingBack = null
        if (onDiscarded != null) {
            voice.cancel()
            _mode.value = CaptureMode.Listening
            onDiscarded()
            return
        }
        (_mode.value as? CaptureMode.SaveFailed)?.let {
            _mode.value = it.copy(reconciling = false)
        }
        // Back is not Discard: a definite failure still leaves the retryable draft intact.
        onBack?.invoke()
    }

    private fun finishOperation(operationId: String): Boolean {
        if (savedState.get<String>(PENDING_OPERATION_KEY) != operationId) return false
        savedState.remove<String>(PENDING_OPERATION_KEY)
        val state = _mode.value
        return state is CaptureMode.Saving ||
            (state is CaptureMode.SaveFailed && state.reconciling)
    }

    private suspend fun save(appendToNoteId: String?, text: String, utterances: List<String>, operationId: String? = null) {
        val token = operationId ?: beginOperation()
        val outcome = runBoundedWrite(token,
            block = {
                if (appendToNoteId != null) {
                    CaptureMode.Saved(
                        appendToNoteId,
                        repository.appendItems(appendToNoteId, utterances.ifEmpty { listOf(text) }, token),
                    )
                } else {
                    CaptureMode.Saved(repository.createTextNote(text, token), emptyList())
                }
            },
            onCompleted = { showSaved(token, it) },
        )
        val saved = outcome.value ?: CaptureMode.SaveFailed(
            appendToNoteId, text, utterances, operationId = token,
            reconciling = outcome.pending,
        )
        if (saved is CaptureMode.SaveFailed) {
            _mode.compareAndSet(CaptureMode.Saving, saved)
            if (!saved.reconciling) finishOperation(token)
        } else if (saved is CaptureMode.Saved) {
            showSaved(token, saved)
        }
    }

    private suspend fun saveTypedNote(text: String, onCreated: (String) -> Unit, operationId: String? = null) {
        val token = operationId ?: beginOperation()
        val outcome = runBoundedWrite(token,
            block = { repository.createTextNote(text, token) },
            onCompleted = { id ->
                if (showSaved(token, CaptureMode.Saved(id, emptyList()))) {
                    onCreated(id)
                }
            },
        )
        val noteId = outcome.value
        if (noteId != null) {
            if (showSaved(token, CaptureMode.Saved(noteId, emptyList()))) {
                onCreated(noteId)
            }
        } else {
            val failed = CaptureMode.SaveFailed(
                appendToNoteId = null,
                text = text,
                utterances = emptyList(),
                onTypedNoteCreated = onCreated,
                operationId = token,
                reconciling = outcome.pending,
            )
            _mode.compareAndSet(CaptureMode.Saving, failed)
            if (!failed.reconciling) finishOperation(token)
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
                operationId = savedState[PENDING_OPERATION_KEY],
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
                            operationId = savedState[PENDING_OPERATION_KEY],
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
        private const val PENDING_OPERATION_KEY = "dictate.pendingOperationId"
    }
}
