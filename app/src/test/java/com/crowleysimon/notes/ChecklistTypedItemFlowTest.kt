package com.crowleysimon.notes

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.view.KeyEvent
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.testing.GrantPostNotificationsRule
import com.crowleysimon.notes.testing.dispatchKey
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlin.time.Duration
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
    val composeRule = createAndroidComposeRule<MainActivity>(
        ComposeUiTestConfig(inputMode = InputMode.Keyboard, testTimeout = Duration.INFINITE),
    )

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
        composeRule.runOnUiThread { composeRule.activity.dispatchKey(keyCode) }
        composeRule.waitForIdle()
    }

    private fun onScreen(text: String): Boolean =
        composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun onScreenField(): Boolean =
        composeRule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()

    private fun notes() = runBlocking { repository.observeNotes().first() }

    @Test
    fun checklistAddItemTypeInsteadAddsAnItem() {
        val checklistId = runBlocking {
            repository.createChecklist("Chores", listOf("Bins", "Wash", "Vacuum"))
        }
        runBlocking { delay(10) }
        val listCountBefore = notes().size
        assertEquals("the seed is one list row", 1, listCountBefore)

        composeRule.waitUntil(timeoutMillis = 5_000) { onScreen("Chores") }
        composeRule.onNodeWithText("Chores").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { onScreen("[ ] Bins") }

        // Denied before Call is chosen, so the capture screen requests the
        // microphone and then falls back to the typed path.
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .denyPermissions(Manifest.permission.RECORD_AUDIO)

        press(KeyEvent.KEYCODE_CALL)

        var requestCode = -1
        composeRule.waitUntil(timeoutMillis = 5_000) {
            val started = shadowOf(composeRule.activity).nextStartedActivityForResult
            if (started != null) requestCode = started.requestCode
            started?.intent?.action == REQUEST_PERMISSIONS
        }
        composeRule.runOnUiThread {
            composeRule.activity.onRequestPermissionsResult(
                requestCode,
                arrayOf(Manifest.permission.RECORD_AUDIO),
                intArrayOf(PackageManager.PERMISSION_DENIED),
            )
        }
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            onScreen("Microphone permission needed.")
        }
        composeRule.waitUntil(timeoutMillis = 5_000) { onScreen("Type instead") }

        composeRule.onAllNodesWithText("Type instead")[0].performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) { onScreenField() }
        composeRule.waitUntil(timeoutMillis = 5_000) { onScreen("Edit item") }
        composeRule.onNodeWithText("Edit item").assertIsDisplayed()
        composeRule.onNode(hasSetTextAction()).performTextReplacement("typeditem")
        composeRule.onNodeWithText("Save").performClick()

        // Save closes the item editor; the item must have landed in the
        // checklist, not in a new note beside it.
        composeRule.waitUntil(timeoutMillis = 5_000) { !onScreenField() }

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
        // ScreenHeader prefixes its subtitle with two spaces. Target that
        // exact text so the off-screen list row's "0/4" cannot match instead.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onNodeWithText("  0/4").isDisplayed()
        }
        composeRule.onNodeWithText("  0/4").assertIsDisplayed()
    }

    private companion object {
        /** The platform action behind `ActivityResultContracts.RequestPermission`. */
        const val REQUEST_PERMISSIONS = "android.content.pm.action.REQUEST_PERMISSIONS"
    }
}
