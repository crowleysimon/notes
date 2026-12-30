package com.crowleysimon.notes.ui.screens.licences

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.R
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The licence text is read off disk at runtime, so a renamed or missing asset only
 * shows up as a blank screen at runtime. LicenceNotesTest asserts the assets are
 * well formed on disk; nothing asserted that this screen actually reads them.
 */
@RunWith(RobolectricTestRunner::class)
class LicenceTextScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun str(id: Int) = context.getString(id)

    @Test
    fun `a known licence shows its title and first paragraph from the asset`() {
        composeRule.setContent { LicenceTextScreen(licenceId = "mit") }

        // The title is the header, not the first paragraph of the asset.
        composeRule.onAllNodesWithText(LicenceKind.MIT.label)[0].assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Permission is hereby granted", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        // The "unavailable" copy must not show when the asset loaded.
        composeRule.onNodeWithText(str(R.string.licence_unavailable)).assertDoesNotExist()
        composeRule.onNodeWithTag("hint-bar").assertDoesNotExist()
    }

    @Test
    fun `an unknown licence id says so and hides the empty hint bar`() {
        composeRule.setContent { LicenceTextScreen(licenceId = "gpl-9000") }

        composeRule.onNodeWithText(str(R.string.title_licence_fallback)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.licence_unavailable)).assertIsDisplayed()
        composeRule.onNodeWithTag("hint-bar").assertDoesNotExist()
    }
}
