package com.crowleysimon.notes

import android.app.UiModeManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.crowleysimon.notes.settings.SettingsStore
import com.crowleysimon.notes.settings.ThemeMode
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
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Inject
    lateinit var settings: SettingsStore

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    private fun themeLabel(): String? {
        val nodes = composeRule.onAllNodesWithText("Theme: ", substring = true).fetchSemanticsNodes()
        val node = nodes.firstOrNull() ?: return null
        return node.config[SemanticsProperties.Text].firstOrNull()?.text
    }

    private fun appliedNightMode(): Int =
        shadowOf(composeRule.activity.getSystemService(UiModeManager::class.java))
            .applicationNightMode

    @Test
    fun themeSettingCycles() {
        composeRule.onNodeWithText("More").performClick()
        composeRule.onNodeWithText("Settings", substring = true).performClick()

        val before = runBlocking { settings.themeMode.first() }
        val beforeLabel = themeLabel()!!
        composeRule.onNodeWithText(beforeLabel).performClick()
        val expected = before.next()

        // The label is derived from the store's flow, so waiting for it to leave the
        // old value is waiting for the store to have written the new one. The
        // platform mapping then gets its own wait — a single idle frame would assert
        // before `LaunchedEffect(themeMode)` has run.
        composeRule.waitUntil(timeoutMillis = 5_000) { themeLabel() != beforeLabel }
        composeRule.waitUntil(timeoutMillis = 5_000) {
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
        composeRule.onNodeWithText(themeLabel()!!).assertIsDisplayed()
    }
}
