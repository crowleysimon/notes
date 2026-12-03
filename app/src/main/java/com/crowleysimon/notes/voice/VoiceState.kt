package com.crowleysimon.notes.voice

sealed interface VoiceState {
    data object Idle : VoiceState
    data object Listening : VoiceState
    data class Error(val kind: VoiceError) : VoiceState
}

enum class VoiceError {
    PermissionDenied,
    RecognizerUnavailable,
    Network,
    NoMatch,
    Other,
}
