package com.crowleysimon.notes

import android.Manifest
import android.app.Application
import android.view.KeyEvent
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.testing.GrantPostNotificationsRule
import com.crowleysimon.notes.testing.dispatchKey
import com.crowleysimon.notes.testing.dispatchKeyDown
import com.crowleysimon.notes.testing.dispatchKeyUp
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlin.time.Duration
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Keypad and edge-case end-to-end flows for [com.crowleysimon.notes.ui.screens.edit.EditScreen]
 * and [com.crowleysimon.notes.ui.screens.find.FindScreen]:
 * - Literal hardware digit entry and held-digit repeat guard in EditScreen.
 * - Returning focus from the Save row back to the Edit field via D-pad Up.
 * - Save-failure recovery when a note is deleted underneath an open editor.
 * - Literal hardware digit search and held-digit repeat guard in FindScreen.
 * - Returning from Find results to the query field via D-pad Up and escaping
 *   SQL LIKE wildcards (`%`) against the real Room database.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34], qualifiers = "w360dp-h800dp")
class EditAndFindEdgeCasesFlowTest {
    @get:Rule(order = -1)
    val notificationsRule = GrantPostNotificationsRule()

    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>(
        ComposeUiTestConfig(inputMode = InputMode.Keyboard, testTimeout = Duration.INFINITE),
    )

    @Inject
    lateinit var repository: NotesRepository

    @Inject
    lateinit var database: NotesDatabase

    @Before
    fun setUp() {
        hiltRule.inject()
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        runBlocking { database.clearAllTables() }
    }

    private fun press(keyCode: Int, repeatCount: Int = 0) {
        composeRule.runOnUiThread { composeRule.activity.dispatchKey(keyCode, repeatCount) }
        composeRule.waitForIdle()
    }

    private fun held(keyCode: Int, repeats: Int = 3) {
        for (repeat in 0..repeats) {
            composeRule.runOnUiThread { composeRule.activity.dispatchKeyDown(keyCode, repeat) }
            composeRule.waitForIdle()
        }
        composeRule.runOnUiThread { composeRule.activity.dispatchKeyUp(keyCode, repeats) }
        composeRule.waitForIdle()
    }

    private fun pressBack() {
        composeRule.activityRule.scenario.onActivity {
            it.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
    }

    private fun onScreen(text: String): Boolean =
        composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun awaitText(text: String) {
        composeRule.waitUntil(timeoutMillis = 5_000) { onScreen(text) }
    }

    @Test
    fun `hardware digit keys type literal digits in the editor and a held digit inserts once`() {
        awaitText("No notes yet")

        press(KeyEvent.KEYCODE_STAR)
        awaitText("New text note")
        press(KeyEvent.KEYCODE_1)
        awaitText("Save · changes are kept")

        press(KeyEvent.KEYCODE_2)
        press(KeyEvent.KEYCODE_0)
        held(KeyEvent.KEYCODE_2, repeats = 3)
        press(KeyEvent.KEYCODE_6)

        composeRule.onNode(hasSetTextAction()).assertTextEquals("2026")

        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_CENTER)

        awaitText("2026")
        composeRule.waitUntil(timeoutMillis = 5_000) { !onScreen("Save · changes are kept") }
        val notes = runBlocking { repository.observeNotes().first() }
        assertEquals(1, notes.size)
        assertEquals("2026", notes.single().title)
    }

    @Test
    fun `Up from Save returns focus to the editor field so typing continues before saving`() {
        val id = runBlocking { repository.createTextNote("Hello") }

        awaitText("Hello")
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        awaitText("Hello")
        press(KeyEvent.KEYCODE_CALL)
        awaitText("Save · changes are kept")

        // Down moves focus to Save; Up must return focus to the text field.
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_UP)

        // Literal digit entry only lands when the text field has focus again.
        press(KeyEvent.KEYCODE_9)
        composeRule.onNode(hasSetTextAction()).assertTextEquals("Hello9")

        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_CENTER)

        composeRule.waitUntil(timeoutMillis = 5_000) { !onScreen("Save · changes are kept") }
        assertEquals("Hello9", runBlocking { repository.getNote(id) }!!.note.body)
    }

    @Test
    fun `saving a draft whose note was deleted underneath shows an error and Back discards`() {
        val id = runBlocking { repository.createTextNote("Vanishing note") }

        awaitText("Vanishing note")
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        awaitText("Vanishing note")
        press(KeyEvent.KEYCODE_CALL)
        awaitText("Save · changes are kept")

        composeRule.onNode(hasSetTextAction()).performTextReplacement("Unsaved edits")
        composeRule.waitForIdle()

        // Delete the note underneath the open editor.
        runBlocking { repository.deleteNote(id) }

        // Attempting to save must keep the editor open with the draft and show the error.
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_CENTER)

        awaitText("Save failed — note not found")
        composeRule.onNodeWithTag("edit-save-error").assertIsDisplayed()
        composeRule.onNode(hasSetTextAction()).assertTextEquals("Unsaved edits")

        // Back is now the explicit discard and closes the editor.
        pressBack()
        awaitText("Note not found")
        assertTrue(
            "discarding after save failure must not recreate the deleted note",
            runBlocking { repository.observeNotes().first() }.isEmpty(),
        )
    }

    @Test
    fun `hardware digit keys search literally in Find and a held digit appends once`() {
        runBlocking {
            repository.createTextNote("Invoice 2026\nPaid in full")
            repository.createTextNote("Shopping list\nMilk and eggs")
        }

        awaitText("Invoice 2026")
        press(KeyEvent.KEYCODE_POUND)
        awaitText("Find: ")

        press(KeyEvent.KEYCODE_2)
        press(KeyEvent.KEYCODE_0)
        held(KeyEvent.KEYCODE_2, repeats = 3)
        press(KeyEvent.KEYCODE_6)

        awaitText("Invoice 2026")
        composeRule.waitUntil(timeoutMillis = 5_000) { !onScreen("Shopping list") }

        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        awaitText("Paid in full")
    }

    @Test
    fun `Up from the first Find result returns focus to the query field and escapes LIKE wildcards`() {
        runBlocking {
            repository.createTextNote("100% done\nFinished milestone")
            repository.createTextNote("1000 items\nPending backlog")
        }

        awaitText("100% done")
        press(KeyEvent.KEYCODE_POUND)
        awaitText("Find: ")

        composeRule.onNode(hasSetTextAction()).performTextReplacement("100")
        composeRule.waitForIdle()
        awaitText("100% done")
        awaitText("1000 items")

        // Move focus down into results, then Up from row 0 back to the query field.
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_UP)

        // Refine to "100%": `%` must match literally, not as a SQL LIKE wildcard.
        composeRule.onNode(hasSetTextAction()).performTextReplacement("100%")
        composeRule.waitForIdle()
        awaitText("100% done")
        composeRule.waitUntil(timeoutMillis = 5_000) { !onScreen("1000 items") }

        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        awaitText("Finished milestone")
        composeRule.onNodeWithText("Pending backlog", substring = true).assertDoesNotExist()
    }
}
