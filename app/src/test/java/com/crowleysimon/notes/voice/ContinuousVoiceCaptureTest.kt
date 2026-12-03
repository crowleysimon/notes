package com.crowleysimon.notes.voice

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ContinuousVoiceCaptureTest {
    private class FakeSpeechEngine : SpeechEngine {
        override var listener: SpeechEngine.Listener? = null
        val started = mutableListOf<String>()
        var stopCalls = 0
        var cancelCalls = 0

        override fun start(languageTag: String) {
            started += languageTag
        }

        override fun stop() {
            stopCalls++
        }

        override fun cancel() {
            cancelCalls++
        }
    }

    @Test
    fun `final results accumulate and restart while listening`() = runTest {
        val engine = FakeSpeechEngine()
        val capture = ContinuousVoiceCapture(engine, backgroundScope)

        capture.start()
        engine.listener!!.onFinal("Call Mum")
        engine.listener!!.onFinal("about the shed")
        advanceTimeBy(ContinuousVoiceCapture.RESTART_DELAY_MILLIS + 1)

        assertEquals("Call Mum about the shed", capture.transcript.value)
        assertEquals(VoiceState.Listening, capture.state.value)
        assertTrue(engine.started.size >= 2)
    }

    @Test
    fun `final results are exposed as separate utterances`() = runTest {
        val engine = FakeSpeechEngine()
        val capture = ContinuousVoiceCapture(engine, backgroundScope)

        capture.start()
        engine.listener!!.onFinal("Milk")
        engine.listener!!.onFinal("Eggs")

        assertEquals(listOf("Milk", "Eggs"), capture.utterances.value)
    }

    @Test
    fun `partial results replace the live tail`() = runTest {
        val engine = FakeSpeechEngine()
        val capture = ContinuousVoiceCapture(engine, backgroundScope)

        capture.start()
        engine.listener!!.onFinal("Call Mum")
        engine.listener!!.onPartial("about")
        engine.listener!!.onPartial("about the shed")

        assertEquals("Call Mum about the shed", capture.transcript.value)
    }

    @Test
    fun `stop flushes and returns to idle after final result`() = runTest {
        val engine = FakeSpeechEngine()
        val capture = ContinuousVoiceCapture(engine, backgroundScope)

        capture.start()
        capture.stop()
        engine.listener!!.onFinal("Done")
        advanceUntilIdle()

        assertEquals(VoiceState.Idle, capture.state.value)
        assertEquals("Done", capture.transcript.value)
        assertEquals(1, engine.stopCalls)
        assertEquals(1, engine.started.size)
    }

    @Test
    fun `stop during the restart gap goes idle immediately`() = runTest {
        val engine = FakeSpeechEngine()
        val capture = ContinuousVoiceCapture(engine, backgroundScope)

        capture.start()
        engine.listener!!.onFinal("hello")
        capture.stop()
        advanceTimeBy(ContinuousVoiceCapture.RESTART_DELAY_MILLIS + 1)

        assertEquals(VoiceState.Idle, capture.state.value)
        assertEquals(1, engine.started.size)
        assertEquals(0, engine.stopCalls)
    }

    @Test
    fun `no match restarts listening`() = runTest {
        val engine = FakeSpeechEngine()
        val capture = ContinuousVoiceCapture(engine, backgroundScope)

        capture.start()
        engine.listener!!.onError(VoiceError.NoMatch)
        advanceTimeBy(ContinuousVoiceCapture.RESTART_DELAY_MILLIS + 1)

        assertEquals(VoiceState.Listening, capture.state.value)
        assertTrue(engine.started.size >= 2)
    }

    @Test
    fun `permission error surfaces and stops listening`() = runTest {
        val engine = FakeSpeechEngine()
        val capture = ContinuousVoiceCapture(engine, backgroundScope)

        capture.start()
        engine.listener!!.onError(VoiceError.PermissionDenied)
        advanceUntilIdle()

        assertEquals(VoiceState.Error(VoiceError.PermissionDenied), capture.state.value)
        engine.listener!!.onFinal("ignored")
        advanceUntilIdle()
        assertEquals("", capture.transcript.value)
    }

    @Test
    fun `cancel clears transcript and engine state`() = runTest {
        val engine = FakeSpeechEngine()
        val capture = ContinuousVoiceCapture(engine, backgroundScope)

        capture.start()
        engine.listener!!.onPartial("half a thought")
        capture.cancel()

        assertEquals("", capture.transcript.value)
        assertEquals(VoiceState.Idle, capture.state.value)
        assertEquals(1, engine.cancelCalls)
    }
}
