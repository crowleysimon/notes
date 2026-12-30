package com.crowleysimon.notes.testing.robots

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextReplacement
import org.junit.Assert.assertTrue

class EditNoteRobot(private val app: NotesAppRobot) {
    private val rule get() = app.composeRule

    fun awaitShown(timeoutMillis: Long = 5_000) {
        app.await(timeoutMillis) {
            rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    fun assertShown(item: Boolean = false) {
        val title = if (item) "Edit item" else "Edit"
        rule.onNodeWithText(title).assertExists()
        assertTrue(
            "the editor's Save hint must be showing",
            rule.onAllNodes(androidx.compose.ui.test.hasText(SAVE_HINT, substring = true))
                .fetchSemanticsNodes().isNotEmpty(),
        )
        assertTrue(
            "the editor must have a text field",
            rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty(),
        )
    }

    fun awaitClosed(timeoutMillis: Long = 5_000) {
        app.await(timeoutMillis) {
            rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty()
        }
    }

    fun replaceText(text: String) {
        rule.onNode(hasSetTextAction()).performTextReplacement(text)
        app.waitForIdle()
    }

    fun clearText() {
        rule.onNode(hasSetTextAction()).performTextClearance()
        app.waitForIdle()
    }

    fun focusSave() {
        app.press(KeyEvent.KEYCODE_DPAD_DOWN)
    }

    fun focusField() {
        app.press(KeyEvent.KEYCODE_DPAD_UP)
    }

    fun confirmSave() {
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    fun saveViaKeyboard() {
        focusSave()
        confirmSave()
    }

    fun tapSave() {
        rule.onNodeWithText("Save").performClick()
    }

    fun saveAndClose() {
        app.press(KeyEvent.KEYCODE_BACK)
    }

    fun assertFieldText(expected: String) {
        rule.onNode(hasSetTextAction()).assertTextEquals(expected)
    }

    fun assertFieldFocused() {
        rule.onNode(hasSetTextAction()).assertIsFocused()
    }

    fun assertSaveButtonFocused() {
        rule.onNodeWithTag("edit-save").assertIsFocused()
    }

    fun awaitSaveError(message: String, timeoutMillis: Long = 5_000) {
        app.await(timeoutMillis) {
            rule.onAllNodes(androidx.compose.ui.test.hasText(message, substring = true))
                .fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("edit-save-error").assertIsDisplayed()
    }

    companion object {
        const val SAVE_HINT = "Save · changes are kept"
    }
}
