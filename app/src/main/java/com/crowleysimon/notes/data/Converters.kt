package com.crowleysimon.notes.data

import androidx.room.TypeConverter

class Converters {
    @TypeConverter
    fun fromNoteKind(kind: NoteKind): String = kind.name

    @TypeConverter
    fun toNoteKind(value: String): NoteKind = NoteKind.valueOf(value)
}
