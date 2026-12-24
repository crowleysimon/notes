package com.crowleysimon.notes.reminders

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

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

        val channel = manager.getNotificationChannel(ReminderNotifications.CHANNEL_ID)
        assertEquals("Custom", channel.name.toString())
    }
}
