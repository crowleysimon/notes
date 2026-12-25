package com.crowleysimon.notes.ui.screens.licences

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.R
import com.crowleysimon.notes.testing.robots.ComposeRobotHost
import com.crowleysimon.notes.testing.robots.LicenceTextScreenRobot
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
    val host = ComposeRobotHost()
    private val robot = LicenceTextScreenRobot(host)

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun str(id: Int) = context.getString(id)

    @Test
    fun `a known licence shows its title and first paragraph from the asset`() {
        robot.setContent { LicenceTextScreen(licenceId = "mit") }

        // The title is the header, not the first paragraph of the asset.
        robot.onAllNodesWithText(LicenceKind.MIT.label)[0].assertIsDisplayed()
        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodesWithText("Permission is hereby granted", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        // The "unavailable" copy must not show when the asset loaded.
        robot.onNodeWithText(str(R.string.licence_unavailable)).assertDoesNotExist()
        robot.onNodeWithTag("hint-bar").assertDoesNotExist()
    }

    @Test
    fun `an unknown licence id says so and hides the empty hint bar`() {
        robot.setContent { LicenceTextScreen(licenceId = "gpl-9000") }

        robot.onNodeWithText(str(R.string.title_licence_fallback)).assertIsDisplayed()
        robot.onNodeWithText(str(R.string.licence_unavailable)).assertIsDisplayed()
        robot.onNodeWithTag("hint-bar").assertDoesNotExist()
    }
}
