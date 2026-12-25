package com.crowleysimon.notes

import android.Manifest
import android.app.Application
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.testing.dispatchKey
import com.crowleysimon.notes.testing.robots.MainActivityHost
import com.crowleysimon.notes.testing.robots.ProcessDeathRobot
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * FAM-10 / family §2: process death while editing must return the user to the
 * editor with the typed draft intact. Before this fix the stack was a plain
 * Navigator field on MainActivity and the draft a plain `remember` in
 * EditScreen, so a recreation reset the app to the list and dropped the text.
 *
 * The test drives the real entry point (MainActivity), the real Room database
 * and the real key path into the editor, then recreates the activity after a
 * text replacement and asserts the editor is still on top with the unsaved
 * draft in the field. A restore that re-seeds from the database cannot pass:
 * the draft deliberately differs from the stored body, and the stored body is
 * asserted untouched.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34], qualifiers = "w360dp-h800dp")
class ProcessDeathRestoreFlowTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val host = MainActivityHost()
    private val robot = ProcessDeathRobot(host)

    @Inject
    lateinit var repository: NotesRepository

    @Inject
    lateinit var database: NotesDatabase

    @Before
    fun setUp() {
        hiltRule.inject()
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        runBlocking { database.clearAllTables() }
    }

    private fun press(keyCode: Int) {
        robot.runOnUiThread { robot.activity.dispatchKey(keyCode) }
        robot.waitForIdle()
    }

    private fun onScreen(text: String): Boolean =
        robot.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    /**
     * The editor is only "up" when its own header, its own hint text and its
     * field are showing: the note screen's hint bar also carries the word
     * "Edit", so the header alone would not separate the two screens.
     */
    private fun assertInEditor() {
        robot.onNodeWithText("Edit").assertExists()
        assertTrue(
            "the editor's Save hint must be showing",
            onScreen("Save · changes are kept"),
        )
        assertTrue(
            "the editor must have a text field",
            robot.onAllNodes(robot.hasSetTextAction()).fetchSemanticsNodes().isNotEmpty(),
        )
    }

    @Test
    fun `the editor and its draft survive recreation`() {
        val id = runBlocking { repository.createTextNote(STORED_TITLE) }
        runBlocking { delay(10) }

        robot.onNodeWithText(STORED_TITLE).performClick()
        robot.waitForIdle()
        press(KeyEvent.KEYCODE_CALL)
        assertInEditor()

        robot.onNode(robot.hasSetTextAction()).performTextReplacement(TYPED_DRAFT)
        robot.waitForIdle()

        robot.scenario.recreate()
        robot.waitForIdle()

        // Both halves must be saveable: without the stack the editor never
        // recomposes, and without the draft it comes back showing the stored
        // body.
        assertInEditor()
        robot.onNode(robot.hasSetTextAction()).assertTextEquals(TYPED_DRAFT)
        assertEquals(
            "the draft is still unsaved — the editor was restored, not written",
            STORED_TITLE,
            runBlocking { repository.getNote(id) }!!.note.body,
        )
    }

    private companion object {
        const val STORED_TITLE = "Stored title"
        const val TYPED_DRAFT = "alpha draft kept"
    }
}
