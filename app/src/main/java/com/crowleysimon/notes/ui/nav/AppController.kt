package com.crowleysimon.notes.ui.nav

enum class HardwareKey { Call, Star, Pound }

class AppController(private val navigator: Navigator) {
    var hardwareShortcutsEnabled: Boolean = true
    private var keyOverrideOwner: Any? = null
    private var keyOverride: ((HardwareKey) -> Boolean)? = null

    fun setKeyOverride(owner: Any, handler: (HardwareKey) -> Boolean) {
        keyOverrideOwner = owner
        keyOverride = handler
    }

    fun clearKeyOverride(owner: Any) {
        if (keyOverrideOwner === owner) {
            keyOverrideOwner = null
            keyOverride = null
        }
    }

    fun handleKey(key: HardwareKey) {
        if (!hardwareShortcutsEnabled) return
        if (keyOverride?.invoke(key) == true) return

        when (val screen = navigator.current) {
            Screen.List -> when (key) {
                HardwareKey.Call -> navigator.push(Screen.Dictate(null))
                HardwareKey.Star -> navigator.push(Screen.More(MoreContext.ListContext))
                HardwareKey.Pound -> navigator.push(Screen.Find)
            }

            is Screen.Note -> when (key) {
                HardwareKey.Call -> navigator.push(Screen.Edit(screen.noteId))
                HardwareKey.Star -> navigator.push(
                    Screen.More(MoreContext.NoteContext(screen.noteId, null)),
                )
                HardwareKey.Pound -> navigator.push(Screen.Find)
            }

            else -> Unit
        }
    }
}
