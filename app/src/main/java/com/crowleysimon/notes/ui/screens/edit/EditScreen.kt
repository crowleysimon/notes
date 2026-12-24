package com.crowleysimon.notes.ui.screens.edit

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.crowleysimon.notes.R
import com.crowleysimon.family.ui.components.DpadList
import com.crowleysimon.family.ui.components.FocusableRow
import com.crowleysimon.family.ui.components.Hint
import com.crowleysimon.family.ui.components.HintBar
import com.crowleysimon.family.ui.components.ScreenHeader
import com.crowleysimon.family.ui.input.isInitialPress
import com.crowleysimon.family.ui.input.literalDigit
import com.crowleysimon.notes.data.NoteWithItems
import com.crowleysimon.notes.data.TextSaveResult
import com.crowleysimon.notes.ui.nav.AppController
import kotlinx.coroutines.flow.map

/**
 * The observed note plus whether Room has emitted at all. A null [note]
 * before the first emission means "still loading", not "deleted": the field
 * is empty then and Save must not rewrite or delete the stored note.
 */
private data class ObservedNote(val loaded: Boolean, val note: NoteWithItems?)

/** Saves the draft's text and caret together, so a restored edit resumes where it left off. */
private val EditDraftSaver: Saver<TextFieldValue, List<Any>> = Saver(
    save = { draft ->
        listOf(draft.text, draft.selection.start, draft.selection.end)
    },
    restore = { saved ->
        TextFieldValue(
            text = saved[0] as String,
            selection = TextRange(saved[1] as Int, saved[2] as Int),
        )
    },
)

@Composable
fun EditScreen(
    noteId: String,
    itemId: String?,
    controller: AppController,
    onClose: () -> Unit,
    newItem: Boolean = false,
    viewModel: EditViewModel = hiltViewModel(),
) {
    val noteFlow = remember(noteId) {
        viewModel.observeNote(noteId).map { ObservedNote(loaded = true, note = it) }
    }
    val observed by noteFlow.collectAsStateWithLifecycle(
        initialValue = ObservedNote(loaded = false, note = null),
    )
    val note = observed.note
    // The draft survives recreation and process death (family §2), so a user
    // killed mid-edit returns to their text and caret, not a reset editor
    // showing the stored body. It is scoped per (noteId, itemId): a fresh
    // editor starts unedited so `stored` seeds the field.
    var draft by rememberSaveable(noteId, itemId, newItem, stateSaver = EditDraftSaver) {
        mutableStateOf(TextFieldValue())
    }
    var edited by rememberSaveable(noteId, itemId, newItem) { mutableStateOf(false) }
    var saving by remember(noteId, itemId, newItem) { mutableStateOf(false) }
    var saveConflict by rememberSaveable(noteId, itemId, newItem) { mutableStateOf(false) }
    var baseRevision by rememberSaveable(noteId) { mutableStateOf(-1L) }
    // Set only when a save reports failure (its note/item no longer exists):
    // the editor then stays open with its draft intact and shows the error
    // row below, instead of popping as if the typed text had been saved.
    var saveFailed by remember(noteId, itemId, newItem) { mutableStateOf(false) }
    val stored = when {
        itemId != null -> note?.activeItems?.firstOrNull { it.id == itemId }?.text
        newItem -> null
        else -> note?.note?.body
    }
    val value = if (edited) {
        draft
    } else {
        // An existing note opens with the caret after its body, so the next
        // typed key continues it instead of splicing in at offset 0.
        val text = stored.orEmpty()
        TextFieldValue(text, selection = TextRange(text.length))
    }
    val focusRequester = remember { FocusRequester() }
    val saveFocusRequester = remember { FocusRequester() }
    // Which half of the hint bar contract is showing. The screen opens with
    // the field focused, so the first frame already documents the field's own
    // keys rather than the Save row's.
    var fieldFocused by remember { mutableStateOf(true) }
    val placeholder = stringResource(
        if (itemId != null || newItem) {
            R.string.edit_placeholder_item
        } else {
            R.string.edit_placeholder_note
        },
    )

    DisposableEffect(Unit) {
        controller.hardwareShortcutsEnabled = false
        onDispose { controller.hardwareShortcutsEnabled = true }
    }

    val save = {
        if (saving) {
            Unit
        } else if (newItem) {
            saving = true
            viewModel.addItem(noteId, value.text, viewModel.operationId(noteId, "item")) { result ->
                saving = false
                if (result == TextSaveResult.Saved) onClose() else saveFailed = true
            }
        } else if (!observed.loaded) {
            onClose()
        } else {
            saving = true
            saveFailed = false
            saveConflict = false
            viewModel.save(
                noteId = noteId,
                itemId = itemId,
                body = value.text,
                expectedRevision = if (itemId == null) baseRevision.takeIf { it >= 0 } else null,
                attemptId = viewModel.operationId(noteId, itemId ?: "note"),
            ) { result ->
                saving = false
                if (result == TextSaveResult.Saved) {
                    onClose()
                } else {
                    saveFailed = true
                    saveConflict = result == TextSaveResult.Conflict
                }
            }
        }
    }

    // Once a failure has been shown, Back is the explicit discard: the user
    // has seen why the text was not saved, so leaving then is not silent.
    BackHandler {
        if (saving) {
            Unit
        } else if (saveFailed) {
            onClose()
        } else {
            save()
        }
    }

    // The Back hint's tap has to do the erasing itself: the TT9 IME swallows
    // the real Back key while text is present, so the tappable hint is the
    // only Back a touch user gets here (family §1 — an inert hint is a
    // silent contract violation).
    val eraseLast = {
        val text = value.text
        if (text.isNotEmpty()) {
            draft = value.copy(text = text.dropLast(1), selection = TextRange(text.length - 1))
            edited = true
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(
            title = if (itemId != null || newItem) {
                stringResource(R.string.title_edit_item)
            } else {
                stringResource(R.string.title_edit)
            },
        )
        // The field sits directly under the header, the save row directly
        // under it — the shape Podcasts' AddUrl screen uses, so the key the
        // bar names ("Down") actually moves you down the screen.
        //
        // The editor shares the FocusableRow focus ring with the rest of the
        // app: an empty note used to be a blank page with the caret as its
        // only clue where to type. The placeholder lives inside the field's
        // decorationBox so typed text replaces it rather than running into a
        // sibling label (guidelines §1, Text entry).
        FocusableRow(
            focused = fieldFocused,
            modifier = Modifier
                .weight(1f)
                .testTag("edit-field-container"),
        ) {
            BasicTextField(
                value = value,
                onValueChange = {
                    draft = it
                    edited = true
                },
                // While the IME owns OK it dispatches an editor action rather
                // than a raw KeyEvent, so the same save must hang off Done/Go/
                // Search as off the raw OK below (guidelines §1, Text entry).
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = { save() },
                    onGo = { save() },
                    onSearch = { save() },
                ),
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                readOnly = saving,
                cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                decorationBox = { innerTextField ->
                    Box {
                        if (value.text.isEmpty()) {
                            Text(
                                text = placeholder,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        innerTextField()
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .onFocusChanged { fieldFocused = it.isFocused }
                    .onPreviewKeyEvent { event ->
                        val digit = event.key.literalDigit()
                        if (event.type != KeyEventType.KeyDown) {
                            false
                        } else if (digit != null) {
                            // The T9 IME remaps keypad digits to letters before
                            // the field sees them, so a note like "2026" would
                            // arrive as words. Type the literal digit at the
                            // caret and consume the key; a held digit consumes
                            // without appending.
                            if (isInitialPress(event.nativeKeyEvent.repeatCount)) {
                                val selection = value.selection
                                val text = value.text
                                val insertion = selection.min
                                draft = TextFieldValue(
                                    text = text.substring(0, insertion) + digit +
                                        text.substring(selection.max),
                                    selection = TextRange(insertion + 1),
                                )
                                edited = true
                            }
                            true
                        } else if (event.key == Key.DirectionDown) {
                            // Down is the direction that reaches the app while the
                            // caret is in the field: the TT9 IME swallows Up, and
                            // Back arrives as backspace before BackHandler could see
                            // it. So Down hands focus to Save — the keypad path out
                            // of here, and the same hop Podcasts' AddUrl screen makes.
                            saveFocusRequester.requestFocus()
                            true
                        } else if (event.key == Key.DirectionCenter || event.key == Key.Enter) {
                            // The IME's Done action is the primary OK path; this
                            // catches an OK the IME lets through as a raw key. A
                            // held OK must not save repeatedly.
                            if (isInitialPress(event.nativeKeyEvent.repeatCount)) {
                                save()
                            }
                            true
                        } else {
                            false
                        }
                    },
            )
        }
        // The row the field's Down hands focus to, shaped like the action row
        // on Podcasts' AddUrl screen: a plain focusable node rather than a
        // `clickable`, whose focusability depends on the input mode, and OK
        // handled by DpadList's own confirm path (family §1).
        DpadList(
            items = listOf(Unit),
            keyOf = { "save" },
            selectedIndex = 0,
            onSelectedIndexChange = {},
            onConfirm = { save() },
            modifier = Modifier.testTag("edit-save"),
            focusRequester = saveFocusRequester,
            autoFocus = false,
            // The field is directly above this row: Up is the way back, and
            // Down wraps to it rather than wandering into the hint bar, which
            // is deliberately not a focus target.
            onVerticalMove = { _, _ ->
                focusRequester.requestFocus()
                true
            },
        ) { _, focused ->
            FocusableRow(focused = focused, onClick = save) {
                Text(if (saving) "Saving…" else stringResource(R.string.common_save))
            }
        }
        Text(
            text = stringResource(R.string.edit_save_caption),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 18.dp),
        )
        if (saveFailed) {
            Text(
                text = if (saveConflict) {
                    stringResource(R.string.edit_save_conflict)
                } else {
                    stringResource(R.string.edit_save_failed)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .padding(horizontal = 18.dp)
                    .testTag("edit-save-error"),
            )
        }
        HintBar(
            hints = if (fieldFocused) {
                // While the caret is in the field the IME keeps OK for the
                // line break and swallows Back as backspace, so the bar
                // promises the one key that reaches Save and shows Back for
                // what it really does here: its tap erases, because the key
                // itself never arrives (family §1 — no dead hints). Back only
                // belongs there while there is text for it to erase.
                listOfNotNull(
                    Hint("Down", stringResource(R.string.edit_save_and_close), save),
                    if (value.text.isNotEmpty()) {
                        Hint("Back", stringResource(R.string.hint_erase), eraseLast)
                    } else {
                        null
                    },
                )
            } else {
                emptyList()
            },
        )
    }

    LaunchedEffect(noteId, note?.note?.revision) {
        if (itemId == null && !newItem && baseRevision < 0 && note != null) {
            baseRevision = note.note.revision
        }
    }

    LaunchedEffect(noteId) {
        focusRequester.requestFocus()
    }
}
