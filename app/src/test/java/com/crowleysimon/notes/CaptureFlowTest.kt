package com.crowleysimon.notes

import android.Manifest
import android.app.Application
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.di.RecordingVoiceCapture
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
    val composeRule = createAndroidComposeRule<MainActivity>()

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
        composeRule.onNodeWithText("Call").performClick()
        composeRule.onNodeWithText("Listening", substring = true).assertIsDisplayed()

        composeRule.runOnIdle {
            (voiceCapture as RecordingVoiceCapture).emit("Call Mum tomorrow")
        }

        composeRule.onNodeWithText("Stop").performClick()
        composeRule.onNodeWithText("Saved", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Undo").assertIsDisplayed()
    }

    @Test
    fun dictationDiscardsWhenNotificationIntentNavigatesAwayWithNoSpeech() {
        composeRule.onNodeWithText("Call").performClick()
        composeRule.onNodeWithText("Listening", substring = true).assertIsDisplayed()
        val capture = voiceCapture as RecordingVoiceCapture

        navigateAwayToNote()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Note not found").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(capture.cancelled)
    }

    @Test
    fun dictationSavesWhenNotificationIntentNavigatesAwayWithSpeech() {
        composeRule.onNodeWithText("Call").performClick()
        composeRule.onNodeWithText("Listening", substring = true).assertIsDisplayed()
        val capture = voiceCapture as RecordingVoiceCapture
        composeRule.runOnIdle { capture.emit("Call Mum tomorrow") }

        navigateAwayToNote()

        composeRule.waitUntil(timeoutMillis = 5_000) { capture.stopped }
        assertFalse(capture.cancelled)
        val notes = runBlocking {
            withTimeout(5_000) { repository.observeNotes().first { it.isNotEmpty() } }
        }
        assertEquals("Call Mum tomorrow", notes.single().title)
    }

    private fun navigateAwayToNote() {
        composeRule.runOnUiThread {
            composeRule.activity.handleNoteIntent(
                Intent(composeRule.activity, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_NOTE_ID, "note-from-notification"),
            )
        }
    }
}
