package com.crowleysimon.notes.ui.nav

sealed interface Screen {
    data object List : Screen
    data class Note(val noteId: String) : Screen
    data class Dictate(val appendToNoteId: String?) : Screen
    data class Edit(val noteId: String, val itemId: String? = null) : Screen
    data class AddItem(val noteId: String) : Screen
    data object Find : Screen
    data class More(val context: MoreContext) : Screen
    data class Remind(val noteId: String, val itemId: String?) : Screen
    data object Settings : Screen
    data object Licences : Screen
    data class LicenceText(val licenceId: String) : Screen
}

sealed interface MoreContext {
    data object ListContext : MoreContext
    data class NoteContext(val noteId: String, val itemId: String?) : MoreContext
}

/**
 * Stable key for per-entry saveable state (focus/selection memory). Two visits to
 * the same screen instance (same type and arguments) share state; see guidelines §1.
 */
fun Screen.saveKey(): String = when (this) {
    Screen.List -> "list"
    is Screen.Note -> "note:$noteId"
    is Screen.Dictate -> "dictate:${appendToNoteId ?: "new"}"
    is Screen.Edit -> "edit:$noteId:${itemId ?: "note"}"
    is Screen.AddItem -> "add-item:$noteId"
    Screen.Find -> "find"
    is Screen.More -> when (val moreContext = context) {
        MoreContext.ListContext -> "more:list"
        is MoreContext.NoteContext -> "more:note:${moreContext.noteId}:${moreContext.itemId ?: ""}"
    }
    is Screen.Remind -> "remind:$noteId:${itemId ?: ""}"
    Screen.Settings -> "settings"
    Screen.Licences -> "licences"
    is Screen.LicenceText -> "licence-text:$licenceId"
}

/**
 * Resolves a [saveKey] back to its screen; null when [key] names no screen.
 * The inverse of [saveKey] for [NavigatorSaver]: note and item ids are UUIDs,
 * so a ':' cannot occur inside an argument, and the null-argument sentinels
 * ("note" for a missing edit item, "" for a missing context/reminder item)
 * cannot collide with a real id.
 */
fun screenForKey(key: String): Screen? = when {
    key == "list" -> Screen.List
    key == "find" -> Screen.Find
    key == "settings" -> Screen.Settings
    key == "licences" -> Screen.Licences
    key == "more:list" -> Screen.More(MoreContext.ListContext)
    key.startsWith("more:note:") -> {
        val rest = key.removePrefix("more:note:")
        val noteId = rest.substringBefore(':')
        val itemId = rest.substringAfter(':', missingDelimiterValue = "")
            .takeUnless(String::isEmpty)
        noteId.takeUnless(String::isEmpty)
            ?.let { Screen.More(MoreContext.NoteContext(it, itemId)) }
    }
    key.startsWith("note:") ->
        key.removePrefix("note:").takeUnless(String::isEmpty)?.let(Screen::Note)
    key.startsWith("dictate:") ->
        Screen.Dictate(key.removePrefix("dictate:").takeUnless { it == "new" })
    key.startsWith("edit:") -> {
        val rest = key.removePrefix("edit:")
        val noteId = rest.substringBefore(':')
        val itemId = rest.substringAfter(':', missingDelimiterValue = "")
            .takeUnless { it.isEmpty() || it == "note" }
        noteId.takeUnless(String::isEmpty)?.let { Screen.Edit(it, itemId) }
    }
    key.startsWith("add-item:") ->
        key.removePrefix("add-item:").takeUnless(String::isEmpty)?.let(Screen::AddItem)
    key.startsWith("remind:") -> {
        val rest = key.removePrefix("remind:")
        val noteId = rest.substringBefore(':')
        val itemId = rest.substringAfter(':', missingDelimiterValue = "")
            .takeUnless(String::isEmpty)
        noteId.takeUnless(String::isEmpty)?.let { Screen.Remind(it, itemId) }
    }
    key.startsWith("licence-text:") ->
        key.removePrefix("licence-text:").takeUnless(String::isEmpty)?.let(Screen::LicenceText)
    else -> null
}
