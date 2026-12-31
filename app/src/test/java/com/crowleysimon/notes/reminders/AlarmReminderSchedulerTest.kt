package com.crowleysimon.notes.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.data.ReminderTarget
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class AlarmReminderSchedulerTest {
    private lateinit var context: Context
    private lateinit var alarmManager: AlarmManager
    private lateinit var database: NotesDatabase
    private lateinit var repository: NotesRepository
    private lateinit var scheduler: AlarmReminderScheduler

    private val clock = Clock.fixed(Instant.parse("2026-09-11T10:00:00Z"), ZoneId.of("UTC"))

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        alarmManager = context.getSystemService(AlarmManager::class.java)
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = NotesRepository(database.notesDao(), clock)
        scheduler = AlarmReminderScheduler(
            context,
            alarmManager,
            repository,
            clock,
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `schedule then cancel removes the alarm`() {
        val target = runBlocking {
            repository.createTextNote("Call Mum").let { ReminderTarget(it, null, "Call Mum", "Call Mum") }
        }

        runBlocking { scheduler.schedule(target, clock.millis() + 60_000) }
        assertEquals(1, shadowOf(alarmManager).scheduledAlarms.size)

        runBlocking { scheduler.cancel(target) }

        assertTrue(shadowOf(alarmManager).scheduledAlarms.isEmpty())
    }

    @Test
    fun `cancel without a scheduled alarm does not create a pending intent`() {
        val target = ReminderTarget("missing", "item-1", "Text", "Note")

        runBlocking { scheduler.cancel(target) }

        assertTrue(shadowOf(alarmManager).scheduledAlarms.isEmpty())
        assertNull(pendingIntent(target))
    }

    @Test
    fun `colliding legacy hashes retain separate complete alarm identities`() {
        val targets = listOf("AaAa", "BBBB").map { id ->
            runBlocking { database.notesDao().createTextNote(id, "note $id", 0, 0, "collision-$id") }
            ReminderTarget(id, null, "", "")
        }
        val operations = targets.map { runBlocking { repository.cancelReminder(it) } }
            .let { runBlocking { repository.reminderOperations() } }
        assertEquals(AlarmReminderScheduler.legacyRequest(targets[0]), AlarmReminderScheduler.legacyRequest(targets[1]))
        assertNotEquals(operations[0].requestCode, operations[1].requestCode)
        assertNotEquals(scheduler.reminderUri(operations[0]), scheduler.reminderUri(operations[1]))
        operations.forEach { operation ->
            assertTrue(scheduler.reminderUri(operation).toString().contains(operation.noteId))
        }

        runBlocking { targets.forEach { scheduler.schedule(it, clock.millis() + 60_000) } }
        assertEquals(2, shadowOf(alarmManager).scheduledAlarms.size)
    }

    private fun pendingIntent(target: ReminderTarget): PendingIntent? =
        PendingIntent.getBroadcast(
            context,
            "${target.noteId}:${target.itemId ?: ""}".hashCode(),
            Intent(context, ReminderReceiver::class.java)
                .putExtra(ReminderReceiver.EXTRA_NOTE_ID, target.noteId)
                .putExtra(ReminderReceiver.EXTRA_ITEM_ID, target.itemId),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )
}
