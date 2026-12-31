package com.crowleysimon.notes.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import com.crowleysimon.family.ui.theme.FamilyMotion
import com.crowleysimon.notes.ui.nav.AppController
import com.crowleysimon.notes.ui.nav.MoreContext
import com.crowleysimon.notes.ui.nav.Navigator
import com.crowleysimon.notes.ui.nav.Screen
import com.crowleysimon.notes.ui.nav.saveKey
import com.crowleysimon.notes.ui.screens.dictate.DictateScreen
import com.crowleysimon.notes.ui.screens.edit.EditScreen
import com.crowleysimon.notes.ui.screens.find.FindScreen
import com.crowleysimon.notes.ui.screens.licences.LicenceTextScreen
import com.crowleysimon.notes.ui.screens.licences.LicencesScreen
import com.crowleysimon.notes.ui.screens.list.ListScreen
import com.crowleysimon.notes.ui.screens.more.MoreScreen
import com.crowleysimon.notes.ui.screens.note.NoteScreen
import com.crowleysimon.notes.ui.screens.remind.RemindScreen
import com.crowleysimon.notes.ui.screens.settings.SettingsScreen

@Composable
fun NotesRoot(navigator: Navigator, controller: AppController) {
    BackHandler(enabled = navigator.canGoBack) { navigator.pop() }

    val spatial = FamilyMotion.fastSpec<IntOffset>()
    val effects = FamilyMotion.fastSpec<Float>()
    // Per-screen saveable state (focus/selection memory). The holder is keyed by
    // Screen.saveKey(), so a screen's rememberSaveable selection survives leaving
    // composition and is restored when the screen is revisited. Without it every
    // revisit silently landed on row 0 (fixed 2026-10-02; FocusMemoryFlowTest).
    val stateHolder = rememberSaveableStateHolder()
    // Edge-to-edge is enabled in MainActivity; pad the content once at the root
    // so screens stay inside the status bar, side cutouts and the top of the
    // screen. The bottom (navigation bar) inset is left to the HintBar, whose
    // background owns it so its colour runs all the way down to the bottom of
    // the screen; the Surface stays full-bleed so the bars show the theme
    // background.
    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                ),
            ),
    ) {
        AnimatedContent(
            targetState = navigator.current,
            transitionSpec = {
                (slideInHorizontally(animationSpec = spatial) { it / 6 } +
                    fadeIn(animationSpec = effects))
                    .togetherWith(
                        slideOutHorizontally(animationSpec = spatial) { -it / 6 } +
                            fadeOut(animationSpec = effects),
                    )
            },
            label = "screen",
        ) { screen ->
            stateHolder.SaveableStateProvider(screen.saveKey()) {
                when (screen) {
                    Screen.List -> ListScreen(
                        controller = controller,
                        onOpenNote = { navigator.push(Screen.Note(it)) },
                    )

                    is Screen.Note -> NoteScreen(
                        noteId = screen.noteId,
                        controller = controller,
                        onOpenEdit = { navigator.push(Screen.Edit(screen.noteId)) },
                        onDictateItem = { navigator.push(Screen.Dictate(screen.noteId)) },
                        onMore = { itemId ->
                            navigator.push(Screen.More(MoreContext.NoteContext(screen.noteId, itemId)))
                        },
                        onFind = { navigator.push(Screen.Find) },
                        onBack = { navigator.pop() },
                    )

                    is Screen.Dictate -> DictateScreen(
                        appendToNoteId = screen.appendToNoteId,
                        onDone = { navigator.pop() },
                        onOpenEdit = { noteId -> navigator.replaceTop(Screen.Edit(noteId)) },
                        onOpenAddItem = { noteId -> navigator.replaceTop(Screen.AddItem(noteId)) },
                        onBack = { navigator.pop() },
                    )

                    is Screen.Edit -> EditScreen(
                        noteId = screen.noteId,
                        itemId = screen.itemId,
                        controller = controller,
                        onClose = { navigator.pop() },
                    )

                    is Screen.AddItem -> EditScreen(
                        noteId = screen.noteId,
                        itemId = null,
                        controller = controller,
                        onClose = { navigator.pop() },
                        newItem = true,
                    )

                    Screen.Find -> FindScreen(
                        controller = controller,
                        onOpenNote = { noteId ->
                            navigator.pop()
                            navigator.push(Screen.Note(noteId))
                        },
                        onClose = { navigator.pop() },
                    )

                    is Screen.More -> MoreScreen(
                        context = screen.context,
                        onClose = { navigator.pop() },
                        onDeleted = {
                            navigator.pop()
                            navigator.pop()
                        },
                        onOpenRemind = { noteId, itemId -> navigator.push(Screen.Remind(noteId, itemId)) },
                        onOpenEdit = { noteId, itemId -> navigator.push(Screen.Edit(noteId, itemId)) },
                        onOpenNote = { noteId -> navigator.push(Screen.Note(noteId)) },
                        onOpenSettings = { navigator.push(Screen.Settings) },
                    )

                    is Screen.Remind -> RemindScreen(
                        noteId = screen.noteId,
                        itemId = screen.itemId,
                        onClose = { navigator.pop() },
                    )

                    Screen.Settings -> SettingsScreen(
                        onOpenLicences = { navigator.push(Screen.Licences) },
                    )

                    Screen.Licences -> LicencesScreen(
                        onOpenLicence = { kind -> navigator.push(Screen.LicenceText(kind.id)) },
                    )

                    is Screen.LicenceText -> LicenceTextScreen(
                        licenceId = screen.licenceId,
                    )

                    else -> Unit
                }
            }
        }
    }
}
