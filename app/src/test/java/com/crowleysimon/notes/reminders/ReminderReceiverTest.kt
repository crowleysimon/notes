package com.crowleysimon.notes.reminders

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationManagerCompat
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDao
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.data.ReminderTarget
import com.crowleysimon.notes.testing.FakeReminderScheduler
import com.crowleysimon.notes.testing.grantPostNotifications
import java.time.Clock
import java.time.Instant
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.time.ZoneId
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ReminderReceiverTest {
    private lateinit var context: Context
    private lateinit var database: NotesDatabase
    private lateinit var repository: NotesRepository
    private lateinit var notifications: ReminderNotifications
    private lateinit var receiver: ReminderReceiver
    private lateinit var scheduler: FakeReminderScheduler

    private val clock = Clock.fixed(Instant.parse("2026-09-11T10:00:00Z"), ZoneId.of("UTC"))

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        grantPostNotifications()
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        repository = NotesRepository(database.notesDao(), clock)
        notifications = ReminderNotifications(context, repository)
        scheduler = FakeReminderScheduler()
        receiver = ReminderReceiver().apply {
            repository = this@ReminderReceiverTest.repository
            notifications = this@ReminderReceiverTest.notifications
            appContext = this@ReminderReceiverTest.context
            actionHandler = ReminderActionHandler(this@ReminderReceiverTest.repository, scheduler, notifications, clock)
        }
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `alarm delivery ignores a stale due time and preserves the current reminder`() = runTest {
        val noteId = repository.createTextNote("Call Mum")
        val reminderAt = clock.millis() + 60_000
        repository.setNoteReminder(noteId, reminderAt)

        receiver.handle(null, noteId, null, reminderAt - 1)

        assertEquals(reminderAt, repository.observeNote(noteId).first()!!.note.reminderAt)
        assertTrue(NotificationManagerCompat.from(context).activeNotifications.isEmpty())
    }

    @Test
    fun `alarm delivery requires its persisted due time`() = runTest {
        val noteId = repository.createTextNote("Call Mum")
        repository.setNoteReminder(noteId, clock.millis() + 60_000)

        receiver.handle(null, noteId, null, null)

        assertTrue(NotificationManagerCompat.from(context).activeNotifications.isEmpty())
        assertTrue(repository.observeNote(noteId).first()!!.note.reminderAt != null)
    }

    @Test
    fun `show branch posts a notification and keeps its action token valid`() = runTest {
        val noteId = repository.createTextNote("Call Mum")
        val reminderAt = clock.millis() + 60_000
        repository.setNoteReminder(noteId, reminderAt)

        receiver.handle(null, noteId, null, reminderAt)

        assertEquals(reminderAt, repository.observeNote(noteId).first()!!.note.reminderAt)
        assertEquals(1, NotificationManagerCompat.from(context).activeNotifications.size)
    }

    @Test
    fun `tokenless actions cannot move or complete a current reminder`() = runTest {
        val noteId = repository.createTextNote("Call Mum")
        val dueAt = clock.millis() + 60_000
        repository.setNoteReminder(noteId, dueAt)

        receiver.handle(ReminderReceiver.ACTION_SNOOZE, noteId, null, null)
        receiver.handle(ReminderReceiver.ACTION_MARK_DONE, noteId, null, null)

        assertEquals(dueAt, repository.observeNote(noteId).first()!!.note.reminderAt)
        assertTrue(scheduler.scheduled.isEmpty())
        assertTrue(scheduler.cancelled.isEmpty())
    }

    @Test
    fun `notification actions keep the exact token and can still snooze after delivery`() = runTest {
        val noteId = repository.createTextNote("Call Mum")
        val reminderAt = clock.millis() + 60_000
        repository.setNoteReminder(noteId, reminderAt)

        receiver.handle(null, noteId, null, reminderAt)
        receiver.handle(ReminderReceiver.ACTION_SNOOZE, noteId, null, reminderAt)

        assertEquals(clock.millis() + 600_000, repository.observeNote(noteId).first()!!.note.reminderAt)
        assertEquals(1, scheduler.scheduled.size)
        assertTrue(NotificationManagerCompat.from(context).activeNotifications.isEmpty())
    }

    @Test
    fun `note reminder notification uses the first line as its title`() = runTest {
        val noteId = repository.createTextNote("Call Mum\nabout the shed")
        val reminderAt = clock.millis() + 60_000
        repository.setNoteReminder(noteId, reminderAt)

        receiver.handle(null, noteId, null, reminderAt)

        val notification = shadowOf(context.getSystemService(NotificationManager::class.java))
            .allNotifications.single()
        assertEquals("Call Mum\nabout the shed", notification.extras.getCharSequence(Notification.EXTRA_TITLE))
        assertEquals("Call Mum\nabout the shed", notification.extras.getCharSequence(Notification.EXTRA_TEXT))
    }

    @Test
    fun `show branch clears the reminder when notifications are disabled`() = runTest {
        val noteId = repository.createTextNote("Call Mum")
        val reminderAt = clock.millis() + 60_000
        repository.setNoteReminder(noteId, reminderAt)
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)

        receiver.handle(null, noteId, null, reminderAt)

        assertNull(repository.observeNote(noteId).first()!!.note.reminderAt)
        assertTrue(NotificationManagerCompat.from(context).activeNotifications.isEmpty())
    }

    @Test
    fun `denied delivery consumes a note exactly once`() = runTest {
        val noteId = repository.createTextNote("Call Mum")
        repository.setNoteReminder(noteId, clock.millis() + 60_000)
        val before = requireNotNull(repository.reminderOperation(ReminderTarget(noteId, null, "", "")))
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)

        receiver.handle(null, noteId, null, requireNotNull(before.reminderAt))

        val after = requireNotNull(repository.reminderOperation(ReminderTarget(noteId, null, "", "")))
        assertNull(repository.observeNote(noteId).first()!!.note.reminderAt)
        assertNull(after.reminderAt)
        assertEquals(before.revision + 1, after.revision)
        assertEquals(0, repository.markReminderApplied(before))
        assertEquals(0, repository.reminderOperation(ReminderTarget(noteId, null, "", ""))!!.appliedRevision)
        assertTrue(scheduler.cancelled.isEmpty())
    }

    @Test
    fun `denied delivery checks an item and clears it in one outbox revision`() = runTest {
        val listId = repository.createChecklist("Chores", listOf("Take bins out"))
        val itemId = repository.observeNote(listId).first()!!.activeItems.single().id
        val dueAt = clock.millis() + 60_000
        repository.setItemReminder(itemId, dueAt)
        val before = requireNotNull(repository.reminderOperation(ReminderTarget(listId, itemId, "", "")))
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)

        receiver.handle(null, listId, itemId, dueAt)

        val item = repository.observeNote(listId).first()!!.activeItems.single()
        val after = requireNotNull(repository.reminderOperation(ReminderTarget(listId, itemId, "", "")))
        assertTrue(item.checked)
        assertNull(item.reminderAt)
        assertNull(after.reminderAt)
        assertEquals(before.revision + 1, after.revision)
        assertEquals(0, repository.markReminderApplied(before))
        assertEquals(0, repository.reminderOperation(ReminderTarget(listId, itemId, "", ""))!!.appliedRevision)
    }

    @Test
    fun `denied delivery preserves a note rescheduled at the consume boundary`() = runBlocking {
        val noteId = repository.createTextNote("Call Mum")
        val dueAt = clock.millis() + 60_000
        repository.setNoteReminder(noteId, dueAt)
        val target = ReminderTarget(noteId, null, "", "")
        val before = requireNotNull(repository.reminderOperation(target))
        val gate = PostConsumeGate(database.notesDao(), itemDelivery = false)
        useGatedRepository(gate.dao)
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)

        val delivery = async(Dispatchers.IO) { receiver.handle(null, noteId, null, dueAt) }
        assertTrue("delivery did not reach the real DAO consume boundary", gate.awaitConsume())
        val newDueAt = dueAt + 120_000
        repository.setNoteReminder(noteId, newDueAt)
        gate.resume.complete(Unit)
        delivery.await()

        val after = requireNotNull(repository.reminderOperation(target))
        assertEquals(newDueAt, repository.observeNote(noteId).first()!!.note.reminderAt)
        assertEquals(newDueAt, after.reminderAt)
        assertEquals("terminal delivery plus the editor's reschedule", before.revision + 2, after.revision)
        assertEquals(0, repository.markReminderApplied(before))
        assertEquals(0, requireNotNull(repository.reminderOperation(target)).appliedRevision)
        assertTrue(NotificationManagerCompat.from(context).activeNotifications.isEmpty())
    }

    @Test
    fun `denied delivery preserves an item rescheduled at the consume boundary`() = runBlocking {
        val listId = repository.createChecklist("Chores", listOf("Take bins out"))
        val itemId = repository.observeNote(listId).first()!!.activeItems.single().id
        val dueAt = clock.millis() + 60_000
        repository.setItemReminder(itemId, dueAt)
        val target = ReminderTarget(listId, itemId, "", "")
        val before = requireNotNull(repository.reminderOperation(target))
        val gate = PostConsumeGate(database.notesDao(), itemDelivery = true)
        useGatedRepository(gate.dao)
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)

        val delivery = async(Dispatchers.IO) { receiver.handle(null, listId, itemId, dueAt) }
        assertTrue("delivery did not reach the real DAO consume boundary", gate.awaitConsume())
        val newDueAt = dueAt + 120_000
        repository.setItemChecked(itemId, false)
        repository.setItemReminder(itemId, newDueAt)
        gate.resume.complete(Unit)
        delivery.await()

        val item = repository.observeNote(listId).first()!!.activeItems.single()
        val after = requireNotNull(repository.reminderOperation(target))
        assertEquals(newDueAt, item.reminderAt)
        assertFalse(item.checked)
        assertEquals(newDueAt, after.reminderAt)
        assertEquals(before.revision + 2, after.revision)
        assertEquals(0, repository.markReminderApplied(before))
        assertEquals(0, requireNotNull(repository.reminderOperation(target)).appliedRevision)
        assertTrue(NotificationManagerCompat.from(context).activeNotifications.isEmpty())
    }

    private fun useGatedRepository(dao: NotesDao) {
        repository = NotesRepository(dao, clock)
        notifications = ReminderNotifications(context, repository)
        receiver.apply {
            repository = this@ReminderReceiverTest.repository
            notifications = this@ReminderReceiverTest.notifications
            actionHandler = ReminderActionHandler(repository, scheduler, notifications, clock)
        }
    }

    /**
     * Pauses only after the real Room consume returns, before the receiver's next write.
     * The legacy note branch's second markDone=false read is that boundary; an item's
     * markDone=true read is. The fixed single markDone=true transaction reaches the same
     * boundary with its terminal state already committed, so the editor can safely follow.
     */
    private class PostConsumeGate(private val delegate: NotesDao, private val itemDelivery: Boolean) {
        val resume = CompletableFuture<Unit>()
        private val reached = CompletableFuture<Unit>()
        private var unmarkedNoteConsumes = 0

        val dao: NotesDao = Proxy.newProxyInstance(
            NotesDao::class.java.classLoader,
            arrayOf(NotesDao::class.java),
        ) { _, method, arguments ->
            try {
                if (method.name != "consumeReminder") {
                    return@newProxyInstance method.invoke(delegate, *(arguments ?: emptyArray()))
                }
                val args = requireNotNull(arguments)
                // Keep the real transaction and its continuation out of the test gate. The
                // surrounding runBlocking supplies the receiver's coroutine after this returns.
                val result = runBlocking {
                    delegate.consumeReminder(
                        args[0] as String,
                        args[1] as String?,
                        args[2] as Long,
                        args[3] as Boolean,
                        args[4] as Long,
                    )
                }
                val markDone = args[3] as Boolean
                if (!itemDelivery && !markDone) unmarkedNoteConsumes++
                if (markDone || unmarkedNoteConsumes == 2) {
                    reached.complete(Unit)
                    check(resume.get(5, TimeUnit.SECONDS) == Unit) { "test did not release the consume gate" }
                }
                result
            } catch (error: InvocationTargetException) {
                throw error.cause ?: error
            }
        } as NotesDao

        fun awaitConsume(): Boolean = reached.get(5, TimeUnit.SECONDS) == Unit
    }

    @Test
    fun `stale alarm for a soft deleted note does not post a new notification`() = runTest {
        val noteId = repository.createTextNote("Call Mum")
        val reminderAt = clock.millis() + 60_000
        repository.setNoteReminder(noteId, reminderAt)
        notifications.show(noteId, null, reminderAt, "Call Mum", "Call Mum")
        repository.deleteNote(noteId)

        receiver.handle(null, noteId, null, reminderAt)

        assertEquals(1, NotificationManagerCompat.from(context).activeNotifications.size)
    }

    @Test
    fun `missing token cannot produce a second notification for a missing target`() = runTest {
        val dueAt = clock.millis() + 60_000
        notifications.show("gone", null, dueAt, "Call Mum", "Call Mum")

        receiver.handle(null, "gone", null, null)

        assertEquals(1, NotificationManagerCompat.from(context).activeNotifications.size)
    }

    @Test
    fun `stale item alarm does not post another notification`() = runTest {
        val listId = repository.createChecklist("Chores", listOf("Take bins out"))
        val itemId = repository.observeNote(listId).first()!!.activeItems.single().id
        val dueAt = clock.millis() + 60_000
        repository.setItemReminder(itemId, dueAt)
        notifications.show(listId, itemId, dueAt, "Take bins out", "Chores")
        repository.deleteItem(itemId)

        receiver.handle(null, listId, itemId, dueAt)

        assertEquals(1, NotificationManagerCompat.from(context).activeNotifications.size)
        assertTrue(repository.futureReminders().isEmpty())
    }

    @Test
    fun `receiver action routes exact due token and rejects a rescheduled target`() = runTest {
        val noteId = repository.createTextNote("Call Mum")
        val dueAt = clock.millis() + 60_000
        repository.setNoteReminder(noteId, dueAt)

        receiver.handle(ReminderReceiver.ACTION_SNOOZE, noteId, null, dueAt - 1)

        assertEquals(dueAt, repository.observeNote(noteId).first()!!.note.reminderAt)
        assertTrue(scheduler.scheduled.isEmpty())

        receiver.handle(ReminderReceiver.ACTION_SNOOZE, noteId, null, dueAt)

        assertEquals(clock.millis() + 600_000, repository.observeNote(noteId).first()!!.note.reminderAt)
        assertEquals(1, scheduler.scheduled.size)
    }
}
