package com.crowleysimon.notes.testing.robots

import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.crowleysimon.notes.R

class NoteDetailRobot(private val app: NotesAppRobot) {
    private val rule get() = app.composeRule

    fun openEditor() {
        app.press(KeyEvent.KEYCODE_CALL)
    }

    fun holdOpenEditor(repeats: Int = 3) {
        app.hold(KeyEvent.KEYCODE_DPAD_CENTER, repeats = repeats)
    }

    fun openMore() {
        app.press(KeyEvent.KEYCODE_STAR)
    }

    fun openFind() {
        app.press(KeyEvent.KEYCODE_POUND)
    }

    fun addChecklistItem() {
        app.press(KeyEvent.KEYCODE_CALL)
    }

    fun toggleFocusedItem() {
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    fun holdToggleFocusedItem(repeats: Int = 5) {
        app.hold(KeyEvent.KEYCODE_DPAD_CENTER, repeats = repeats)
    }

    fun moveDown(steps: Int = 1) {
        repeat(steps) { app.press(KeyEvent.KEYCODE_DPAD_DOWN) }
    }

    fun moveUp(steps: Int = 1) {
        repeat(steps) { app.press(KeyEvent.KEYCODE_DPAD_UP) }
    }

    fun awaitNotFound(timeoutMillis: Long = 5_000) {
        val label = app.activity.getString(R.string.note_not_found)
        app.await(timeoutMillis) {
            rule.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
        }
    }

    fun assertNotFound() {
        rule.onNodeWithText(app.activity.getString(R.string.note_not_found)).assertIsDisplayed()
    }

    fun awaitItemUnchecked(text: String, timeoutMillis: Long = 5_000) {
        app.await(timeoutMillis) {
            rule.onAllNodesWithText("[ ] $text", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    fun awaitItemChecked(text: String, timeoutMillis: Long = 5_000) {
        app.await(timeoutMillis) {
            rule.onAllNodesWithText("[x] $text", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    fun assertItemUnchecked(text: String) {
        rule.onNodeWithText("[ ] $text", substring = true).assertIsDisplayed()
    }

    fun assertItemChecked(text: String) {
        rule.onNodeWithText("[x] $text", substring = true).assertIsDisplayed()
    }

    fun awaitProgress(checked: Int, total: Int, timeoutMillis: Long = 5_000) {
        // ScreenHeader prefixes its subtitle with two spaces.
        val subtitle = "  $checked/$total"
        app.await(timeoutMillis) {
            rule.onNodeWithText(subtitle).isDisplayed()
        }
    }

    fun assertProgress(checked: Int, total: Int) {
        rule.onNodeWithText("  $checked/$total").assertIsDisplayed()
    }

    fun assertReminderState(state: String) {
        rule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state),
        ).assertExists()
    }

    fun countReminderState(state: String): Int =
        rule.onAllNodes(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state),
        ).fetchSemanticsNodes().size

    fun hasReminderBell(): Boolean =
        rule.onAllNodesWithContentDescription("Reminder").fetchSemanticsNodes().isNotEmpty()
}
