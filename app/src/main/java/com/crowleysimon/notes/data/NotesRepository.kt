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
    suspend fun updateBody(noteId: String, body: String) {
        dao.updateText(noteId, body, clock.millis())
    }

    suspend fun snoozeReminder(noteId: String, itemId: String?, expectedAt: Long, at: Long): ReminderTarget? {
        return dao.snoozeReminder(noteId, itemId, expectedAt, at, clock.millis()).also { refreshStatusSnapshot() }
    }

    /** Legacy host/test lookup, never used to deliver an alarm or action. */
    suspend fun reminderTarget(noteId: String, itemId: String?): ReminderTarget? =
        dao.reminderTarget(noteId, itemId, null)

    fun observeNotes(): Flow<List<NoteListItem>> =
        dao.observeNotes().map { notes -> notes.map { it.toListItem() } }

    fun observeNote(id: String): Flow<NoteWithItems?> = dao.observeNote(id)

    suspend fun getNote(id: String): NoteWithItems? = dao.getNote(id)

    suspend fun exportSnapshot(): List<NoteWithItems> = dao.exportNotes()

    suspend fun createTextNote(body: String, operationId: String = UUID.randomUUID().toString()): String {
        val now = clock.millis()
        return dao.createTextNote(UUID.randomUUID().toString(), body.trim(), now, now, operationId)
    }

    suspend fun createChecklist(title: String, items: List<String> = emptyList(), operationId: String = UUID.randomUUID().toString()): String {
        val now = clock.millis()
        val id = UUID.randomUUID().toString()
        return dao.createNoteOnce(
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
            operationId,
        ).noteId
    }

    suspend fun appendItems(noteId: String, texts: List<String>, operationId: String = UUID.randomUUID().toString()): List<String> {
        val clean = cleanTexts(texts)
        if (clean.isEmpty()) return emptyList()
        return dao.addChecklistItems(noteId, clean, clock.millis(), operationId)
    }

    suspend fun getWriteOperation(operationId: String): WriteOperationEntity? = dao.findWriteOperation(operationId)

    suspend fun updateText(noteId: String, body: String, expectedRevision: Long): TextSaveResult {
        val changed = dao.updateTextIfUnchanged(noteId, body.trim(), clock.millis(), expectedRevision)
        if (changed == 1) {
            refreshStatusSnapshot()
            return TextSaveResult.Saved
        }
        return if (dao.getNoteEntity(noteId) == null) TextSaveResult.Missing else TextSaveResult.Conflict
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
        dao.deleteItem(itemId, clock.millis())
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

    suspend fun purgeExpired(retentionMillis: Long = 86_400_000L) {
        require(retentionMillis >= 86_400_000L) { "Undo and recovery operations are retained for at least one day" }
        val cutoff = clock.millis() - retentionMillis
        dao.pruneExpired(cutoff, clock.millis() - MAX_WRITE_OPERATION_RETENTION_MILLIS)
        refreshStatusSnapshot()
    }

    suspend fun cancelReminder(target: ReminderTarget) {
        dao.enqueueReminderState(target, null, clock.millis())
    }

    suspend fun reminderOperation(target: ReminderTarget) = dao.reminderOperation(target.key())

    suspend fun reminderOperations() = dao.reminderOperations()

    suspend fun markReminderApplied(operation: ReminderOperationEntity) =
        dao.markReminderApplied(operation.targetKey, operation.revision)

    suspend fun markReminderFailed(operation: ReminderOperationEntity, error: Throwable) =
        dao.markReminderFailed(operation.targetKey, error::class.java.simpleName, operation.revision)

    fun observeReminderError() = dao.observeReminderError()

    suspend fun consumeReminder(
        noteId: String,
        itemId: String?,
        expectedAt: Long,
        markDone: Boolean,
    ): ReminderTarget? = dao.consumeReminder(noteId, itemId, expectedAt, markDone, clock.millis())

    /** A delivered broadcast is valid only for the exact currently persisted due instant. */
    suspend fun isReminderCurrent(noteId: String, itemId: String?, expectedAt: Long): Boolean =
        (if (itemId == null) dao.currentNoteReminder(noteId) else dao.currentItemReminder(noteId, itemId)) == expectedAt

    fun search(query: String): Flow<List<SearchResult>> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            return kotlinx.coroutines.flow.flowOf(emptyList())
        }
        val escaped = escapeLike(trimmed)
        return kotlinx.coroutines.flow.combine(
            dao.searchNoteEntities(escaped, displayTitles.emptyNote, displayTitles.checklist),
            dao.searchItemNoteIds(escaped),
        ) { notes, itemNoteIds ->
            val byId = LinkedHashMap<String, SearchResult>()
            notes.forEach { note ->
                val withItems = NoteWithItems(note, dao.activeItemsForNote(note.id))
                val listItem = withItems.toListItem()
                byId[note.id] = SearchResult(note.id, listItem.title, listItem.snippet)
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
        val items = dao.reminderItemsWithActiveParents().filter { !it.checked }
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
        val items = dao.reminderItemsWithActiveParents().filter { !it.checked }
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

    private companion object {
        const val MAX_WRITE_OPERATION_RETENTION_MILLIS = 30L * 86_400_000L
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
