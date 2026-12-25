package com.crowleysimon.notes

import android.app.UiModeManager
import com.crowleysimon.notes.settings.SettingsStore
import com.crowleysimon.notes.settings.ThemeMode
import com.crowleysimon.notes.testing.robots.MainActivityHost
import com.crowleysimon.notes.testing.robots.ThemeToggleRobot
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class ThemeToggleTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val host = MainActivityHost()
    private val robot = ThemeToggleRobot(host)

    @Inject
    lateinit var settings: SettingsStore

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    private fun themeLabel(): String? {
        return robot.firstText("Theme: ", substring = true)
    }

    private fun appliedNightMode(): Int =
        shadowOf(robot.activity.getSystemService(UiModeManager::class.java))
            .applicationNightMode

    @Test
    fun themeSettingCycles() {
        robot.onNodeWithText("More").performClick()
        robot.onNodeWithText("Settings", substring = true).performClick()

        val before = runBlocking { settings.themeMode.first() }
        val beforeLabel = themeLabel()!!
        robot.onNodeWithText(beforeLabel).performClick()
        val expected = before.next()

        // The label is derived from the store's flow, so waiting for it to leave the
        // old value is waiting for the store to have written the new one. The
        // platform mapping then gets its own wait — a single idle frame would assert
        // before `LaunchedEffect(themeMode)` has run.
        robot.waitUntil(timeoutMillis = 5_000) { themeLabel() != beforeLabel }
        robot.waitUntil(timeoutMillis = 5_000) {
            appliedNightMode() == expected.toUiNightMode()
        }

        assertEquals(
            "the click must write the cycled mode to the store, not just relabel the row",
            expected,
            runBlocking { settings.themeMode.first() },
        )
        assertEquals(
            "the stored theme must be applied as the platform night mode",
            expected.toUiNightMode(),
            appliedNightMode(),
        )
        robot.onNodeWithText(themeLabel()!!).assertIsDisplayed()
    }
}
