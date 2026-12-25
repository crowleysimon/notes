package com.crowleysimon.notes.ui.screens.licences

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.R
import com.crowleysimon.notes.testing.robots.ComposeRobotHost
import com.crowleysimon.notes.testing.robots.LicencesScreenRobot
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * LicenceNotesTest checks the licence *data* against the build file and the assets.
 * It never rendered the screen, so a licence list that came up empty, or a library
 * row that stopped opening its licence, looked identical to correct behaviour.
 */
@RunWith(RobolectricTestRunner::class)
class LicencesScreenTest {
    @get:Rule
    val host = ComposeRobotHost()
    private val robot = LicencesScreenRobot(host)

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun str(id: Int) = context.getString(id)

    /** A licence row is one merged node whose texts are its title then its subtitle. */
    private fun row(vararg texts: String) = robot.row("row $texts", *texts)

    @Test
    fun `the full texts are listed first and the header counts the libraries`() {
        robot.setContent { LicencesScreen(onOpenLicence = {}) }

        robot.onNodeWithText(str(R.string.title_licences)).assertIsDisplayed()
        val expectedCount = context.resources.getQuantityString(
            R.plurals.licences_library_count,
            LICENCE_ENTRIES.size,
            LICENCE_ENTRIES.size,
        )
        robot.onNodeWithText(expectedCount, substring = true).assertIsDisplayed()

        // The first rows are the full texts, in enum order, each offering its own
        // text rather than a library URL.
        LicenceKind.entries.forEach { kind ->
            robot.onNode(row(kind.label, str(R.string.licences_full_text)))
                .assertIsDisplayed()
        }
    }

    @Test
    fun `every declared library is on the screen with the licence it ships under`() {
        robot.setContent { LicencesScreen(onOpenLicence = {}) }

        // The list is taller than the Robolectric viewport, so scroll each row in.
        LICENCE_ENTRIES.forEach { entry ->
            robot.onNode(robot.hasScrollAction())
                .performScrollToNode(robot.hasText(entry.name))
            robot.onNode(row(entry.name, entry.licence.label)).assertExists()
        }
    }

    @Test
    fun `choosing a full text opens that licence`() {
        val opened = mutableListOf<LicenceKind>()

        robot.setContent { LicencesScreen(onOpenLicence = { opened += it }) }

        robot.onNode(row(LicenceKind.MIT.label, str(R.string.licences_full_text)))
            .performClick()

        assertEquals(listOf(LicenceKind.MIT), opened)
    }

    @Test
    fun `choosing a library opens its published licence url in a browser`() {
        robot.setContent {
            LicencesScreen(onOpenLicence = { error("a library row is not a full text") })
        }

        val entry = LICENCE_ENTRIES.first()
        robot.onNode(row(entry.name, entry.licence.label)).performClick()

        val started = shadowOf(context as Application).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, started?.action)
        assertEquals(entry.url, started?.data?.toString())
    }
}
