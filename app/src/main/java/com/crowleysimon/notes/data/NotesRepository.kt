package com.crowleysimon.notes.data

import com.crowleysimon.notes.status.ActiveReminder
import com.crowleysimon.notes.status.NotesStatusFormatter
import com.crowleysimon.notes.status.NotesStatusSink
import com.crowleysimon.notes.status.NotesStatusStore
import java.time.Clock
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

data class NoteListItem(
    val id: String,
    val title: String,
    val snippet: String,
    val kind: NoteKind,
    val pinned: Boolean,
    val reminderAt: Long?,
    val hasReminder: Boolean,
    val reminderOverdue: Boolean,
    val updatedAt: Long,
    val checkedCount: Int,
    val itemCount: Int,
)

data class SearchResult(
    val noteId: String,
    val title: String,
    val snippet: String,
)

data class ReminderTarget(
    val noteId: String,
    val itemId: String?,
    val text: String,
    val noteTitle: String,
)

data class FutureReminder(
    val target: ReminderTarget,
    val atMillis: Long,
)

/**
 * Titles shown in the note list when a note has no stored title of its own.
 * The app binds the values from [com.crowleysimon.notes.di.DatabaseModule] so
 * they come from string resources; the literal defaults keep the class
 * constructible without Android (tests, previews).
 */
class DisplayTitles(
    val emptyNote: String = "(Empty note)",
    val checklist: String = "Checklist",
    val reminder: String = "Reminder",
) {
    @Inject constructor() : this(emptyNote = "(Empty note)", checklist = "Checklist", reminder = "Reminder")
}

@Singleton
class NotesRepository(
    private val dao: NotesDao,
    private val clock: Clock,
    private val displayTitles: DisplayTitles = DisplayTitles(),
    private val statusSink: NotesStatusSink = NotesStatusSink.NoOp,
) {
    @Inject
    constructor(
        dao: NotesDao,
        clock: Clock,
        displayTitles: DisplayTitles,
        statusStore: NotesStatusStore,
    ) : this(
        dao = dao,
        clock = clock,
        displayTitles = displayTitles,
        statusSink = statusStore,
    )
    fun observeNotes(): Flow<List<NoteListItem>> =
        dao.observeNotes().map { notes -> notes.map { it.toListItem() } }

    fun observeNote(id: String): Flow<NoteWithItems?> = dao.observeNote(id)

    suspend fun getNote(id: String): NoteWithItems? = dao.getNote(id)

    suspend fun exportSnapshot(): List<NoteWithItems> = dao.exportNotes()

    suspend fun createTextNote(body: String): String {
        val now = clock.millis()
        val id = UUID.randomUUID().toString()
        dao.upsertNote(
            NoteEntity(
                id = id,
                kind = NoteKind.TEXT,
                body = body.trim(),
                pinned = false,
                reminderAt = null,
                createdAt = now,
                updatedAt = now,
                deletedAt = null,
            ),
        )
        return id
    }

    suspend fun createChecklist(title: String, items: List<String> = emptyList()): String {
        val now = clock.millis()
        val id = UUID.randomUUID().toString()
        dao.createChecklist(
            NoteEntity(
                id = id,
                kind = NoteKind.CHECKLIST,
                body = title.trim(),
                pinned = false,
                reminderAt = null,
                createdAt = now,
                updatedAt = now,
                deletedAt = null,
            ),
            cleanTexts(items),
            now,
        )
        return id
    }

    suspend fun appendItems(noteId: String, texts: List<String>): List<String> {
        val clean = cleanTexts(texts)
        if (clean.isEmpty()) return emptyList()
        return dao.appendItems(noteId, clean, clock.millis()).map { it.id }
    }

    suspend fun updateBody(noteId: String, body: String) {
        dao.updateBody(noteId, body.trim(), clock.millis())
        refreshStatusSnapshot()
    }

    suspend fun updateItemText(itemId: String, text: String) {
        dao.updateItemText(itemId, text.trim(), clock.millis())
        refreshStatusSnapshot()
    }

    suspend fun toggleItem(itemId: String) {
        val item = dao.getItem(itemId) ?: return
        setItemChecked(itemId, !item.checked)
    }

    suspend fun setItemChecked(itemId: String, checked: Boolean) {
        dao.setItemChecked(itemId, checked, clock.millis())
        refreshStatusSnapshot()
    }

    suspend fun togglePin(noteId: String) {
        val note = dao.getNote(noteId)?.note ?: return
        dao.setPinned(noteId, !note.pinned, clock.millis())
    }

    suspend fun deleteNote(noteId: String) {
        dao.deleteNote(noteId, clock.millis())
        refreshStatusSnapshot()
    }

    suspend fun deleteItem(itemId: String) {
        dao.softDeleteItem(itemId, clock.millis())
        refreshStatusSnapshot()
    }

    suspend fun undoDeleteNote(noteId: String) {
        dao.undoDeleteNote(noteId, clock.millis())
        refreshStatusSnapshot()
    }

    suspend fun convertToChecklist(noteId: String) {
        val note = dao.getNote(noteId)?.note ?: return
        val texts = note.body.split('\n', ',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        dao.convertToChecklist(noteId, texts, clock.millis())
        refreshStatusSnapshot()
    }

    suspend fun setNoteReminder(noteId: String, at: Long?) {
        dao.setNoteReminder(noteId, at, clock.millis())
        refreshStatusSnapshot()
    }

    suspend fun setItemReminder(itemId: String, at: Long?) {
        dao.setItemReminder(itemId, at, clock.millis())
        refreshStatusSnapshot()
    }

    suspend fun reminderTarget(noteId: String, itemId: String?): ReminderTarget? {
        val note = dao.getNote(noteId) ?: return null
        val item = itemId?.let { dao.getItem(it) }
        return ReminderTarget(
            noteId = noteId,
            itemId = itemId,
            text = item?.text ?: note.note.body.ifBlank { "Note" },
            noteTitle = note.note.body.ifBlank { "Checklist" },
        )
    }

    fun search(query: String): Flow<List<SearchResult>> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            return kotlinx.coroutines.flow.flowOf(emptyList())
        }
        val escaped = escapeLike(trimmed)
        return kotlinx.coroutines.flow.combine(
            dao.searchNotes(escaped, displayTitles.emptyNote, displayTitles.checklist),
            dao.searchItemNoteIds(escaped),
        ) { notes, itemNoteIds ->
            val byId = LinkedHashMap<String, SearchResult>()
            notes.forEach { note ->
                val listItem = note.toListItem()
                byId[note.note.id] = SearchResult(note.note.id, listItem.title, listItem.snippet)
            }
            itemNoteIds.forEach { noteId ->
                if (!byId.containsKey(noteId)) {
                    dao.getNote(noteId)?.let { note ->
                        val listItem = note.toListItem()
                        byId[noteId] = SearchResult(noteId, listItem.title, listItem.snippet)
                    }
                }
            }
            byId.values.toList()
        }
    }

    suspend fun futureReminders(): List<FutureReminder> {
        val now = clock.millis()
        val notes = dao.notesWithReminders()
        val items = dao.itemsWithReminders().filter { !it.checked }
        val noteById = dao.activeNotes().associateBy { it.id }
        val fromNotes = notes.mapNotNull { note ->
            note.reminderAt?.takeIf { it > now }?.let { at ->
                FutureReminder(
                    target = ReminderTarget(
                        noteId = note.id,
                        itemId = null,
                        text = note.body.ifBlank { "Note" },
                        noteTitle = note.body.ifBlank { "Note" },
                    ),
                    atMillis = at,
                )
            }
        }
        val fromItems = items.mapNotNull { item ->
            item.reminderAt?.takeIf { it > now }?.let { at ->
                val parent = noteById[item.noteId]
                FutureReminder(
                    target = ReminderTarget(
                        noteId = item.noteId,
                        itemId = item.id,
                        text = item.text,
                        noteTitle = parent?.body?.ifBlank { "Checklist" } ?: "Checklist",
                    ),
                    atMillis = at,
                )
            }
        }
        return fromNotes + fromItems
    }

    suspend fun refreshStatusSnapshot() {
        val activeReminders = activeReminders()
        val snapshot = NotesStatusFormatter.format(
            reminders = activeReminders,
            nowEpochMs = clock.millis(),
            zone = clock.zone,
            fallbackTitle = displayTitles.reminder,
        )
        statusSink.update(snapshot)
    }

    private suspend fun activeReminders(): List<ActiveReminder> {
        val notes = dao.notesWithReminders()
        val items = dao.itemsWithReminders().filter { !it.checked }
        val activeNoteIds = dao.activeNotes().map { it.id }.toSet()
        val fromNotes = notes.mapNotNull { note ->
            note.reminderAt?.let { at ->
                val title = note.body.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
                    ?: if (note.kind == NoteKind.CHECKLIST) {
                        displayTitles.checklist
                    } else {
                        displayTitles.emptyNote
                    }
                ActiveReminder(title = title, dueEpochMs = at)
            }
        }
        val fromItems = items.mapNotNull { item ->
            if (item.noteId !in activeNoteIds) return@mapNotNull null
            item.reminderAt?.let { at ->
                val title = item.text.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
                    ?: displayTitles.checklist
                ActiveReminder(title = title, dueEpochMs = at)
            }
        }
        return fromNotes + fromItems
    }

    private fun cleanTexts(texts: List<String>): List<String> =
        texts.map { it.trim() }.filter { it.isNotEmpty() }

    private fun escapeLike(value: String): String =
        value
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")

    private fun NoteWithItems.toListItem(): NoteListItem {
        val active = activeItems
        val reminders = buildList {
            note.reminderAt?.let(::add)
            active.forEach { item -> item.reminderAt?.let(::add) }
        }
        val title: String
        val snippet: String
        if (note.kind == NoteKind.CHECKLIST) {
            title = note.body.ifBlank { displayTitles.checklist }
            snippet = active.joinToString(", ") { it.text }.take(60)
        } else {
            val lines = note.body.trim().lines()
            title = lines.firstOrNull()?.takeIf { it.isNotBlank() } ?: displayTitles.emptyNote
            snippet = lines.drop(1).joinToString(" ").trim().take(60)
        }
        return NoteListItem(
            id = note.id,
            title = title,
            snippet = snippet,
            kind = note.kind,
            pinned = note.pinned,
            reminderAt = note.reminderAt,
            hasReminder = reminders.isNotEmpty(),
            reminderOverdue = reminders.any { it <= clock.millis() },
            updatedAt = note.updatedAt,
            checkedCount = active.count { it.checked },
            itemCount = active.size,
        )
    }
}
