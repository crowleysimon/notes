package com.crowleysimon.notes

import android.Manifest
import android.app.Application
import android.content.Intent
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.di.RecordingVoiceCapture
import com.crowleysimon.notes.testing.robots.NotesAppRobot
import com.crowleysimon.notes.voice.VoiceCapture
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class CaptureFlowTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val app = NotesAppRobot()

    @Inject
    lateinit var voiceCapture: VoiceCapture

    @Inject
    lateinit var database: NotesDatabase

    @Inject
    lateinit var repository: NotesRepository

    @Before
    fun setUp() {
        hiltRule.inject()
        val application = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(application).grantPermissions(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.POST_NOTIFICATIONS,
        )
        (voiceCapture as RecordingVoiceCapture).reset()
        runBlocking { database.clearAllTables() }
    }

    @Test
    fun dictationSavesAndOffersUndo() {
        app.capture.startByTap()
        app.capture.assertListening()

        app.runOnIdle {
            (voiceCapture as RecordingVoiceCapture).emit("Call Mum tomorrow")
        }

        app.capture.stopByTap()
        app.capture.assertSaved()
        app.capture.assertUndoOffered()
    }

    @Test
    fun dictationDiscardsWhenNotificationIntentNavigatesAwayWithNoSpeech() {
        app.capture.startByTap()
        app.capture.assertListening()
        val capture = voiceCapture as RecordingVoiceCapture

        navigateAwayToNote()

        app.await(timeoutMillis = 5_000) {
            app.composeRule.onAllNodesWithText("Note not found").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(capture.cancelled)
    }

    @Test
    fun dictationSavesWhenNotificationIntentNavigatesAwayWithSpeech() {
        app.capture.startByTap()
        app.capture.assertListening()
        val capture = voiceCapture as RecordingVoiceCapture
        app.runOnIdle { capture.emit("Call Mum tomorrow") }

        navigateAwayToNote()

        app.await(timeoutMillis = 5_000) { capture.stopped }
        assertFalse(capture.cancelled)
        val notes = runBlocking {
            withTimeout(5_000) { repository.observeNotes().first { it.isNotEmpty() } }
        }
        assertEquals("Call Mum tomorrow", notes.single().title)
    }

    private fun navigateAwayToNote() {
        app.runOnUiThread {
            app.activity.handleNoteIntent(
                Intent(app.activity, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_NOTE_ID, "note-from-notification"),
            )
        }
    }
}
