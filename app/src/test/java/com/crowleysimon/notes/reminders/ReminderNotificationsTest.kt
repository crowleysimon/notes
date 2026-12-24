package com.crowleysimon.notes.reminders

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.room.Room
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.testing.grantPostNotifications
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowPendingIntent

@RunWith(RobolectricTestRunner::class)
class ReminderNotificationsTest {
    private lateinit var context: Context
    private lateinit var manager: NotificationManager
    private lateinit var notifications: ReminderNotifications
    private lateinit var database: NotesDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        manager = context.getSystemService(NotificationManager::class.java)
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries().build()
        notifications = ReminderNotifications(context, NotesRepository(database.notesDao(), java.time.Clock.systemUTC()))
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `ensureChannel creates the channel when missing`() {
        notifications.ensureChannel()

        assertNotNull(manager.getNotificationChannel(ReminderNotifications.CHANNEL_ID))
    }

    @Test
    fun `ensureChannel leaves an existing channel untouched`() {
        manager.createNotificationChannel(
            NotificationChannel(
                ReminderNotifications.CHANNEL_ID,
                "Custom",
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )

        notifications.ensureChannel()

        assertEquals("Custom", manager.getNotificationChannel(ReminderNotifications.CHANNEL_ID).name.toString())
    }

    @Test
    fun `both actions carry the exact due token and collision-free identity`() = runTest {
        val repository = NotesRepository(database.notesDao(), java.time.Clock.systemUTC())
        val noteId = repository.createTextNote("Call Mum")
        val dueAt = 123_456_789L
        repository.setNoteReminder(noteId, dueAt)
        grantPostNotifications()

        notifications.show(noteId, null, dueAt, "Call Mum", "Call Mum")

        val actions = manager.activeNotifications.single().notification.actions
        assertEquals(2, actions.size)
        actions.forEach { action ->
            val intent = shadowOf(action.actionIntent).savedIntent
            assertEquals(noteId, intent.getStringExtra(ReminderReceiver.EXTRA_NOTE_ID))
            assertNull(intent.getStringExtra(ReminderReceiver.EXTRA_ITEM_ID))
            assertEquals(dueAt, intent.getLongExtra(ReminderReceiver.EXTRA_REMINDER_AT, -1L))
            assertEquals(dueAt.toString(), intent.data?.getQueryParameter("reminderAt"))
        }
    }
}
