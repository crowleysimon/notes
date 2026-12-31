package com.crowleysimon.notes

import android.Manifest
import android.app.Application
import android.view.KeyEvent
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.testing.GrantPostNotificationsRule
import com.crowleysimon.notes.testing.robots.NotesAppRobot
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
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
    val app = NotesAppRobot.keyboardWithInfiniteTimeout()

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

    private fun onScreen(text: String): Boolean =
        app.composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun awaitText(text: String) {
        app.await(timeoutMillis = 5_000) { onScreen(text) }
    }

    @Test
    fun `hardware digit keys type literal digits in the editor and a held digit inserts once`() {
        app.list.awaitEmpty()

        app.list.openMore()
        app.more.awaitListMenu()
        app.more.newTextNoteByShortcut()
        awaitText("Save · changes are kept")

        app.press(KeyEvent.KEYCODE_2)
        app.press(KeyEvent.KEYCODE_0)
        app.hold(KeyEvent.KEYCODE_2, repeats = 3)
        app.press(KeyEvent.KEYCODE_6)

        app.edit.assertFieldText("2026")

        app.edit.saveViaKeyboard()

        awaitText("2026")
        app.await(timeoutMillis = 5_000) { !onScreen("Save · changes are kept") }
        val notes = runBlocking { repository.observeNotes().first() }
        assertEquals(1, notes.size)
        assertEquals("2026", notes.single().title)
    }

    @Test
    fun `Up from Save returns focus to the editor field so typing continues before saving`() {
        val id = runBlocking { repository.createTextNote("Hello") }

        app.list.awaitNote("Hello")
        app.list.openFocused()
        awaitText("Hello")
        app.note.openEditor()
        awaitText("Save · changes are kept")

        // Down moves focus to Save; Up must return focus to the text field.
        app.edit.focusSave()
        app.edit.focusField()

        // Literal digit entry only lands when the text field has focus again.
        app.press(KeyEvent.KEYCODE_9)
        app.edit.assertFieldText("Hello9")

        app.edit.saveViaKeyboard()

        app.await(timeoutMillis = 5_000) { !onScreen("Save · changes are kept") }
        assertEquals("Hello9", runBlocking { repository.getNote(id) }!!.note.body)
    }

    @Test
    fun `saving a draft whose note was deleted underneath shows an error and Back discards`() {
        val id = runBlocking { repository.createTextNote("Vanishing note") }

        app.list.awaitNote("Vanishing note")
        app.list.openFocused()
        awaitText("Vanishing note")
        app.note.openEditor()
        awaitText("Save · changes are kept")

        app.edit.replaceText("Unsaved edits")

        // Delete the note underneath the open editor.
        runBlocking { repository.deleteNote(id) }

        // Attempting to save must keep the editor open with the draft and show the error.
        app.edit.saveViaKeyboard()

        app.edit.awaitSaveError("Save failed — note not found")
        app.edit.assertFieldText("Unsaved edits")

        // Back is now the explicit discard and closes the editor.
        app.dispatchBack()
        app.note.awaitNotFound()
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

        app.list.awaitNote("Invoice 2026")
        app.list.openFind()
        app.find.awaitShown()

        app.press(KeyEvent.KEYCODE_2)
        app.press(KeyEvent.KEYCODE_0)
        app.hold(KeyEvent.KEYCODE_2, repeats = 3)
        app.press(KeyEvent.KEYCODE_6)

        awaitText("Invoice 2026")
        app.await(timeoutMillis = 5_000) { !onScreen("Shopping list") }

        app.find.focusFirstResult()
        app.find.openFocusedResult()
        awaitText("Paid in full")
    }

    @Test
    fun `Up from the first Find result returns focus to the query field and escapes LIKE wildcards`() {
        runBlocking {
            repository.createTextNote("100% done\nFinished milestone")
            repository.createTextNote("1000 items\nPending backlog")
        }

        app.list.awaitNote("100% done")
        app.list.openFind()
        app.find.awaitShown()

        app.find.replaceQuery("100")
        awaitText("100% done")
        awaitText("1000 items")

        // Move focus down into results, then Up from row 0 back to the query field.
        app.find.focusFirstResult()
        app.find.focusQueryField()

        // Refine to "100%": `%` must match literally, not as a SQL LIKE wildcard.
        app.find.replaceQuery("100%")
        awaitText("100% done")
        app.await(timeoutMillis = 5_000) { !onScreen("1000 items") }

        app.find.focusFirstResult()
        app.find.openFocusedResult()
        awaitText("Finished milestone")
        app.composeRule.onNodeWithText("Pending backlog", substring = true).assertDoesNotExist()
    }
}
