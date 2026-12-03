package com.crowleysimon.notes.testing

import com.crowleysimon.notes.voice.VoiceCapture
import com.crowleysimon.notes.voice.VoiceError
import com.crowleysimon.notes.voice.VoiceState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class FakeVoiceCapture : VoiceCapture {
    private val _state = MutableStateFlow<VoiceState>(VoiceState.Idle)
    override val state: StateFlow<VoiceState> = _state

    private val _transcript = MutableStateFlow("")
    override val transcript: StateFlow<String> = _transcript

    private val _utterances = MutableStateFlow<List<String>>(emptyList())
    override val utterances: StateFlow<List<String>> = _utterances

    override val amplitude: StateFlow<Float> = MutableStateFlow(0f)

    var startCount = 0
        private set

    override fun start() {
        startCount++
        _state.value = VoiceState.Listening
    }

    override fun stop() {
        _state.value = VoiceState.Idle
    }

    override fun cancel() {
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

    fun fail(kind: VoiceError) {
        _state.value = VoiceState.Error(kind)
    }
}
