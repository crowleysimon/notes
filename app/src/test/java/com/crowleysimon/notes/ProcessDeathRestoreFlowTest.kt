package com.crowleysimon.notes

import android.Manifest
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.testing.robots.NotesAppRobot
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
    val app = NotesAppRobot()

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

    @Test
    fun `the editor and its draft survive recreation`() {
        val id = runBlocking { repository.createTextNote(STORED_TITLE) }
        runBlocking { delay(10) }

        app.list.openNote(STORED_TITLE)
        app.note.openEditor()
        app.edit.assertShown()

        app.edit.replaceText(TYPED_DRAFT)

        app.recreate()

        // Both halves must be saveable: without the stack the editor never
        // recomposes, and without the draft it comes back showing the stored
        // body.
        app.edit.assertShown()
        app.edit.assertFieldText(TYPED_DRAFT)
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
