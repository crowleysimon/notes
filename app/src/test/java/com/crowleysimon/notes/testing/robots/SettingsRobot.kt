package com.crowleysimon.notes.testing.robots

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText

class SettingsRobot(private val app: NotesAppRobot) {
    private val rule get() = app.composeRule

    /** Opens Settings from the list using Star -> digit 3. */
    fun openFromListByShortcut() {
        app.list.awaitShown()
        app.list.openMore()
        app.more.awaitListMenu()
        app.more.openSettingsByShortcut()
        awaitShown()
    }

    /** Opens Settings from the list using Star -> Down x2 -> OK. */
    fun openFromListViaDpad() {
        app.list.awaitShown()
        app.list.openMore()
        app.more.moveDown(2)
        app.more.confirmFocused()
        awaitShown()
    }

    fun awaitShown(timeoutMillis: Long = 5_000) {
        app.await(timeoutMillis) {
            rule.onAllNodesWithText("Theme: ", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    fun awaitTheme(theme: String, timeoutMillis: Long = 5_000) {
        app.await(timeoutMillis) {
            rule.onAllNodesWithText("Theme: $theme", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    fun awaitHintBar(style: String, timeoutMillis: Long = 5_000) {
        app.await(timeoutMillis) {
            rule.onAllNodesWithText("Hint bar: $style", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    fun awaitNotifications(status: String, timeoutMillis: Long = 10_000) {
        app.await(timeoutMillis) {
            rule.onAllNodesWithText("Notifications: $status", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    fun awaitExactAlarms(status: String, timeoutMillis: Long = 10_000) {
        app.await(timeoutMillis) {
            rule.onAllNodesWithText("Exact alarms: $status", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    fun adjustNext() {
        app.press(KeyEvent.KEYCODE_DPAD_RIGHT)
    }

    fun adjustPrevious() {
        app.press(KeyEvent.KEYCODE_DPAD_LEFT)
    }

    fun cycleFocused() {
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    fun focusRow(indexFromTop: Int) {
        repeat(indexFromTop) { app.press(KeyEvent.KEYCODE_DPAD_DOWN) }
    }

    /** Row 6 is Licences (Theme, Hint bar, Notifications, Exact alarms, Export JSON, Export Markdown, Licences). */
    fun openLicences() {
        focusRow(6)
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    fun openFirstLicence() {
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    fun awaitLicenceList(timeoutMillis: Long = 5_000) {
        app.await(timeoutMillis) {
            rule.onAllNodesWithText("Full text", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    fun awaitLicenceText(expectedText: String, timeoutMillis: Long = 10_000) {
        app.await(timeoutMillis) {
            rule.onAllNodesWithText(expectedText, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    fun assertAdjustHintShown() {
        rule.onNodeWithText("Adjust").assertIsDisplayed()
    }

    fun assertHintBarHidden() {
        rule.onNodeWithTag("hint-bar").assertDoesNotExist()
    }
}
