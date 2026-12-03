package com.crowleysimon.notes.ui.screens.dictate

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.voice.VoiceError
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class VoiceErrorCopyTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `launcher denial asks for the microphone permission`() {
        assertEquals(
            "Microphone permission needed.",
            voiceErrorCopy(context, permissionDenied = true, error = null),
        )
    }

    @Test
    fun `engine permission error asks for the microphone permission`() {
        assertEquals(
            "Microphone permission needed.",
            voiceErrorCopy(context, permissionDenied = false, error = VoiceError.PermissionDenied),
        )
    }

    @Test
    fun `recognizer unavailable is reported`() {
        assertEquals(
            "Voice input unavailable.",
            voiceErrorCopy(context, permissionDenied = false, error = VoiceError.RecognizerUnavailable),
        )
    }

    @Test
    fun `network error is reported`() {
        assertEquals(
            "Voice input needs a connection.",
            voiceErrorCopy(context, permissionDenied = false, error = VoiceError.Network),
        )
    }

    @Test
    fun `unknown error falls back to the generic copy`() {
        assertEquals(
            "Voice input failed.",
            voiceErrorCopy(context, permissionDenied = false, error = VoiceError.Other),
        )
    }
}
