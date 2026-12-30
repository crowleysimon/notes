package com.crowleysimon.notes.testing.robots

import android.view.KeyEvent
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertFalse

class RemindRobot(private val app: NotesAppRobot) {
    private val rule get() = app.composeRule

    fun awaitShown(timeoutMillis: Long = 5_000) {
        app.await(timeoutMillis) {
            rule.onAllNodesWithText("In 1 hour", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    fun selectInOneHour() {
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    fun chooseCustomPicker() {
        // Row 3 is "Pick date & time…".
        repeat(3) { app.press(KeyEvent.KEYCODE_DPAD_DOWN) }
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    fun clearReminder() {
        app.await {
            rule.onAllNodesWithText("Clear reminder", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        // "Clear reminder" is row 4: In 1 hour, Tonight, Tomorrow, Pick date & time, Clear reminder.
        repeat(4) { app.press(KeyEvent.KEYCODE_DPAD_DOWN) }
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    fun focusFirstPresetAfterWarning() {
        app.press(KeyEvent.KEYCODE_DPAD_DOWN)
    }

    fun tapWarning(text: String) {
        rule.onNodeWithText(text, substring = true).performClick()
    }

    fun assertHintBarHidden() {
        rule.onNodeWithTag("hint-bar").assertDoesNotExist()
    }

    fun awaitOverdue(timeoutMillis: Long = 5_000) {
        app.await(timeoutMillis) {
            rule.onAllNodesWithText("— overdue", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    fun assertNotOverdue() {
        assertFalse(
            "a future reminder must not be labelled overdue",
            rule.onAllNodesWithText("— overdue", substring = true).fetchSemanticsNodes().isNotEmpty(),
        )
    }
}
