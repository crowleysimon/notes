package com.crowleysimon.notes.testing.robots

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement

class FindRobot(private val app: NotesAppRobot) {
    private val rule get() = app.composeRule

    fun awaitShown(timeoutMillis: Long = 5_000) {
        app.await(timeoutMillis) {
            rule.onAllNodesWithText("Find: ", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    fun typeQuery(query: String) {
        rule.onNode(hasSetTextAction()).performTextInput(query)
        app.waitForIdle()
    }

    fun replaceQuery(query: String) {
        rule.onNode(hasSetTextAction()).performTextReplacement(query)
        app.waitForIdle()
    }

    fun focusFirstResult() {
        app.press(KeyEvent.KEYCODE_DPAD_DOWN)
    }

    fun focusQueryField() {
        app.press(KeyEvent.KEYCODE_DPAD_UP)
    }

    fun openFocusedResult() {
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    fun assertQueryEquals(expected: String) {
        rule.onNode(hasSetTextAction()).assertTextEquals(expected)
    }

    fun awaitNoMatches(timeoutMillis: Long = 5_000) {
        app.await(timeoutMillis) {
            rule.onAllNodesWithText("No notes match").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("No notes match").assertIsDisplayed()
    }

    fun assertOpenHintHidden() {
        rule.onNodeWithText("Open").assertDoesNotExist()
    }

    fun assertHintBarHidden() {
        rule.onNodeWithTag("hint-bar").assertDoesNotExist()
    }
}
