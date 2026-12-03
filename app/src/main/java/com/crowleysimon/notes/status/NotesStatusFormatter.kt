package com.crowleysimon.notes.status

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale

/** An active (upcoming or overdue/unacknowledged) reminder candidate. */
data class ActiveReminder(
    val title: String,
    val dueEpochMs: Long,
)

/** Glanceable status row exposed via [NotesStatusProvider]. */
data class NotesStatusSnapshot(
    val text: String,
    val dueEpochMs: Long,
    val title: String,
)

/**
 * Pure formatter deriving the Launcher glanceable status summary from Notes'
 * active reminders. Picks the earliest active reminder (overdue/unacknowledged
 * or next upcoming) and formats concise text for a 480x640 launcher strip.
 */
object NotesStatusFormatter {
    const val MAX_TITLE_CHARS = 20
    private const val FALLBACK_TITLE = "Reminder"

    fun format(
        reminders: List<ActiveReminder>,
        nowEpochMs: Long,
        zone: ZoneId,
        locale: Locale = Locale.getDefault(),
    ): NotesStatusSnapshot? {
        val next = reminders.minByOrNull { it.dueEpochMs } ?: return null
        val cleanTitle = sanitizeTitle(next.title)
        val shortTitle = truncateTitle(cleanTitle, MAX_TITLE_CHARS)

        val nowZdt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowEpochMs), zone)
        val dueZdt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(next.dueEpochMs), zone)
        val timeText = "%02d:%02d".format(Locale.US, dueZdt.hour, dueZdt.minute)
        val formattedText = if (dueZdt.toLocalDate() == nowZdt.toLocalDate()) {
            "$shortTitle $timeText"
        } else {
            val dayText = dueZdt.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
            "$shortTitle $dayText $timeText"
        }
        return NotesStatusSnapshot(
            text = formattedText,
            dueEpochMs = next.dueEpochMs,
            title = cleanTitle,
        )
    }

    internal fun sanitizeTitle(raw: String): String {
        val firstLine = raw.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            ?: return FALLBACK_TITLE
        return firstLine.replace(WHITESPACE_REGEX, " ")
    }

    internal fun truncateTitle(title: String, maxChars: Int): String {
        if (title.length <= maxChars) return title
        if (maxChars <= 1) return "…"
        val prefix = title.substring(0, maxChars - 1).trimEnd()
        return if (prefix.isEmpty()) "…" else "$prefix…"
    }

    private val WHITESPACE_REGEX = Regex("\\s+")
}
