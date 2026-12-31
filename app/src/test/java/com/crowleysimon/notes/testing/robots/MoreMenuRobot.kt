package com.crowleysimon.notes.testing.robots

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick

class MoreMenuRobot(private val app: NotesAppRobot) {
    private val rule get() = app.composeRule

    fun awaitListMenu(timeoutMillis: Long = 5_000) {
        app.await(timeoutMillis) {
            rule.onAllNodesWithText("New text note", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    fun awaitNoteMenu(timeoutMillis: Long = 5_000) {
        app.await(timeoutMillis) {
            rule.onAllNodesWithText("Remind me", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    fun newTextNoteByShortcut() {
        app.press(KeyEvent.KEYCODE_1)
    }

    fun newChecklistByShortcut() {
        app.press(KeyEvent.KEYCODE_2)
    }

    fun openSettingsByShortcut() {
        app.press(KeyEvent.KEYCODE_3)
    }

    fun openRemindByShortcut() {
        app.press(KeyEvent.KEYCODE_1)
    }

    fun openRemind() {
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    fun unpinByShortcut() {
        app.press(KeyEvent.KEYCODE_2)
    }

    fun deleteItemByShortcut() {
        app.press(KeyEvent.KEYCODE_3)
    }

    fun editTitleByShortcut() {
        app.press(KeyEvent.KEYCODE_5)
    }

    fun deleteNoteByShortcut() {
        app.press(KeyEvent.KEYCODE_7)
    }

    fun selectOption(label: String) {
        rule.onNodeWithText(label, substring = true).performClick()
    }

    fun moveDown(steps: Int = 1) {
        repeat(steps) { app.press(KeyEvent.KEYCODE_DPAD_DOWN) }
    }

    fun confirmFocused() {
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    fun awaitDeleteNoteDialog(timeoutMillis: Long = 5_000) {
        app.await(timeoutMillis) {
            rule.onAllNodesWithText("Delete note?").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Delete note?").assertIsDisplayed()
    }

    fun awaitDeleteItemDialog(timeoutMillis: Long = 5_000) {
        app.await(timeoutMillis) {
            rule.onAllNodesWithText("Delete item?").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Delete item?").assertIsDisplayed()
    }

    fun cancelDeleteDialog(title: String) {
        rule.onNode(hasText("Cancel") and isEnabled()).performClick()
        app.await {
            rule.onAllNodesWithText(title).fetchSemanticsNodes().isEmpty()
        }
    }

    fun confirmDeleteDialog() {
        rule.onNodeWithText("Delete").performClick()
    }

    fun assertHintBarHidden() {
        rule.onNodeWithText("Choose").assertDoesNotExist()
    }
}
