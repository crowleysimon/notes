package com.crowleysimon.notes.testing.robots

import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick

class NotesListRobot(private val app: NotesAppRobot) {
    private val rule get() = app.composeRule

    fun awaitShown(timeoutMillis: Long = 5_000) {
        app.await(timeoutMillis) {
            rule.onAllNodesWithText("Notes").fetchSemanticsNodes().isNotEmpty()
        }
    }

    fun assertShown() {
        rule.onNodeWithText("Notes").assertIsDisplayed()
    }

    fun awaitEmpty(timeoutMillis: Long = 5_000) {
        app.await(timeoutMillis) {
            rule.onAllNodesWithText("No notes yet").fetchSemanticsNodes().isNotEmpty()
        }
    }

    fun assertEmpty() {
        rule.onNodeWithText("No notes yet").assertIsDisplayed()
    }

    fun awaitNote(title: String, timeoutMillis: Long = 5_000) {
        app.await(timeoutMillis) {
            rule.onAllNodesWithText(title, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    fun openNote(title: String, substring: Boolean = false) {
        app.await {
            rule.onAllNodesWithText(title, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(title, substring = substring).performClick()
        app.waitForIdle()
    }

    fun openFocused() {
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    fun moveDown(steps: Int = 1) {
        repeat(steps) { app.press(KeyEvent.KEYCODE_DPAD_DOWN) }
    }

    fun moveUp(steps: Int = 1) {
        repeat(steps) { app.press(KeyEvent.KEYCODE_DPAD_UP) }
    }

    fun holdDown(repeats: Int = 2) {
        app.hold(KeyEvent.KEYCODE_DPAD_DOWN, repeats = repeats)
    }

    fun startDictation() {
        app.press(KeyEvent.KEYCODE_CALL)
    }

    fun openMore() {
        app.press(KeyEvent.KEYCODE_STAR)
    }

    fun openFind() {
        app.press(KeyEvent.KEYCODE_POUND)
    }

    fun assertHintBarHidden() {
        rule.onNodeWithText("New").assertDoesNotExist()
        rule.onNodeWithText("Find").assertDoesNotExist()
        rule.onNodeWithText("More").assertDoesNotExist()
    }

    fun assertHasUpcomingReminder() {
        rule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Upcoming"),
        ).assertIsDisplayed()
    }

    fun assertPinnedBadgeShown() {
        org.junit.Assert.assertTrue(
            "the list must mark the pinned note",
            rule.onAllNodesWithTag("pin-badge", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty(),
        )
        org.junit.Assert.assertTrue(
            "the pin badge must expose its content description",
            rule.onAllNodesWithContentDescription("Pinned")
                .fetchSemanticsNodes().isNotEmpty(),
        )
    }
}
