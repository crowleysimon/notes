package com.crowleysimon.notes.data

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ArchitecturePersistenceTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val clock = TestClock()
    private lateinit var database: NotesDatabase
    private lateinit var repository: NotesRepository

    @get:org.junit.Rule
    val migrationHelper = MigrationTestHelper(
        instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation(),
        file = context.getDatabasePath("room-migration-fixture"),
        driver = AndroidSQLiteDriver(),
        databaseClass = NotesDatabase::class,
    )

    @Before fun setUp() {
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries().build()
        repository = NotesRepository(database.notesDao(), clock)
    }

    @After fun tearDown() { database.close() }

    @Test fun `same committed operation reuses note and item ids`() = runBlocking {
        val original = repository.createTextNote("original", operationId = "voice-1")
        assertEquals(original, repository.createTextNote("duplicate attempt", operationId = "voice-1"))
        assertEquals(1, repository.observeNotes().first().size)
        val items = repository.appendItems(original, listOf("one", "two"), operationId = "items-1")
        assertEquals(items, repository.appendItems(original, listOf("one", "two"), operationId = "items-1"))
        assertEquals(listOf("one", "two"), repository.getNote(original)!!.activeItems.map { it.text })
        repository.appendItems(original, listOf("three"), operationId = "items-2")
        assertEquals(3, repository.getNote(original)!!.activeItems.size)
    }

    @Test fun `revision conflicts preserve local draft content`() = runBlocking {
        val id = repository.createTextNote("base")
        val original = repository.getNote(id)!!.note
        val localDraft = "my unsaved concurrent edit"
        assertEquals(TextSaveResult.Saved, repository.updateText(id, "first", original.revision))
        assertEquals(TextSaveResult.Conflict, repository.updateText(id, localDraft, original.revision))
        assertEquals("first", repository.getNote(id)!!.note.body)
        assertEquals(original.revision + 1, repository.getNote(id)!!.note.revision)
        assertEquals(TextSaveResult.Missing, repository.updateText("missing", "none", 0L))
    }

    @Test fun `history pruning respects undo retention and active children`() = runBlocking {
        val recent = repository.createChecklist("Recent", listOf("keep", "recent undo"))
        val recentItem = repository.getNote(recent)!!.activeItems.single { it.text == "recent undo" }.id
        val expired = repository.createChecklist("Expired", listOf("discard"))
        repository.deleteNote(expired)
        // A restored child protects its still-deleted parent from permanent erasure.
        database.notesDao().getItems(expired).single().let {
            database.notesDao().upsertItems(listOf(it.copy(deletedAt = null)))
        }
        val expiredItem = repository.createChecklist("Orphan", listOf("discarded child")).let { noteId ->
            repository.getNote(noteId)!!.activeItems.single().id.also { itemId ->
                repository.deleteItem(itemId)
                repository.deleteNote(noteId)
            }
        }
        val empty = repository.createTextNote("temporary")
        repository.deleteNote(empty)
        assertEquals(listOf(expiredItem), database.notesDao().expiredItemsBefore(clock.millis()))

        clock.advance(Duration.ofDays(2))
        // This deletion is newer than the cutoff and must remain available for Undo.
        repository.deleteItem(recentItem)
        repository.purgeExpired()

        assertEquals(listOf("keep"), repository.getNote(recent)!!.activeItems.map { it.text })
        assertNotNull(database.notesDao().getItemIncludingDeleted(recentItem))

        val protectedParent = database.notesDao().getNoteIncludingDeleted(expired)
        assertNotNull(protectedParent)
        assertTrue(protectedParent!!.deletedAt != null)
        assertEquals(listOf("discard"), database.notesDao().activeItemsForNote(expired).map { it.text })

        assertNull(database.notesDao().getNoteEntity(empty))
        assertNull(database.notesDao().getItemIncludingDeleted(expiredItem))
    }

    @Test fun `v1 fixture migrates through production SQL and validates against v2`() = runBlocking {
        val path = context.getDatabasePath("room-migration-fixture").apply { delete() }
        migrationHelper.createDatabase(1).use { fixture ->
            fixture.prepare(
                "INSERT INTO notes VALUES ('legacy','TEXT','preserved',0,1234,1,2,NULL)",
            ).use { it.step() }
            fixture.prepare(
                "INSERT INTO checklist_items VALUES ('child','legacy','child text',0,0,NULL,1,2,NULL)",
            ).use { it.step() }
        }
        // The driver-backed helper loads the exported v1/v2 JSON and runs migration validation.
        // Its JUnit rule owns and closes the validated connection after this test.
        migrationHelper.runMigrationsAndValidate(2, listOf(MIGRATION_1_2))
        val migrated = Room.databaseBuilder(context, NotesDatabase::class.java, path.path)
            .addMigrations(MIGRATION_1_2)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .build()
        try {
            assertEquals("preserved", migrated.notesDao().getNoteEntity("legacy")!!.body)
            assertEquals("child text", migrated.notesDao().getItems("legacy").single().text)
            assertEquals(2, migrated.notesDao().reminderOperations().size)
            assertEquals(2, migrated.notesDao().reminderOperations().map { it.requestCode }.toSet().size)
            assertEquals(1L, migrated.notesDao().getNoteEntity("legacy")!!.revision)
        } finally {
            migrated.close()
            path.delete()
        }
    }

    @Test fun `stale scheduler results cannot settle a newer reminder revision`() = runBlocking {
        val id = repository.createTextNote("Time sensitive")
        val target = ReminderTarget(id, null, "", "")
        repository.setNoteReminder(id, clock.millis() + 1000)
        val old = database.notesDao().reminderOperation(target.key())!!
        repository.setNoteReminder(id, clock.millis() + 2000)
        val current = database.notesDao().reminderOperation(target.key())!!
        assertTrue(current.revision > old.revision)

        assertEquals(0, repository.markReminderApplied(old))
        assertEquals(0, repository.markReminderFailed(old, IllegalStateException("stale failure")))
        assertEquals(null, database.notesDao().reminderOperation(target.key())!!.error)
        assertEquals(0L, database.notesDao().reminderOperation(target.key())!!.appliedRevision)
        assertEquals(1, repository.markReminderApplied(current))
        assertEquals(current.revision, database.notesDao().reminderOperation(target.key())!!.appliedRevision)
    }

    @Test fun `colliding legacy hashes still get distinct durable identities and full encoded ids`() = runBlocking {
        val at = clock.millis() + 10000L
        val dao = database.notesDao()
        listOf("AaAa", "BBBB").forEachIndexed { i, id ->
            dao.createTextNote(id, "note $i", 0, 0, "migration-$id")
            repository.setNoteReminder(id, at)
        }
        val operations = dao.reminderOperations()
        assertNotEquals(operations[0].requestCode, operations[1].requestCode)
        assertNotEquals(operations[0].notificationId, operations[1].notificationId)
        assertEquals("AaAa".hashCode(), "BBBB".hashCode())
        assertTrue(operations.all { it.noteId.isNotBlank() && it.revision == 1L })
    }

    private class TestClock : Clock() {
        private var now = Instant.parse("2026-01-30T12:00:00Z")
        fun advance(duration: Duration) { now += duration }
        override fun instant(): Instant = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
    }
}
