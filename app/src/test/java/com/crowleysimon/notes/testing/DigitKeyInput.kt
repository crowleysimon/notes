package com.crowleysimon.notes.testing

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey

/** Every number key, in keypad order, so a test can prove each types itself. */
private val digitKeys: List<Key> = listOf(
    Key.Zero, Key.One, Key.Two, Key.Three, Key.Four,
    Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine,
)

/** Presses every number key once, in order, waiting for each to land. */
fun ComposeTestRule.pressDigitsInOrder() {
    for (key in digitKeys) {
        onRoot().performKeyInput { pressKey(key) }
        waitForIdle()
    }
}

/**
 * Holds every number key long enough for the framework to send the repeat
 * KeyDown stream Android sends for a held key, with `repeatCount` climbing
 * from 1.
 *
 * A field must consume each repeat without appending, so after the whole
 * sequence each digit may appear exactly once. This is also what pins the
 * key-to-digit mapping without naming it: the platform's own typed-key
 * handler repeats, so leaving the key to the platform fails the exactly-once
 * assertion.
 */
fun ComposeTestRule.holdDigitsInOrder() {
    for (key in digitKeys) {
        onRoot().performKeyInput {
            keyDown(key)
            advanceEventTime(700)
            keyUp(key)
        }
        waitForIdle()
    }
}
