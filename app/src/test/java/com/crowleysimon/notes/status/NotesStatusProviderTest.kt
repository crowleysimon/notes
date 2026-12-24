package com.crowleysimon.notes.status

import android.content.ContentValues
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.family.ui.status.FamilyStatusContract
import com.crowleysimon.notes.data.DisplayTitles
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class NotesStatusProviderTest {

    private lateinit var context: Context
    private lateinit var provider: NotesStatusProvider
    private lateinit var store: NotesStatusStore
    private lateinit var database: NotesDatabase
    private lateinit var previousPermissionCheck: (Context) -> Int

    private val zone = ZoneId.of("UTC")
    // Tuesday 2026-09-15 10:00 UTC
    private val clock = Clock.fixed(Instant.parse("2026-09-15T10:00:00Z"), zone)

    @Before
    fun setUp() {
        previousPermissionCheck = notesStatusPermissionCheck
        // Direct ContentProvider calls have no Binder caller identity in Robolectric.
        notesStatusPermissionCheck = { android.content.pm.PackageManager.PERMISSION_GRANTED }
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("notes_status_snapshot", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        provider = Robolectric.buildContentProvider(NotesStatusProvider::class.java)
            .create(FamilyStatusContract.Notes.AUTHORITY)
            .get()
        store = NotesStatusStore(context)
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .build()
    }

    @After
    fun tearDown() {
        notesStatusPermissionCheck = previousPermissionCheck
        database.close()
    }

    @Test
    fun `foreign UID denied while allowed Launcher UID can read only the next summary`() {
        val previous = notesStatusPermissionCheck
        store.update(NotesStatusSnapshot(text = "Next reminder", dueEpochMs = 100, title = "Next"))
        try {
            notesStatusPermissionCheck = { android.content.pm.PackageManager.PERMISSION_DENIED }
            assertThrows(SecurityException::class.java) {
                provider.query(FamilyStatusContract.Notes.CONTENT_URI, null, null, null, null)
            }
            notesStatusPermissionCheck = { android.content.pm.PackageManager.PERMISSION_GRANTED }
            provider.query(
                FamilyStatusContract.Notes.CONTENT_URI,
                arrayOf(FamilyStatusContract.COL_TEXT),
                null,
                null,
                null,
            ).use {
                assertEquals(1, it.columnCount)
                assertTrue(it.moveToFirst())
                assertEquals("Next reminder", it.getString(0))
            }
        } finally {
            notesStatusPermissionCheck = previous
        }
    }

    @Test
    fun `returns empty cursor when no active reminder snapshot is stored`() {
        provider.query(FamilyStatusContract.Notes.CONTENT_URI, null, null, null, null).use { cursor ->
            assertEquals(0, cursor.count)
            assertEquals(FamilyStatusContract.Notes.CONTENT_URI, cursor.notificationUri)
        }
    }

    @Test
    fun `exposes active reminder snapshot and clears back to empty`() {
        val due = Instant.parse("2026-09-15T14:00:00Z").toEpochMilli()
        store.update(NotesStatusSnapshot(text = "Call vet 14:00", dueEpochMs = due, title = "Call vet"))

        provider.query(FamilyStatusContract.Notes.CONTENT_URI, null, null, null, null).use { cursor ->
            assertEquals(1, cursor.count)
            assertTrue(cursor.moveToFirst())
            assertEquals(
                "Call vet 14:00",
                cursor.getString(cursor.getColumnIndexOrThrow(FamilyStatusContract.COL_TEXT)),
            )
            assertEquals(
                due,
                cursor.getLong(cursor.getColumnIndexOrThrow(FamilyStatusContract.Notes.COL_DUE_EPOCH_MS)),
            )
            assertEquals(
                "Call vet",
                cursor.getString(cursor.getColumnIndexOrThrow(FamilyStatusContract.Notes.COL_TITLE)),
            )
        }

        // Custom projection subset.
        provider.query(
            FamilyStatusContract.Notes.CONTENT_URI,
            arrayOf(FamilyStatusContract.COL_TEXT),
            null,
            null,
            null,
        ).use { cursor ->
            assertEquals(1, cursor.columnCount)
            assertTrue(cursor.moveToFirst())
            assertEquals("Call vet 14:00", cursor.getString(0))
        }

        store.update(null)
        provider.query(FamilyStatusContract.Notes.CONTENT_URI, null, null, null, null).use { cursor ->
            assertEquals(0, cursor.count)
        }
    }

    @Test
    fun `repository reminder lifecycle updates snapshot and notifies content uri`() = runBlocking {
        val notifications = AtomicInteger(0)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                notifications.incrementAndGet()
            }
        }
        context.contentResolver.registerContentObserver(
            FamilyStatusContract.Notes.CONTENT_URI,
            false,
            observer,
        )
        try {
            val repo = NotesRepository(database.notesDao(), clock, DisplayTitles(), store)
            val noteId = repo.createTextNote("Call vet")
            val due = Instant.parse("2026-09-15T14:00:00Z").toEpochMilli()

            repo.setNoteReminder(noteId, due)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, notifications.get())

            provider.query(FamilyStatusContract.Notes.CONTENT_URI, null, null, null, null).use { cursor ->
                assertEquals(1, cursor.count)
                assertTrue(cursor.moveToFirst())
                assertEquals("Call vet 14:00", cursor.getString(0))
                assertEquals(due, cursor.getLong(1))
                assertEquals("Call vet", cursor.getString(2))
            }

            // Clearing the reminder removes the snapshot and notifies again.
            repo.setNoteReminder(noteId, null)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(2, notifications.get())

            provider.query(FamilyStatusContract.Notes.CONTENT_URI, null, null, null, null).use { cursor ->
                assertEquals(0, cursor.count)
            }
        } finally {
            context.contentResolver.unregisterContentObserver(observer)
        }
    }

    @Test
    fun `unknown uri returns empty cursor and null mime type`() {
        val unknown = Uri.parse("content://${FamilyStatusContract.Notes.AUTHORITY}/other")
        assertNull(provider.getType(unknown))
        assertNotNull(provider.getType(FamilyStatusContract.Notes.CONTENT_URI))
        provider.query(unknown, null, null, null, null).use { cursor ->
            assertEquals(0, cursor.count)
        }
    }

    @Test(expected = UnsupportedOperationException::class)
    fun `insert throws UnsupportedOperationException`() {
        provider.insert(FamilyStatusContract.Notes.CONTENT_URI, ContentValues())
    }

    @Test(expected = UnsupportedOperationException::class)
    fun `update throws UnsupportedOperationException`() {
        provider.update(FamilyStatusContract.Notes.CONTENT_URI, ContentValues(), null, null)
    }

    @Test(expected = UnsupportedOperationException::class)
    fun `delete throws UnsupportedOperationException`() {
        provider.delete(FamilyStatusContract.Notes.CONTENT_URI, null, null)
    }
}
