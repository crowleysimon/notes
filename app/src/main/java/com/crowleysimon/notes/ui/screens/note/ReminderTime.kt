package com.crowleysimon.notes.ui.screens.note

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val ReminderTimeFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm", Locale.ENGLISH)

internal fun formatReminderTime(atMillis: Long, zone: ZoneId): String =
    Instant.ofEpochMilli(atMillis).atZone(zone).format(ReminderTimeFormatter)
