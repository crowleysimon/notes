package com.crowleysimon.notes.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.MIGRATION_1_2
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.data.ReminderTarget
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ReminderOutboxTest {
    private lateinit var repository: NotesRepository
    private lateinit var database: NotesDatabase
    private lateinit var alarms: FlakyAlarmCommands
    private lateinit var alarmManager: AlarmManager
    private lateinit var scheduler: AlarmReminderScheduler
    private val clock = Clock.fixed(Instant.parse("2026-09-11T10:00:00Z"), ZoneId.of("UTC"))

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries().build()
        repository = NotesRepository(database.notesDao(), clock)
        alarmManager = context.getSystemService(AlarmManager::class.java)
        alarms = FlakyAlarmCommands(alarmManager)
        scheduler = AlarmReminderScheduler(context, alarmManager, repository, clock).apply { commands = alarms }
    }

    @After fun close() = database.close()

    @Test fun `schedule failure persists an error and retry applies the desired reminder`() = runTest {
        val at = clock.millis() + 60_000
        val id = repository.createTextNote("Call Mum")
        repository.setNoteReminder(id, at)
        alarms.fail = true

        scheduler.schedule(ReminderTarget(id, null, "Call Mum", "Call Mum"), at)
        val failed = repository.reminderOperation(ReminderTarget(id, null, "", ""))!!
        assertNotNull(failed.error)
        assertTrue(failed.appliedRevision < failed.revision)
        assertTrue(shadowOf(alarmManager).scheduledAlarms.isEmpty())

        alarms.fail = false
        scheduler.rescheduleAll()
        assertEquals(1, shadowOf(alarmManager).scheduledAlarms.size)
        val applied = repository.reminderOperation(ReminderTarget(id, null, "", ""))!!
        assertNull(applied.error)
        assertEquals(applied.revision, applied.appliedRevision)
    }

    @Test fun `cancel failure retains stale alarm until desired state is reconciled`() = runTest {
        val at = clock.millis() + 60_000
        val id = repository.createTextNote("Call Mum")
        repository.setNoteReminder(id, at)
        val target = ReminderTarget(id, null, "Call Mum", "Call Mum")
        scheduler.schedule(target, at)
        repository.setNoteReminder(id, null)
        alarms.fail = true

        scheduler.cancel(target)
        assertNotNull(repository.reminderOperation(ReminderTarget(id, null, "", ""))!!.error)
        assertEquals(1, shadowOf(alarmManager).scheduledAlarms.size)

        alarms.fail = false
        scheduler.rescheduleAll()
        assertTrue(shadowOf(alarmManager).scheduledAlarms.isEmpty())
        val applied = repository.reminderOperation(ReminderTarget(id, null, "", ""))!!
        assertNull(applied.error)
        assertEquals(applied.revision, applied.appliedRevision)
    }

    @Test fun `upgrade cancels a legacy hash alarm before restoring its durable reminder`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val path = context.getDatabasePath("v1-legacy-alarm").apply { delete() }
        val noteId = "AaAa"
        val at = clock.millis() + 60_000
        SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
            db.execSQL("CREATE TABLE notes(id TEXT PRIMARY KEY NOT NULL, kind TEXT NOT NULL, body TEXT NOT NULL, pinned INTEGER NOT NULL, reminderAt INTEGER, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, deletedAt INTEGER)")
            db.execSQL("CREATE TABLE checklist_items(id TEXT PRIMARY KEY NOT NULL, noteId TEXT NOT NULL, text TEXT NOT NULL, checked INTEGER NOT NULL, position INTEGER NOT NULL, reminderAt INTEGER, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, deletedAt INTEGER, FOREIGN KEY(noteId) REFERENCES notes(id) ON DELETE CASCADE)")
            db.execSQL("INSERT INTO notes VALUES ('$noteId', 'TEXT', 'Preserved', 0, $at, 1, 2, NULL)")
            db.version = 1
        }
        val legacyIntent = Intent(context, ReminderReceiver::class.java).putExtra(ReminderReceiver.EXTRA_NOTE_ID, noteId)
        val legacy = PendingIntent.getBroadcast(
            context, AlarmReminderScheduler.legacyRequest(ReminderTarget(noteId, null, "", "")), legacyIntent,
 PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, legacy)
        val migrated = Room.databaseBuilder(context, NotesDatabase::class.java, path.name)
            .addMigrations(MIGRATION_1_2).allowMainThreadQueries().build()
        try {
            val upgradedRepository = NotesRepository(migrated.notesDao(), clock)
            AlarmReminderScheduler(context, alarmManager, upgradedRepository, clock).rescheduleAll()

            assertEquals("Preserved", upgradedRepository.getNote(noteId)!!.note.body)
            assertEquals(1, shadowOf(alarmManager).scheduledAlarms.size)
            assertNull(PendingIntent.getBroadcast(
                context, AlarmReminderScheduler.legacyRequest(ReminderTarget(noteId, null, "", "")), legacyIntent,
 PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            ))
        } finally {
            migrated.close()
            path.delete()
        }
    }

    private class FlakyAlarmCommands(private val alarmManager: AlarmManager) : AlarmCommands {
        private val delegate = AndroidAlarmCommands(alarmManager)
        var fail = false
        override fun schedule(atMillis: Long, operation: PendingIntent, exact: Boolean) {
            if (fail) throw SecurityException("injected scheduling failure")
            delegate.schedule(atMillis, operation, exact)
        }
        override fun cancel(operation: PendingIntent) {
            if (fail) throw SecurityException("injected cancellation failure")
            delegate.cancel(operation)
        }
    }
}
