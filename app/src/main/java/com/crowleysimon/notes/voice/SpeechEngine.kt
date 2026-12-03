package com.crowleysimon.notes.voice

interface SpeechEngine {
    interface Listener {
        fun onPartial(text: String)
        fun onFinal(text: String)
        fun onRms(level: Float)
        fun onError(error: VoiceError)
        fun onEndOfSpeech()
    }

    var listener: Listener?
    fun start(languageTag: String)
    fun stop()
    fun cancel()
}
