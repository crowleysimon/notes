package com.crowleysimon.notes.testing.robots

import android.view.KeyEvent
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.MainTestClock
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.rules.ActivityScenarioRule
import com.crowleysimon.notes.MainActivity
import com.crowleysimon.notes.testing.dispatchKey
import com.crowleysimon.notes.testing.dispatchKeyDown
import com.crowleysimon.notes.testing.dispatchKeyUp
import kotlin.time.Duration
import org.junit.rules.TestRule

/**
 * Layer 4 test robot owning the real [MainActivity] Compose rule, hardware key
 * dispatch, lifecycle control, and per-screen domain robots.
 */
class NotesAppRobot(
    val composeRule: AndroidComposeTestRule<ActivityScenarioRule<MainActivity>, MainActivity> =
        createAndroidComposeRule<MainActivity>(),
) : TestRule by composeRule {
    val activity: MainActivity get() = composeRule.activity
    val scenario get() = composeRule.activityRule.scenario
    val mainClock: MainTestClock get() = composeRule.mainClock

    val list = NotesListRobot(this)
    val capture = CaptureRobot(this)
    val note = NoteDetailRobot(this)
    val edit = EditNoteRobot(this)
    val find = FindRobot(this)
    val remind = RemindRobot(this)
    val more = MoreMenuRobot(this)
    val settings = SettingsRobot(this)

    fun press(keyCode: Int, repeatCount: Int = 0) {
        composeRule.runOnUiThread { activity.dispatchKey(keyCode, repeatCount) }
        composeRule.waitForIdle()
    }

    fun keyConsumed(keyCode: Int, repeatCount: Int = 0): Boolean {
        var consumed = false
        composeRule.runOnUiThread { consumed = activity.dispatchKey(keyCode, repeatCount) }
        composeRule.waitForIdle()
        return consumed
    }

    /**
     * Dispatches a genuinely held hardware key: `DOWN(0), DOWN(1), …, DOWN(repeats)`,
     * followed by a single `UP(repeats)`.
     */
    fun hold(keyCode: Int, repeats: Int = 3) {
        for (repeat in 0..repeats) {
            composeRule.runOnUiThread { activity.dispatchKeyDown(keyCode, repeat) }
            composeRule.waitForIdle()
        }
        composeRule.runOnUiThread { activity.dispatchKeyUp(keyCode, repeats) }
        composeRule.waitForIdle()
    }

    fun back() {
        press(KeyEvent.KEYCODE_BACK)
    }

    fun dispatchBack() {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
    }

    fun recreate() {
        scenario.recreate()
        composeRule.waitForIdle()
    }

    fun waitForIdle() = composeRule.waitForIdle()

    fun <T> runOnIdle(action: () -> T): T = composeRule.runOnIdle(action)

    fun <T> runOnUiThread(action: () -> T): T = composeRule.runOnUiThread(action)

    fun await(timeoutMillis: Long = 5_000, condition: () -> Boolean) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis, condition = condition)
    }

    companion object {
        fun keyboardWithInfiniteTimeout(): NotesAppRobot = NotesAppRobot(
            createAndroidComposeRule<MainActivity>(
                ComposeUiTestConfig(
                    inputMode = InputMode.Keyboard,
                    testTimeout = Duration.INFINITE,
                ),
            ),
        )
    }
}
