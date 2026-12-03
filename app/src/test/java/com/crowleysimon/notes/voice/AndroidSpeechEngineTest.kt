package com.crowleysimon.notes.voice

import android.os.Bundle
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AndroidSpeechEngineTest {
    private class RecordingListener : SpeechEngine.Listener {
        val finals = mutableListOf<String>()
        val errors = mutableListOf<VoiceError>()

        override fun onPartial(text: String) = Unit

        override fun onFinal(text: String) {
            finals += text
        }

        override fun onRms(level: Float) = Unit

        override fun onError(error: VoiceError) {
            errors += error
        }

        override fun onEndOfSpeech() = Unit
    }

    private lateinit var engine: AndroidSpeechEngine
    private lateinit var listener: RecordingListener

    @Before
    fun setUp() {
        engine = AndroidSpeechEngine(ApplicationProvider.getApplicationContext())
        listener = RecordingListener()
        engine.listener = listener
    }

    @Test
    fun `blank results fall through to no match`() {
        engine.onResults(Bundle())

        assertEquals(listOf(VoiceError.NoMatch), listener.errors)
        assertTrue(listener.finals.isEmpty())
    }

    @Test
    fun `null results fall through to no match`() {
        engine.onResults(null)

        assertEquals(listOf(VoiceError.NoMatch), listener.errors)
    }

    @Test
    fun `results emit the recognised text`() {
        val results = Bundle().apply {
            putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("Call Mum"))
        }

        engine.onResults(results)

        assertEquals(listOf("Call Mum"), listener.finals)
        assertTrue(listener.errors.isEmpty())
    }

    @Test
    fun `client and busy errors are retryable`() {
        engine.onError(SpeechRecognizer.ERROR_CLIENT)
        engine.onError(SpeechRecognizer.ERROR_RECOGNIZER_BUSY)

        assertEquals(listOf(VoiceError.NoMatch, VoiceError.NoMatch), listener.errors)
    }

    @Test
    fun `permission network no match and unknown errors map`() {
        engine.onError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
        engine.onError(SpeechRecognizer.ERROR_NETWORK)
        engine.onError(SpeechRecognizer.ERROR_NETWORK_TIMEOUT)
        engine.onError(SpeechRecognizer.ERROR_NO_MATCH)
        engine.onError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        engine.onError(SpeechRecognizer.ERROR_SERVER)

        assertEquals(
            listOf(
                VoiceError.PermissionDenied,
                VoiceError.Network,
                VoiceError.Network,
                VoiceError.NoMatch,
                VoiceError.NoMatch,
                VoiceError.Other,
            ),
            listener.errors,
        )
    }
}
