package com.crowleysimon.notes.ui.screens.find

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.crowleysimon.notes.R
import com.crowleysimon.family.ui.components.DpadList
import com.crowleysimon.family.ui.components.EmptyState
import com.crowleysimon.family.ui.components.FocusableRow
import com.crowleysimon.family.ui.components.Hint
import com.crowleysimon.family.ui.components.HintBar
import com.crowleysimon.family.ui.components.ScreenHeader
import com.crowleysimon.family.ui.input.isInitialPress
import com.crowleysimon.family.ui.input.literalDigit
import com.crowleysimon.notes.ui.nav.AppController

@Composable
fun FindScreen(
    controller: AppController,
    onOpenNote: (String) -> Unit,
    onClose: () -> Unit,
    viewModel: FindViewModel = hiltViewModel(),
) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val results by viewModel.results.collectAsStateWithLifecycle()
    var selected by remember { mutableIntStateOf(0) }
    var fieldFocused by remember { mutableStateOf(true) }
    val fieldFocus = remember { FocusRequester() }
    val resultsFocus = remember { FocusRequester() }
    // The field carries a TextFieldValue so a retained query seeds with a
    // select-all selection and live typing appends at the caret instead of
    // splicing in front of a seed (family §1).
    var fieldDraft by remember { mutableStateOf<TextFieldValue?>(null) }
    val fieldValue: TextFieldValue = fieldDraft ?: TextFieldValue(query, selection = TextRange(0, query.length))

    LaunchedEffect(Unit) {
        fieldFocus.requestFocus()
    }
    // The ViewModel is activity-scoped, so it outlives a closed Find; a reopened
    // Find must start from an empty field rather than resurrect the query.
    LaunchedEffect(Unit) {
        viewModel.reset()
    }
    LaunchedEffect(results.size) {
        selected = selected.coerceIn(0, results.lastIndex.coerceAtLeast(0))
    }

    DisposableEffect(Unit) {
        onDispose { controller.hardwareShortcutsEnabled = true }
    }

    BackHandler { onClose() }

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(title = stringResource(R.string.title_find))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
        ) {
            Text(stringResource(R.string.find_query_label), style = MaterialTheme.typography.bodyLarge)
            BasicTextField(
                value = fieldValue,
                onValueChange = { fieldDraft = it; viewModel.setQuery(it.text) },
                singleLine = true,
                // While the IME owns OK it dispatches an editor action rather
                // than a raw KeyEvent. Search is live, so confirming the query
                // means the same hand-off to the results that Down makes.
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = { resultsFocus.requestFocus() },
                    onDone = { resultsFocus.requestFocus() },
                    onGo = { resultsFocus.requestFocus() },
                ),
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(fieldFocus)
                    .onFocusChanged { focusState ->
                        fieldFocused = focusState.isFocused
                        controller.hardwareShortcutsEnabled = !focusState.isFocused
                    }
                    .onPreviewKeyEvent { event ->
                        val digit = event.key.literalDigit()
                        if (event.type != KeyEventType.KeyDown) {
                            false
                        } else if (digit != null) {
                            // The T9 IME remaps keypad digits to letters before
                            // the field sees them, so a search for "2026" would
                            // query words. Type the literal digit at the caret
                            // and consume the key; a held digit consumes
                            // without appending.
                            if (isInitialPress(event.nativeKeyEvent.repeatCount)) {
                                val selection = fieldValue.selection
                                val text = fieldValue.text
                                val start = selection.min
                                val newText = text.substring(0, start) + digit +
                                    text.substring(selection.max)
                                fieldDraft = TextFieldValue(
                                    text = newText,
                                    selection = TextRange(start + 1),
                                )
                                viewModel.setQuery(newText)
                            }
                            true
                        } else if (event.key == Key.DirectionDown) {
                            resultsFocus.requestFocus()
                            true
                        } else if (event.key == Key.DirectionCenter || event.key == Key.Enter) {
                            // The IME's Search action is the primary OK path;
                            // this catches an OK the IME lets through as a raw
                            // key. Moving focus is not an action, so repeats are
                            // harmless.
                            resultsFocus.requestFocus()
                            true
                        } else {
                            false
                        }
                    },
            )
        }
        if (query.isNotBlank() && results.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.find_no_matches),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(resultsFocus)
                    .focusable()
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp) {
                            fieldFocus.requestFocus()
                            true
                        } else {
                            false
                        }
                    },
            )
        } else {
            DpadList(
                items = results,
                keyOf = { it.noteId },
                selectedIndex = selected,
                onSelectedIndexChange = { selected = it },
                onConfirm = { onOpenNote(it.noteId) },
                modifier = Modifier.weight(1f),
                focusRequester = resultsFocus,
                autoFocus = false,
                onVerticalMove = { index, down ->
                    if (!down && index == 0) {
                        fieldFocus.requestFocus()
                        true
                    } else {
                        false
                    }
                },
            ) { result, focused ->
                FocusableRow(focused = focused, onClick = { onOpenNote(result.noteId) }) {
                    Text(
                        text = highlighted(result.title, query, MaterialTheme.colorScheme.primaryContainer),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (result.snippet.isNotBlank()) {
                        Text(
                            text = highlighted(result.snippet, query, MaterialTheme.colorScheme.primaryContainer),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        HintBar(
            hints = if (fieldFocused) {
                // Back belongs to the IME here (it erases), so promise only
                // the way out of the field.
                listOf(Hint("▼", stringResource(R.string.find_results), onClick = { resultsFocus.requestFocus() }))
            } else {
                emptyList()
            },
        )
    }
}

private fun highlighted(text: String, query: String, highlight: Color): AnnotatedString =
    buildAnnotatedString {
        if (query.isBlank()) {
            append(text)
            return@buildAnnotatedString
        }
        var start = 0
        var index = text.indexOf(query, start, ignoreCase = true)
        while (index >= 0) {
            append(text.substring(start, index))
            withStyle(SpanStyle(background = highlight)) {
                append(text.substring(index, index + query.length))
            }
            start = index + query.length
            index = text.indexOf(query, start, ignoreCase = true)
        }
        append(text.substring(start))
    }
