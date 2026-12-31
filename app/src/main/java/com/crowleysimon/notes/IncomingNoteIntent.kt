package com.crowleysimon.notes

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Locale

/**
 * Parsed payload from an incoming cross-app [Intent.ACTION_SEND] or
 * [Intent.ACTION_VIEW] intent, ready to seed a new note in the editor.
 */
data class IncomingNoteDraft(
    val title: String?,
    val body: String,
) {
    /**
     * Formats the draft into Notes' single-body text note format, where the
     * first line serves as the note title in the list. Avoids duplicating the
     * title when the body already opens with it (or a Markdown `# ` heading
     * matching it).
     */
    fun toNoteBody(): String {
        val cleanTitle = title?.trim().orEmpty()
        val cleanBody = body.trim()
        return when {
            cleanTitle.isEmpty() -> cleanBody
            cleanBody.isEmpty() -> cleanTitle
            firstLineMatchesTitle(cleanTitle, cleanBody) -> cleanBody
            else -> "$cleanTitle\n$cleanBody"
        }
    }

    private fun firstLineMatchesTitle(cleanTitle: String, cleanBody: String): Boolean {
        val firstLine = cleanBody.lineSequence().firstOrNull()?.trim().orEmpty()
        if (firstLine.equals(cleanTitle, ignoreCase = true)) return true
        val headingText = firstLine.removePrefix("# ").trim()
        return firstLine.startsWith("# ") && headingText.equals(cleanTitle, ignoreCase = true)
    }
}

data class ImportTooLargeException(val maxBytes: Int) : Exception()

object IncomingNoteIntent {
    /** Cap external file reads so oversized files cannot OOM a small handset. */
    const val MAX_VIEW_BYTES: Int = 128 * 1024

    private val SUPPORTED_MIME_TYPES = setOf(
        "text/plain",
        "text/markdown",
        "text/x-markdown",
    )

    fun isSupportedAction(intent: Intent?): Boolean =
        intent?.action == Intent.ACTION_SEND || intent?.action == Intent.ACTION_VIEW

    fun parse(contentResolver: ContentResolver, intent: Intent?): IncomingNoteDraft? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_SEND -> fromSend(
                mimeType = intent.type,
                subject = intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString(),
                text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(),
            )
            Intent.ACTION_VIEW -> fromView(
                contentResolver = contentResolver,
                uri = intent.data,
                mimeType = intent.type,
            )
            else -> null
        }
    }

    fun fromSend(mimeType: String?, subject: String?, text: String?): IncomingNoteDraft? {
        if (!isSupportedMimeType(mimeType)) return null
        val cleanSubject = subject?.trim()?.takeIf { it.isNotEmpty() }
        val cleanText = text?.trim().orEmpty()
        if (cleanSubject == null && cleanText.isEmpty()) return null
        return IncomingNoteDraft(title = cleanSubject, body = cleanText)
    }

    fun fromView(
        contentResolver: ContentResolver,
        uri: Uri?,
        mimeType: String?,
        maxBytes: Int = MAX_VIEW_BYTES,
    ): IncomingNoteDraft? {
        if (uri == null) return null
        val effectiveMime = mimeType ?: safeGetType(contentResolver, uri)
        if (!isSupportedMimeType(effectiveMime)) return null
        val rawContent = readUriText(contentResolver, uri, maxBytes) ?: return null
        val content = rawContent.trim()
        if (content.isEmpty()) return null
        val title = extractMarkdownHeading(content) ?: resolveDisplayName(contentResolver, uri)
        return IncomingNoteDraft(title = title, body = content)
    }

    internal fun isSupportedMimeType(mimeType: String?): Boolean {
        if (mimeType == null) return true
        val normalized = mimeType.substringBefore(';').trim().lowercase(Locale.ROOT)
        return normalized in SUPPORTED_MIME_TYPES
    }

    internal fun extractMarkdownHeading(content: String): String? {
        val firstNonBlank = content.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            ?: return null
        if (!firstNonBlank.startsWith("# ")) return null
        return firstNonBlank.removePrefix("# ").trim().takeIf { it.isNotEmpty() }
    }

    internal fun stripTextExtension(fileName: String): String? {
        val trimmed = fileName.trim()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase(Locale.ROOT)
        val stripped = when {
            lower.endsWith(".markdown") -> trimmed.dropLast(".markdown".length)
            lower.endsWith(".md") -> trimmed.dropLast(".md".length)
            lower.endsWith(".txt") -> trimmed.dropLast(".txt".length)
            else -> trimmed
        }.trim()
        return stripped.takeIf { it.isNotEmpty() }
    }

    internal fun readBoundedUtf8(input: InputStream, maxBytes: Int = MAX_VIEW_BYTES): String {
        require(maxBytes >= 0) { "maxBytes must be nonnegative" }
        if (maxBytes == 0 && input.read() != -1) throw ImportTooLargeException(maxBytes)
        val buffer = ByteArray(maxOf(1, minOf(8 * 1024, maxBytes)))
        val out = ByteArrayOutputStream()
        var remaining = maxBytes
        while (remaining > 0) {
            val toRead = minOf(buffer.size, remaining)
            val read = input.read(buffer, 0, toRead)
            if (read <= 0) break
            out.write(buffer, 0, read)
            remaining -= read
        }
        // A complete file is the only acceptable payload: never interpret a partial code point/prefix.
        if (input.read() != -1) throw ImportTooLargeException(maxBytes)
        return String(out.toByteArray(), Charsets.UTF_8)
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
    }

    private fun safeGetType(contentResolver: ContentResolver, uri: Uri): String? =
        try {
            contentResolver.getType(uri)
        } catch (_: Exception) {
            null
        }

    private fun readUriText(contentResolver: ContentResolver, uri: Uri, maxBytes: Int): String? =
        try {
            contentResolver.openInputStream(uri)?.use { stream ->
                readBoundedUtf8(stream, maxBytes)
            }
        } catch (tooLarge: ImportTooLargeException) {
            throw tooLarge
        } catch (_: Exception) {
            null
        }

    private fun resolveDisplayName(contentResolver: ContentResolver, uri: Uri): String? {
        val queried = try {
            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) cursor.getString(index) else null
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
        val raw = queried?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: return null
        return stripTextExtension(raw)
    }
}
