package com.crowleysimon.notes.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExportSerializerTest {
    private lateinit var database: NotesDatabase
    private lateinit var repository: NotesRepository
    private lateinit var serializer: ExportSerializer

    private val clock = Clock.fixed(Instant.parse("2026-09-11T10:00:00Z"), ZoneId.of("UTC"))

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = NotesRepository(database.notesDao(), clock)
        serializer = ExportSerializer(repository, clock)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `json export contains version notes and items`() = runTest {
        repository.createTextNote("Call Mum")
        repository.createChecklist("Shopping", listOf("Milk", "Eggs"))

        val json = JSONObject(serializer.toJson())

        assertEquals(1, json.getInt("version"))
        assertEquals(2, json.getJSONArray("notes").length())
        assertEquals(2, json.getJSONArray("items").length())
    }

    @Test
    fun `markdown export writes checklist items`() = runTest {
        val listId = repository.createChecklist("Shopping", listOf("Milk", "Eggs"))
        val milk = repository.observeNote(listId).first()!!.activeItems.first()
        repository.setItemChecked(milk.id, true)

        val markdown = serializer.toMarkdown()

        assertTrue(markdown.contains("# Shopping"))
        assertTrue(markdown.contains("- [x] Milk"))
        assertTrue(markdown.contains("- [ ] Eggs"))
    }

    @Test
    fun `markdown export includes text notes verbatim`() = runTest {
        repository.createTextNote("Wifi password is hunter2")

        val markdown = serializer.toMarkdown()

        assertTrue(markdown.contains("Wifi password is hunter2"))
    }

    @Test
    fun `markdown export renders the reminder as a readable time`() = runTest {
        val noteId = repository.createTextNote("Call Mum")
        val at = clock.millis() + 3_600_000
        repository.setNoteReminder(noteId, at)

        val markdown = serializer.toMarkdown()

        assertTrue(markdown.contains("Reminder: Fri 11 Sep 2026, 11:00"))
        assertFalse(markdown.contains(at.toString()))
    }

    @Test
    fun `markdown export renders note and item timestamps as readable times`() = runTest {
        repository.createChecklist("Shopping", listOf("Milk"))
        val noteId = repository.createTextNote("Call Mum")
        repository.setNoteReminder(noteId, clock.millis() + 3_600_000)

        val markdown = serializer.toMarkdown()

        assertTrue(
            markdown.contains(
                "- [ ] Milk\n" +
                    "  Created: Fri 11 Sep 2026, 10:00\n" +
                    "  Updated: Fri 11 Sep 2026, 10:00",
            ),
        )
        assertTrue(
            markdown.contains(
                "Call Mum\n" +
                    "Created: Fri 11 Sep 2026, 10:00\n" +
                    "Updated: Fri 11 Sep 2026, 10:00\n" +
                    "Reminder: Fri 11 Sep 2026, 11:00",
            ),
        )
        assertFalse(markdown.contains(clock.millis().toString()))
    }

    @Test
    fun `markdown export renders item reminders`() = runTest {
        val listId = repository.createChecklist("Shopping", listOf("Milk"))
        val milk = repository.observeNote(listId).first()!!.activeItems.single()
        repository.setItemReminder(milk.id, clock.millis() + 3_600_000)

        val markdown = serializer.toMarkdown()

        assertTrue(
            markdown.contains(
                "- [ ] Milk\n" +
                    "  Created: Fri 11 Sep 2026, 10:00\n" +
                    "  Updated: Fri 11 Sep 2026, 10:00\n" +
                    "  Reminder: Fri 11 Sep 2026, 11:00",
            ),
        )
    }

    @Test
    fun `json export includes item timestamps`() = runTest {
        repository.createChecklist("Shopping", listOf("Milk"))

        val json = JSONObject(serializer.toJson())
        val item = json.getJSONArray("items").getJSONObject(0)

        assertEquals(clock.millis(), item.getLong("createdAt"))
        assertEquals(clock.millis(), item.getLong("updatedAt"))
    }
}
