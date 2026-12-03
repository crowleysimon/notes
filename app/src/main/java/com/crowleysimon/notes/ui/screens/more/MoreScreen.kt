package com.crowleysimon.notes.ui.screens.more

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.crowleysimon.notes.R
import com.crowleysimon.notes.data.NoteKind
import com.crowleysimon.family.ui.components.ConfirmDialog
import com.crowleysimon.family.ui.components.DpadList
import com.crowleysimon.family.ui.components.FocusableRow
import com.crowleysimon.family.ui.components.HintBar
import com.crowleysimon.family.ui.components.ScreenHeader
import com.crowleysimon.family.ui.input.numberedSemantics
import com.crowleysimon.family.ui.input.shortcutNumberFor
import com.crowleysimon.notes.ui.nav.MoreContext
import com.crowleysimon.notes.ui.nav.Screen
import com.crowleysimon.notes.ui.nav.saveKey

private data class MoreItem(
    val label: String,
    val danger: Boolean = false,
    val action: () -> Unit,
)

@Composable
fun MoreScreen(
    context: MoreContext,
    onClose: () -> Unit,
    onDeleted: () -> Unit,
    onOpenRemind: (String, String?) -> Unit,
    onOpenEdit: (String, String?) -> Unit,
    onOpenNote: (String) -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: MoreViewModel = hiltViewModel(),
) {
    val noteContext = context as? MoreContext.NoteContext
    var pendingDelete: MoreDelete? by remember { mutableStateOf(null) }
    val listFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current

    // The dialog is a separate window, so the background composition keeps its
    // focus state (and therefore its gold row ring) unless it is cleared here.
    // Restore the list when the dialog closes so the keypad still drives More.
    LaunchedEffect(pendingDelete) {
        if (pendingDelete == null) {
            listFocus.requestFocus()
        } else {
            focusManager.clearFocus(force = true)
        }
    }

    val items: List<MoreItem> = when (context) {
        MoreContext.ListContext -> listOf(
            MoreItem(stringResource(R.string.more_new_text_note)) {
                viewModel.createTextNote { id ->
                    onClose()
                    onOpenEdit(id, null)
                }
            },
            MoreItem(stringResource(R.string.more_new_checklist)) {
                viewModel.createChecklist { id ->
                    onClose()
                    onOpenNote(id)
                }
            },
            MoreItem(stringResource(R.string.title_settings)) {
                onClose()
                onOpenSettings()
            },
        )

        is MoreContext.NoteContext -> {
            val noteFlow = remember(context.noteId) { viewModel.observeNote(context.noteId) }
            val note by noteFlow.collectAsStateWithLifecycle(initialValue = null)
            buildList {
                add(
                    MoreItem(stringResource(R.string.title_remind)) {
                        onClose()
                        onOpenRemind(context.noteId, context.itemId)
                    },
                )
                val focusedItemId = context.itemId
                if (focusedItemId != null) {
                    add(
                        MoreItem(stringResource(R.string.more_edit_item)) {
                            onClose()
                            onOpenEdit(context.noteId, focusedItemId)
                        },
                    )
                    add(
                        MoreItem(stringResource(R.string.more_delete_item), danger = true) {
                            pendingDelete = MoreDelete.Item(focusedItemId)
                        },
                    )
                }
                add(
                    MoreItem(
                        stringResource(
                            if (note?.note?.pinned == true) R.string.more_unpin else R.string.more_pin,
                        ),
                    ) {
                        viewModel.togglePin(context.noteId)
                        onClose()
                    },
                )
                if (note?.note?.kind == NoteKind.TEXT) {
                    add(
                        MoreItem(stringResource(R.string.more_turn_into_checklist)) {
                            viewModel.convertToChecklist(context.noteId)
                            onClose()
                        },
                    )
                }
                add(
                    MoreItem(
                        stringResource(
                            if (note?.note?.kind == NoteKind.CHECKLIST) {
                                R.string.more_edit_title
                            } else {
                                R.string.more_edit_note
                            },
                        ),
                    ) {
                        onClose()
                        onOpenEdit(context.noteId, null)
                    },
                )
                add(
                    MoreItem(
                        label = stringResource(R.string.more_delete_note),
                        danger = true,
                    ) {
                        pendingDelete = MoreDelete.Note
                    },
                )
            }
        }
    }

    val indexedItems = items.withIndex().toList()

    var selected by rememberSaveable(Screen.More(context).saveKey()) { mutableIntStateOf(0) }

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(title = stringResource(R.string.title_more))
        DpadList(
            items = indexedItems,
            keyOf = { (_, item) -> item.label },
            selectedIndex = selected,
            onSelectedIndexChange = {
                selected = it
            },
            onConfirm = { (_, item) -> item.action() },
            modifier = Modifier
                .weight(1f)
                .focusProperties { canFocus = pendingDelete == null },
            focusRequester = listFocus,
            numberedItems = indexedItems.size.coerceAtMost(9),
        ) { (index, item), focused ->
            FocusableRow(
                focused = focused && pendingDelete == null,
                onClick = if (pendingDelete == null) item.action else null,
                shortcutNumber = shortcutNumberFor(index),
                hideShortcutSemantics = true,
            ) {
                Text(
                    text = item.label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (item.danger) {
                        MaterialTheme.colorScheme.error
                    } else {
                        androidx.compose.ui.graphics.Color.Unspecified
                    },
                    modifier = Modifier.numberedSemantics(index, item.label),
                )
            }
        }
        val pending = pendingDelete
        if (pending != null && noteContext != null) {
            when (pending) {
                MoreDelete.Note -> ConfirmDialog(
                    title = stringResource(R.string.delete_note_title),
                    message = stringResource(R.string.delete_note_message),
                    confirmLabel = stringResource(R.string.common_delete),
                    cancelLabel = stringResource(R.string.common_cancel),
                    onConfirm = {
                        pendingDelete = null
                        viewModel.deleteNote(noteContext.noteId)
                        onDeleted()
                    },
                    onDismiss = { pendingDelete = null },
                )

                is MoreDelete.Item -> ConfirmDialog(
                    title = stringResource(R.string.delete_item_title),
                    message = stringResource(R.string.delete_item_message),
                    confirmLabel = stringResource(R.string.common_delete),
                    cancelLabel = stringResource(R.string.common_cancel),
                    onConfirm = {
                        pendingDelete = null
                        viewModel.deleteItem(noteContext.noteId, pending.itemId)
                        onClose()
                    },
                    onDismiss = { pendingDelete = null },
                )
            }
        }
        HintBar(hints = emptyList())
    }
}

private sealed interface MoreDelete {
    data object Note : MoreDelete
    data class Item(val itemId: String) : MoreDelete
}
