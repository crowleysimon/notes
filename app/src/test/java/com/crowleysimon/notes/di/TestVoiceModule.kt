package com.crowleysimon.notes.di

import com.crowleysimon.notes.voice.VoiceCapture
import com.crowleysimon.notes.voice.VoiceError
import com.crowleysimon.notes.voice.VoiceState
import dagger.Module
import dagger.Provides
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class RecordingVoiceCapture : VoiceCapture {
    private val _state = MutableStateFlow<VoiceState>(VoiceState.Idle)
    override val state: StateFlow<VoiceState> = _state

    private val _transcript = MutableStateFlow("")
    override val transcript: StateFlow<String> = _transcript

    private val _utterances = MutableStateFlow<List<String>>(emptyList())
    override val utterances: StateFlow<List<String>> = _utterances

    override val amplitude: StateFlow<Float> = MutableStateFlow(0f)

    @Volatile
    var cancelled = false
        private set

    @Volatile
    var stopped = false
        private set

    /**
     * When true, [stop] records the stop but leaves the state at Listening until
     * [releaseStop], so `DictateViewModel`'s flush window stays observably open.
     * Default false: every other test sees the immediate stop it always did.
     */
    @Volatile
    private var stopHeld = false

    @Volatile
    private var releasePending = false

    override fun start() {
        cancelled = false
        stopped = false
        _state.value = VoiceState.Listening
    }

    override fun stop() {
        stopped = true
        if (stopHeld) releasePending = true else _state.value = VoiceState.Idle
    }

    fun holdStop() {
        stopHeld = true
    }

    fun releaseStop() {
        stopHeld = false
        if (releasePending) {
            releasePending = false
            _state.value = VoiceState.Idle
        }
    }

    override fun cancel() {
        cancelled = true
        _state.value = VoiceState.Idle
        _transcript.value = ""
        _utterances.value = emptyList()
    }

    /** Clears all session state so shared-component tests start clean. */
    fun reset() {
        cancelled = false
        stopped = false
        stopHeld = false
        releasePending = false
        _state.value = VoiceState.Idle
        _transcript.value = ""
        _utterances.value = emptyList()
    }

    fun emit(text: String) {
        _transcript.value = text
    }

    fun emitUtterances(vararg texts: String) {
        _utterances.value = texts.toList()
        _transcript.value = texts.joinToString(" ")
    }

    /**
     * Puts the capture into an error state the way a recognizer failure would.
     * The production binding is the documented fake in every Hilt test; the rows
     * this drives (DICT-10/11) claim the screen's response, not the failure
     * detection — that half stays on VOICE-1 and the device checklist.
     */
    fun fail(kind: VoiceError) {
        _state.value = VoiceState.Error(kind)
    }
}

@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [VoiceModule::class])
object TestVoiceModule {
    @Provides
    @Singleton
    fun provideVoiceCapture(): VoiceCapture = RecordingVoiceCapture()
}
