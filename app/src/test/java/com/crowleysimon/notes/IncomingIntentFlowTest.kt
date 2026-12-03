package com.crowleysimon.notes

import android.Manifest
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.testing.dispatchKey
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.io.File
import javax.inject.Inject
import kotlin.time.Duration
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * End-to-end tests for cross-app `ACTION_SEND` and `ACTION_VIEW` intents:
 * cold-start launch (`onCreate`), warm relaunch (`onNewIntent` / `handleNoteIntent`),
 * D-pad save into Room, recreation idempotency, and graceful handling of
 * blank/unreadable intents.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34], qualifiers = "w360dp-h800dp")
class IncomingIntentFlowTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createEmptyComposeRule(
        ComposeUiTestConfig(inputMode = InputMode.Keyboard, testTimeout = Duration.INFINITE),
    )

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Inject
    lateinit var repository: NotesRepository

    @Inject
    lateinit var database: NotesDatabase

    private lateinit var application: Application

    @Before
    fun setUp() {
        hiltRule.inject()
        application = ApplicationProvider.getApplicationContext()
        shadowOf(application).grantPermissions(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.POST_NOTIFICATIONS,
        )
        runBlocking { database.clearAllTables() }
    }

    private fun onScreen(text: String): Boolean =
        composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun onScreenField(): Boolean =
        composeRule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()

    private fun awaitEditorWithText(expected: String) {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            onScreenField() && onScreen("Save · changes are kept") && onScreen(expected.lines().first())
        }
        composeRule.onNode(hasSetTextAction()).assertTextEquals(expected)
    }

    private fun press(scenario: ActivityScenario<MainActivity>, keyCode: Int) {
        scenario.onActivity { it.dispatchKey(keyCode) }
        composeRule.waitForIdle()
    }

    @Test
    fun `cold start ACTION_SEND opens editor pre-filled and D-pad Save keeps it`() {
        val sendIntent = Intent(application, MainActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Podcast episode")
            putExtra(Intent.EXTRA_TEXT, "https://example.com/ep/42")
        }

        ActivityScenario.launch<MainActivity>(sendIntent).use { scenario ->
            val expected = "Podcast episode\nhttps://example.com/ep/42"
            awaitEditorWithText(expected)

            // Recreating the activity must not re-import the intent or duplicate the note.
            scenario.recreate()
            composeRule.waitForIdle()
            awaitEditorWithText(expected)

            // Save via D-pad Down -> OK.
            press(scenario, KeyEvent.KEYCODE_DPAD_DOWN)
            composeRule.onNodeWithTag("edit-save").assertExists()
            press(scenario, KeyEvent.KEYCODE_DPAD_CENTER)

            composeRule.waitUntil(timeoutMillis = 5_000) { !onScreenField() }
            val stored = runBlocking { repository.observeNotes().first() }
            assertEquals(1, stored.size)
            assertEquals("Podcast episode", stored.single().title)
            assertEquals("https://example.com/ep/42", stored.single().snippet)
        }
    }

    @Test
    fun `warm ACTION_VIEW with markdown file opens editor and saves without touching external file`() {
        val mdFile: File = tempFolder.newFile("release-notes.md")
        val original = "# Release 1.2\n\n- Faster startup\n- Better focus"
        mdFile.writeText(original, Charsets.UTF_8)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            composeRule.onNodeWithText("No notes yet").assertExists()

            val viewIntent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(Uri.fromFile(mdFile), "text/markdown")
            scenario.onActivity { it.handleNoteIntent(viewIntent) }

            awaitEditorWithText(original)

            press(scenario, KeyEvent.KEYCODE_BACK)
            composeRule.waitUntil(timeoutMillis = 5_000) { !onScreenField() }

            val stored = runBlocking { repository.observeNotes().first() }
            assertEquals(1, stored.size)
            assertEquals(original, runBlocking { repository.getNote(stored.single().id) }!!.note.body)
            assertEquals("external file must remain untouched", original, mdFile.readText(Charsets.UTF_8))
        }
    }

    @Test
    fun `cold start ACTION_VIEW with txt file derives title from filename`() {
        val txtFile: File = tempFolder.newFile("groceries.txt")
        txtFile.writeText("Apples\nOats", Charsets.UTF_8)
        val viewIntent = Intent(application, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            setDataAndType(Uri.fromFile(txtFile), "text/plain")
        }

        ActivityScenario.launch<MainActivity>(viewIntent).use {
            awaitEditorWithText("groceries\nApples\nOats")
        }
    }

    @Test
    fun `blank ACTION_SEND and unreadable ACTION_VIEW stay on list without creating notes`() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            composeRule.onNodeWithText("No notes yet").assertExists()

            val blankSend = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "   ")
            }
            val unreadableView = Intent(Intent.ACTION_VIEW).setDataAndType(
                Uri.parse("content://com.example.missing/broken.txt"),
                "text/plain",
            )
            scenario.onActivity {
                it.handleNoteIntent(blankSend)
                it.handleNoteIntent(unreadableView)
            }
            composeRule.waitForIdle()

            assertTrue("should stay on list screen", onScreen("No notes yet"))
            val stored = runBlocking { repository.observeNotes().first() }
            assertTrue("no note should be created for invalid intents", stored.isEmpty())
        }
    }
}
