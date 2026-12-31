package com.crowleysimon.notes.testing.robots

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick

class CaptureRobot(private val app: NotesAppRobot) {
    private val rule get() = app.composeRule

    fun start() {
        app.press(KeyEvent.KEYCODE_CALL)
    }

    fun startByTap() {
        rule.onNodeWithText("Call").performClick()
    }

    fun assertListening() {
        rule.onNodeWithText("Listening", substring = true).assertIsDisplayed()
    }

    fun stop() {
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    fun stopByTap() {
        rule.onNodeWithText("Stop").performClick()
    }

    fun repeatStopPress(repeatCount: Int) {
        app.press(KeyEvent.KEYCODE_DPAD_CENTER, repeatCount = repeatCount)
    }

    fun awaitSaved(timeoutMillis: Long = 5_000) {
        app.await(timeoutMillis) {
            rule.onAllNodesWithText("Saved", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    fun assertSaved() {
        rule.onNodeWithText("Saved", substring = true).assertIsDisplayed()
    }

    fun assertSavedExists() {
        rule.onNodeWithText("Saved", substring = true).assertExists()
    }

    fun assertSavedGone() {
        rule.onNodeWithText("Saved", substring = true).assertDoesNotExist()
    }

    fun assertSaving() {
        rule.onNodeWithText("Saving…").assertIsDisplayed()
    }

    fun assertUndoOffered() {
        rule.onNodeWithText("Undo").assertIsDisplayed()
    }

    fun assertItemAdded() {
        rule.onNodeWithText("Item added", substring = true).assertIsDisplayed()
    }

    fun assertItemsAdded(count: Int) {
        rule.onNodeWithText("$count items added", substring = true).assertIsDisplayed()
    }

    /** Saved row opens on Edit (index 1) of Undo / Edit / Done. */
    fun undo() {
        app.press(KeyEvent.KEYCODE_DPAD_LEFT)
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    /** Saved row opens on Edit (index 1) of Undo / Edit / Done. */
    fun editSaved() {
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    fun tapEditSaved() {
        rule.onNodeWithText("Edit").performClick()
    }

    /** Saved row opens on Edit (index 1) of Undo / Edit / Done. */
    fun done() {
        app.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    fun typeInstead() {
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    fun tapTypeInstead() {
        rule.onAllNodesWithText("Type instead")[0].performClick()
    }

    fun awaitTypeInstead(timeoutMillis: Long = 5_000) {
        app.await(timeoutMillis) {
            rule.onAllNodesWithText("Type instead", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    fun assertDiscardPromptShown() {
        rule.onNodeWithText("Press Back again to discard").assertIsDisplayed()
    }
}
