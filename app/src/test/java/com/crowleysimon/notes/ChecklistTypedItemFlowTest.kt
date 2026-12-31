package com.crowleysimon.notes

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.testing.GrantPostNotificationsRule
import com.crowleysimon.notes.testing.robots.NotesAppRobot
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Checklist Add item falls back to typing when the microphone is denied.
 *
 * The typed path used to create a standalone text note and open the ordinary
 * note editor, ignoring the checklist the Add item flow was started from. The
 * item never landed on the checklist, and the list grew a new row. The typed
 * editor must be scoped to the checklist and save the text as an item.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34], qualifiers = "w360dp-h800dp")
class ChecklistTypedItemFlowTest {
    /** Before the activity launches, so its first-launch ask cannot block the screen's. */
    @get:Rule(order = -1)
    val notificationsRule = GrantPostNotificationsRule()

    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val app = NotesAppRobot.keyboardWithInfiniteTimeout()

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

    private fun onScreen(text: String): Boolean =
        app.composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun notes() = runBlocking { repository.observeNotes().first() }

    @Test
    fun checklistAddItemTypeInsteadAddsAnItem() {
        val checklistId = runBlocking {
            repository.createChecklist("Chores", listOf("Bins", "Wash", "Vacuum"))
        }
        runBlocking { delay(10) }
        val listCountBefore = notes().size
        assertEquals("the seed is one list row", 1, listCountBefore)

        app.list.openNote("Chores")
        app.note.awaitItemUnchecked("Bins")

        // Denied before Call is chosen, so the capture screen requests the
        // microphone and then falls back to the typed path.
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .denyPermissions(Manifest.permission.RECORD_AUDIO)

        app.note.addChecklistItem()

        var requestCode = -1
        app.await(timeoutMillis = 5_000) {
            val started = shadowOf(app.activity).nextStartedActivityForResult
            if (started != null) requestCode = started.requestCode
            started?.intent?.action == REQUEST_PERMISSIONS
        }
        app.runOnUiThread {
            app.activity.onRequestPermissionsResult(
                requestCode,
                arrayOf(Manifest.permission.RECORD_AUDIO),
                intArrayOf(PackageManager.PERMISSION_DENIED),
            )
        }
        app.waitForIdle()
        app.await(timeoutMillis = 5_000) {
            onScreen("Microphone permission needed.")
        }
        app.capture.awaitTypeInstead()
        app.capture.tapTypeInstead()

        app.edit.awaitShown()
        app.await(timeoutMillis = 5_000) { onScreen("Edit item") }
        app.composeRule.onNodeWithText("Edit item").assertIsDisplayed()
        app.edit.replaceText("typeditem")
        app.edit.tapSave()

        // Save closes the item editor; the item must have landed in the
        // checklist, not in a new note beside it.
        app.edit.awaitClosed()

        val stored = runBlocking { repository.getNote(checklistId) }
        assertNotNull("the checklist must still exist", stored)
        assertEquals(
            "the typed text must become the fourth checklist item",
            listOf("Bins", "Wash", "Vacuum", "typeditem"),
            stored!!.activeItems.map { it.text },
        )

        val list = notes()
        assertEquals("typing must not add a standalone note", listCountBefore, list.size)
        assertEquals(checklistId, list.single().id)
        assertEquals(4, list.single().itemCount)
        app.note.awaitProgress(0, 4)
        app.note.assertProgress(0, 4)
    }

    private companion object {
        /** The platform action behind `ActivityResultContracts.RequestPermission`. */
        const val REQUEST_PERMISSIONS = "android.content.pm.action.REQUEST_PERMISSIONS"
    }
}
