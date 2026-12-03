package com.crowleysimon.notes.data

import java.time.Clock
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONArray
import org.json.JSONObject

@Singleton
class ExportSerializer @Inject constructor(
    private val repository: NotesRepository,
    private val clock: Clock,
) {
    suspend fun toJson(): String {
        val notes = repository.exportSnapshot()
        val notesArray = JSONArray()
        val itemsArray = JSONArray()

        notes.forEach { noteWithItems ->
            val note = noteWithItems.note
            notesArray.put(
                JSONObject()
                    .put("id", note.id)
                    .put("kind", note.kind.name)
                    .put("body", note.body)
                    .put("pinned", note.pinned)
                    .put("reminderAt", note.reminderAt ?: JSONObject.NULL)
                    .put("createdAt", note.createdAt)
                    .put("updatedAt", note.updatedAt),
            )
            noteWithItems.activeItems.forEach { item ->
                itemsArray.put(
                    JSONObject()
                        .put("id", item.id)
                        .put("noteId", item.noteId)
                        .put("text", item.text)
                        .put("checked", item.checked)
                        .put("position", item.position)
                        .put("reminderAt", item.reminderAt ?: JSONObject.NULL)
                        .put("createdAt", item.createdAt)
                        .put("updatedAt", item.updatedAt),
                )
            }
        }

        return JSONObject()
            .put("version", 1)
            .put("exportedAt", clock.millis())
            .put("notes", notesArray)
            .put("items", itemsArray)
            .toString(2)
    }

    suspend fun toMarkdown(): String {
        val builder = StringBuilder()
        repository.exportSnapshot().forEach { noteWithItems ->
            val note = noteWithItems.note
            when (note.kind) {
                NoteKind.TEXT -> builder.append(note.body).append('\n')
                NoteKind.CHECKLIST -> {
                    if (note.body.isNotBlank()) {
                        builder.append("# ").append(note.body).append('\n')
                    }
                    noteWithItems.activeItems.forEach { item ->
                        builder.append(if (item.checked) "- [x] " else "- [ ] ")
                        builder.append(item.text).append('\n')
                        appendTimestamp(builder, "  Created", item.createdAt)
                        appendTimestamp(builder, "  Updated", item.updatedAt)
                        item.reminderAt?.let { at -> appendTimestamp(builder, "  Reminder", at) }
                    }
                }
            }
            appendTimestamp(builder, "Created", note.createdAt)
            appendTimestamp(builder, "Updated", note.updatedAt)
            note.reminderAt?.let { at -> appendTimestamp(builder, "Reminder", at) }
            builder.append('\n')
        }
        return builder.toString()
    }

    private fun appendTimestamp(builder: StringBuilder, label: String, at: Long) {
        builder.append(label).append(": ").append(formatTime(at)).append('\n')
    }

    private fun formatTime(at: Long): String =
        Instant.ofEpochMilli(at).atZone(clock.zone).format(TIMESTAMP_FORMATTER)

    private companion object {
        val TIMESTAMP_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm", Locale.ENGLISH)
    }
}
