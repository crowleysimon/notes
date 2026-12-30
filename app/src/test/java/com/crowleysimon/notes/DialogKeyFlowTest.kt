package com.crowleysimon.notes

import android.Manifest
import android.app.Application
import android.view.KeyEvent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.testing.dispatchKey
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
 * The confirm dialog's key path through the REAL activity and Hilt graph.
 *
 * The dialog renders in its own window, so `Activity.dispatchKeyEvent` cannot
 * reach it and `performKeyInput` can only reach it under the **non-`v2`**
 * `createAndroidComposeRule` (guidelines §4; the `v2` rule's dialog window never
 * takes focus). This class therefore knowingly uses the deprecated rule with a
 * `@Suppress`, alongside `@HiltAndroidTest`, so MORE-15/16 are asserted on the
 * real screen rather than a tier-3 host.
 *
 * What stays device-only: that Call does not fall through to the screen's global
 * Call action *behind* the modal. This host can only observe that the dialog did
 * not confirm or dismiss and that the note survived.
 */
@Suppress("DEPRECATION")
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34], qualifiers = "w360dp-h800dp")
class DialogKeyFlowTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = androidx.compose.ui.test.junit4.createAndroidComposeRule<MainActivity>()

    @Inject
    lateinit var repository: NotesRepository

    @Inject
    lateinit var database: NotesDatabase

    @Before
    fun setUp() {
        hiltRule.inject()
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        runBlocking {
            database.clearAllTables()
            repository.createTextNote("Call Mum")
        }
    }

    private fun onScreen(text: String): Boolean =
        composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun notes() = runBlocking { repository.observeNotes().first() }

    private fun press(keyCode: Int) {
        composeRule.runOnUiThread { composeRule.activity.dispatchKey(keyCode) }
        composeRule.waitForIdle()
    }

    /** From the list: open the note, Star, and digit the Delete-note row. */
    private fun openDeleteDialog() {
        composeRule.onNodeWithText("Call Mum").performClick()
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_STAR)
        // Text note, no focused item: Remind, Pin, Turn into checklist, Edit
        // note, Delete note — row 5 by its number.
        press(KeyEvent.KEYCODE_5)
        composeRule.onNodeWithText("Delete note?").assertIsDisplayed()
    }

    private fun cancelButton() =
        composeRule.onNode(hasText("Cancel") and isEnabled())

    /**
     * MORE-15: Call reaches the dialog's `onPreviewKeyEvent` and is swallowed —
     * it must neither confirm the destructive action nor dismiss the dialog, and
     * focus must not move.
     */
    @Test
    fun `Call while the delete dialog is up neither confirms nor dismisses it`() {
        openDeleteDialog()
        assertEquals(1, notes().size)

        cancelButton().performKeyInput { pressKey(Key.Call) }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Delete note?").assertIsDisplayed()
        cancelButton().assertIsFocused()
        assertEquals("Call must not delete the note", 1, notes().size)
    }

    /** MORE-16: Cancel is focused on entry, and OK on it dismisses without deleting. */
    @Test
    fun `OK on the default-focused Cancel dismisses without deleting`() {
        openDeleteDialog()
        cancelButton().assertIsFocused()

        cancelButton().performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Delete note?").assertDoesNotExist()
        assertEquals("Cancel must not delete", 1, notes().size)
    }

    /** MORE-16: D-pad Right reaches Delete and OK confirms the deletion. */
    @Test
    fun `Right focuses Delete and OK confirms the deletion`() {
        openDeleteDialog()
        cancelButton().assertIsFocused()

        cancelButton().performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.onNodeWithText("Delete").assertIsFocused()
        composeRule.onNodeWithText("Delete").performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()

        composeRule.waitUntil(timeoutMillis = 5_000) { onScreen("No notes yet") }
        assertTrue("OK on Delete must delete the note", notes().isEmpty())
    }
}
