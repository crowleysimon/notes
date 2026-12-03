package com.crowleysimon.notes.voice

import kotlinx.coroutines.flow.StateFlow

interface VoiceCapture {
    val state: StateFlow<VoiceState>
    val transcript: StateFlow<String>
    val utterances: StateFlow<List<String>>
    val amplitude: StateFlow<Float>
    fun start()
    fun stop()
    fun cancel()
}
