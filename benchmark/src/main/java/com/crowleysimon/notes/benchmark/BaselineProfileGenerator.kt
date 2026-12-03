package com.crowleysimon.notes.benchmark

import android.view.KeyEvent
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    // Startup-profile rules: only the app's entry path, so R8/D8 can lay out the
    // primary dex around what actually runs at cold start on the F25.
    @Test
    fun startupProfile() {
        rule.collect(
            packageName = "com.crowleysimon.notes",
            includeInStartupProfile = true,
        ) {
            startActivityAndWait()
        }
    }

    // Baseline-profile rules: the CUJ walk (unchanged), also merged into the
    // baseline profile (startup rules are a subset of it).
    @Test
    fun baselineProfile() {
        rule.collect(packageName = "com.crowleysimon.notes") {
            startActivityAndWait()
            device.wait(Until.gone(By.text("Notes")), 1_000)
            device.pressKeyCode(KeyEvent.KEYCODE_DPAD_DOWN)
            device.pressKeyCode(KeyEvent.KEYCODE_DPAD_DOWN)
            device.pressKeyCode(KeyEvent.KEYCODE_DPAD_CENTER)
            device.pressKeyCode(KeyEvent.KEYCODE_BACK)
            device.pressKeyCode(KeyEvent.KEYCODE_CALL)
            device.pressKeyCode(KeyEvent.KEYCODE_BACK)
        }
    }
}
