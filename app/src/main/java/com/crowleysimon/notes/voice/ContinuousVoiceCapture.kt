package com.crowleysimon.notes.voice

import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@Singleton
class ContinuousVoiceCapture @Inject constructor(
    private val engine: SpeechEngine,
    private val scope: CoroutineScope,
) : VoiceCapture, SpeechEngine.Listener {
    private val _state = MutableStateFlow<VoiceState>(VoiceState.Idle)
    override val state: StateFlow<VoiceState> = _state.asStateFlow()

    private val _transcript = MutableStateFlow("")
    override val transcript: StateFlow<String> = _transcript.asStateFlow()

    private val _utterances = MutableStateFlow<List<String>>(emptyList())
    override val utterances: StateFlow<List<String>> = _utterances.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    override val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    private val finished = StringBuilder()

    @Volatile
    private var active = false

    @Volatile
    private var stopping = false

    private var restartJob: Job? = null

    init {
        engine.listener = this
    }

    override fun start() {
        restartJob?.cancel()
        restartJob = null
        finished.clear()
        _transcript.value = ""
        _utterances.value = emptyList()
        _amplitude.value = 0f
        active = true
        stopping = false
        _state.value = VoiceState.Listening
        engine.start(Locale.getDefault().toLanguageTag())
    }

    override fun stop() {
        if (!active || stopping) return
        val pendingRestart = restartJob
        if (pendingRestart != null && pendingRestart.isActive) {
            pendingRestart.cancel()
            restartJob = null
            active = false
            stopping = false
            _state.value = VoiceState.Idle
        } else {
            stopping = true
            engine.stop()
        }
    }

    override fun cancel() {
        restartJob?.cancel()
        restartJob = null
        active = false
        stopping = false
        finished.clear()
        _transcript.value = ""
        _utterances.value = emptyList()
        _amplitude.value = 0f
        engine.cancel()
        _state.value = VoiceState.Idle
    }

    override fun onPartial(text: String) {
        if (!active) return
        _transcript.value = composeTranscript(text)
    }

    override fun onFinal(text: String) {
        if (!active) return
        finished.append(if (finished.isEmpty()) text else " $text")
        if (text.isNotBlank()) {
            _utterances.value = _utterances.value + text
        }
        _transcript.value = composeTranscript("")
        if (stopping) {
            active = false
            stopping = false
            _state.value = VoiceState.Idle
        } else {
            scheduleRestart()
        }
    }

    override fun onRms(level: Float) {
        _amplitude.value = level
    }

    override fun onError(error: VoiceError) {
        if (!active) return
        when {
            error == VoiceError.NoMatch && !stopping -> scheduleRestart()
            stopping -> {
                active = false
                stopping = false
                _state.value = VoiceState.Idle
            }
            else -> {
                active = false
                stopping = false
                _state.value = VoiceState.Error(error)
            }
        }
    }

    override fun onEndOfSpeech() {
        _amplitude.value = 0f
    }

    private fun scheduleRestart() {
        restartJob?.cancel()
        restartJob = scope.launch {
            delay(RESTART_DELAY_MILLIS)
            if (active && !stopping) {
                engine.start(Locale.getDefault().toLanguageTag())
            }
            restartJob = null
        }
    }

    private fun composeTranscript(partial: String): String {
        val prefix = finished.toString()
        return when {
            prefix.isEmpty() -> partial
            partial.isEmpty() -> prefix
            else -> "$prefix $partial"
        }
    }

    companion object {
        const val RESTART_DELAY_MILLIS = 250L
    }
}
