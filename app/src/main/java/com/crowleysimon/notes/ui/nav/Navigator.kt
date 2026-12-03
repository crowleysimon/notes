package com.crowleysimon.notes.ui.nav

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.snapshots.SnapshotStateList

class Navigator(initialStack: List<Screen> = listOf(Screen.List)) {
    private val stack: SnapshotStateList<Screen> = mutableStateListOf<Screen>().apply {
        addAll(initialStack.ifEmpty { listOf(Screen.List) })
    }

    val current: Screen get() = stack.last()
    val canGoBack: Boolean get() = stack.size > 1

    fun push(screen: Screen) {
        if (stack.last() == screen) return
        stack.add(screen)
    }

    fun pop(): Boolean {
        if (stack.size <= 1) return false
        stack.removeAt(stack.lastIndex)
        return true
    }

    fun replaceTop(screen: Screen) {
        stack[stack.lastIndex] = screen
    }

    fun popToRoot() {
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    /** The stack as its members' [Screen.saveKey]s, oldest first; [NavigatorSaver] round-trips it. */
    fun saveKeys(): List<String> = stack.map { it.saveKey() }
}

/**
 * Family §2: the stack survives process death. Each [Screen] is saved as its
 * stable [Screen.saveKey] and rebuilt through [screenForKey], so a user whose
 * process is killed comes back to the screen they were on — not a reset root.
 * The same keys [com.crowleysimon.notes.ui.NotesRoot] uses to scope per-screen
 * saveable state, which is what lets an unsaved editor draft restore too.
 */
val NavigatorSaver: Saver<Navigator, List<String>> = Saver(
    save = { it.saveKeys() },
    restore = { keys -> Navigator(keys.mapNotNull(::screenForKey)) },
)
