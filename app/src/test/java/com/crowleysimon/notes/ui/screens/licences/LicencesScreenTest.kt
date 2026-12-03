package com.crowleysimon.notes.ui.screens.licences

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.R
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
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun str(id: Int) = context.getString(id)

    /** A licence row is one merged node whose texts are its title then its subtitle. */
    private fun row(vararg texts: String) = SemanticsMatcher("row $texts") { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.map { it.text } == texts.toList()
    }

    @Test
    fun `the full texts are listed first and the header counts the libraries`() {
        composeRule.setContent { LicencesScreen(onOpenLicence = {}) }

        composeRule.onNodeWithText(str(R.string.title_licences)).assertIsDisplayed()
        val expectedCount = context.resources.getQuantityString(
            R.plurals.licences_library_count,
            LICENCE_ENTRIES.size,
            LICENCE_ENTRIES.size,
        )
        composeRule.onNodeWithText(expectedCount, substring = true).assertIsDisplayed()

        // The first rows are the full texts, in enum order, each offering its own
        // text rather than a library URL.
        LicenceKind.entries.forEach { kind ->
            composeRule.onNode(row(kind.label, str(R.string.licences_full_text)))
                .assertIsDisplayed()
        }
    }

    @Test
    fun `every declared library is on the screen with the licence it ships under`() {
        composeRule.setContent { LicencesScreen(onOpenLicence = {}) }

        // The list is taller than the Robolectric viewport, so scroll each row in.
        LICENCE_ENTRIES.forEach { entry ->
            composeRule.onNode(hasScrollAction())
                .performScrollToNode(hasText(entry.name))
            composeRule.onNode(row(entry.name, entry.licence.label)).assertExists()
        }
    }

    @Test
    fun `choosing a full text opens that licence`() {
        val opened = mutableListOf<LicenceKind>()

        composeRule.setContent { LicencesScreen(onOpenLicence = { opened += it }) }

        composeRule.onNode(row(LicenceKind.MIT.label, str(R.string.licences_full_text)))
            .performClick()

        assertEquals(listOf(LicenceKind.MIT), opened)
    }

    @Test
    fun `choosing a library opens its published licence url in a browser`() {
        composeRule.setContent {
            LicencesScreen(onOpenLicence = { error("a library row is not a full text") })
        }

        val entry = LICENCE_ENTRIES.first()
        composeRule.onNode(row(entry.name, entry.licence.label)).performClick()

        val started = shadowOf(context as Application).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, started?.action)
        assertEquals(entry.url, started?.data?.toString())
    }
}
