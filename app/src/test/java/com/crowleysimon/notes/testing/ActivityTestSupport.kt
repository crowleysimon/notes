package com.crowleysimon.notes.testing

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import org.robolectric.Shadows.shadowOf

/**
 * Sends a key press through the REAL `Activity.dispatchKeyEvent` path.
 *
 * Returns whether the app CONSUMED the ACTION_DOWN, which is the family's
 * global-key contract: Call, `*` and `#` are consumed so the platform never acts
 * on them. Ignoring the result is allowed, but a test that *claims* consumption
 * must assert it.
 *
 * Do NOT read this as "the app handled it": `Activity.onKeyDown` reports
 * KEYCODE_BACK consumed for every activity (it starts key tracking), so Back's
 * value is always true whatever the app does. Back's consequence, not its
 * consumption, is what a test can assert.
 *
 * Compose's `performKeyInput` cannot express a held key: it sends
 * `repeatCount = 0` on both `pressKey` and `keyDown` and has no repeat
 * overload. This goes through the path the app actually uses, so
 * `repeatCount = 3` is a genuinely held key and reaches the real
 * `isInitialPress` guard in `ui/components/KeyRepeat.kt`.
 */
fun Activity.dispatchKey(keyCode: Int, repeatCount: Int = 0): Boolean {
    val consumed = dispatchKeyDown(keyCode, repeatCount)
    dispatchKeyUp(keyCode, repeatCount)
    return consumed
}

/**
 * One `ACTION_DOWN` of a held key, returning whether the app consumed it. The
 * single release that ends the hold is [dispatchKeyUp].
 */
fun Activity.dispatchKeyDown(keyCode: Int, repeatCount: Int): Boolean {
    val downTime = SystemClock.uptimeMillis()
    return dispatchKeyEvent(KeyEvent(downTime, downTime, KeyEvent.ACTION_DOWN, keyCode, repeatCount))
}

/** The one `ACTION_UP` that ends a held key. */
fun Activity.dispatchKeyUp(keyCode: Int, repeatCount: Int) {
    val downTime = SystemClock.uptimeMillis()
    dispatchKeyEvent(KeyEvent(downTime, downTime, KeyEvent.ACTION_UP, keyCode, repeatCount))
}

/** The press must be consumed, so the platform does not act on it. */
fun assertConsumed(consumed: Boolean, what: String) {
    org.junit.Assert.assertTrue("$what must be consumed", consumed)
}

fun Activity.nextStartedIntent(): Intent? = shadowOf(this).nextStartedActivity

fun grantNotificationPermission() {
    val application = ApplicationProvider.getApplicationContext<Application>()
    shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
}
