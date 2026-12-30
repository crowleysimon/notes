package com.crowleysimon.notes.ui.screens.note

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.crowleysimon.family.ui.components.DpadList
import com.crowleysimon.family.ui.components.EmptyState
import com.crowleysimon.family.ui.components.FocusableRow
import com.crowleysimon.family.ui.components.ReadingScaffold
import com.crowleysimon.family.ui.components.ScreenHeader
import com.crowleysimon.family.ui.components.Softkey
import com.crowleysimon.family.ui.components.SoftkeyBar
import com.crowleysimon.family.ui.icons.FamilyIcons
import com.crowleysimon.family.ui.input.isInitialPress
import com.crowleysimon.family.ui.theme.FamilyTheme
import com.crowleysimon.notes.R
import com.crowleysimon.notes.data.NoteKind
import com.crowleysimon.notes.ui.components.ReminderIndicator
import com.crowleysimon.notes.ui.nav.AppController
import com.crowleysimon.notes.ui.nav.HardwareKey
import com.crowleysimon.notes.ui.nav.Screen
import com.crowleysimon.notes.ui.nav.saveKey

@Composable
fun NoteScreen(
    noteId: String,
    controller: AppController,
    onOpenEdit: () -> Unit,
    onDictateItem: () -> Unit,
    onMore: (String?) -> Unit,
    onFind: () -> Unit,
    onBack: () -> Unit,
    viewModel: NoteViewModel = hiltViewModel(),
) {
    val noteFlow = remember(noteId) { viewModel.observeNote(noteId) }
    val now by viewModel.now.collectAsStateWithLifecycle()
    val note by noteFlow.collectAsStateWithLifecycle(initialValue = null)
    var selectedIndex by rememberSaveable(Screen.Note(noteId).saveKey()) { mutableIntStateOf(0) }
    val current = note
    val close = {
        viewModel.deleteIfEmptyChecklist(noteId)
        onBack()
    }
    BackHandler { close() }

    val overrideOwner = remember(noteId) { Any() }
    SideEffect {
        if (current == null) {
            controller.setKeyOverride(overrideOwner) { true }
        } else {
            val currentKind = current.note.kind
            val currentItems = current.activeItems
            controller.setKeyOverride(overrideOwner) { key ->
                when (key) {
                    HardwareKey.Call -> {
                        if (currentKind == NoteKind.CHECKLIST) onDictateItem() else onOpenEdit()
                        true
                    }
                    HardwareKey.Star -> {
                        onMore(currentItems.getOrNull(selectedIndex)?.id)
                        true
                    }
                    HardwareKey.Pound -> {
                        onFind()
                        true
                    }
                }
            }
        }
    }
    DisposableEffect(overrideOwner) {
        onDispose { controller.clearKeyOverride(overrideOwner) }
    }

    if (current == null) {
        Column(modifier = Modifier.fillMaxSize()) {
            ScreenHeader(title = stringResource(R.string.title_note))
            EmptyState(
                title = stringResource(R.string.note_not_found),
                icon = FamilyIcons.FileText,
                modifier = Modifier.weight(1f),
            )
            SoftkeyBar()
        }
        return
    }

    val kind = current.note.kind
    val items = current.activeItems
    val firstLine = current.note.body
        .lineSequence()
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() }
        .orEmpty()
    val title = firstLine.ifBlank {
        if (kind == NoteKind.CHECKLIST) {
            stringResource(R.string.note_checklist_title)
        } else {
            stringResource(R.string.note_empty_title)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(
            title = title,
            subtitle = if (kind == NoteKind.CHECKLIST) {
                stringResource(R.string.list_progress, items.count { it.checked }, items.size)
            } else {
                null
            },
            subtitleColor = MaterialTheme.colorScheme.secondary,
        )
        current.note.reminderAt?.let { reminderAt ->
            val overdue = reminderAt <= now
            val stateLabel = stringResource(
                if (overdue) R.string.note_reminder_overdue else R.string.note_reminder_upcoming,
            )
            Row(
                modifier = Modifier
                    .semantics(mergeDescendants = true) { stateDescription = stateLabel }
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(
                        R.string.note_reminder_line,
                        formatReminderTime(reminderAt, java.time.ZoneId.systemDefault()),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (overdue) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.tertiary
                    },
                )
                // The colour is not JVM-observable; ReminderIndicator publishes
                // the same comparison as state so a screen reader announces it
                // and the tick test can assert the flip (NOTE-7).
                ReminderIndicator(overdue = overdue)
            }
        }

        val colors = FamilyTheme.colors
        if (kind == NoteKind.CHECKLIST) {
            if (items.isEmpty()) {
                EmptyState(
                    title = stringResource(R.string.note_items_empty),
                    icon = FamilyIcons.Check,
                    modifier = Modifier.weight(1f),
                )
            } else {
                DpadList(
                    items = items,
                    keyOf = { it.id },
                    selectedIndex = selectedIndex,
                    onSelectedIndexChange = { selectedIndex = it },
                    onConfirm = { viewModel.toggleItem(it.id) },
                    modifier = Modifier.weight(1f),
                ) { item, focused ->
                    FocusableRow(focused = focused, onClick = { viewModel.toggleItem(item.id) }) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                        ) {
                            val checkShape = RoundedCornerShape(4.dp)
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(16.dp)
                                    .background(
                                        color = if (item.checked) colors.accent else colors.surfaceElevated,
                                        shape = checkShape,
                                    )
                                    .border(
                                        width = 1.5.dp,
                                        color = if (item.checked) colors.accent else colors.textSecondary,
                                        shape = checkShape,
                                    )
                                    .semantics {
                                        toggleableState = ToggleableState(item.checked)
                                    },
                            ) {
                                if (item.checked) {
                                    Icon(
                                        imageVector = FamilyIcons.Check,
                                        contentDescription = null,
                                        tint = colors.onAccent,
                                        modifier = Modifier.size(11.dp),
                                    )
                                }
                            }
                            Text(
                                text = item.text,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    textDecoration = if (item.checked) TextDecoration.LineThrough else null,
                                ),
                                color = if (item.checked) colors.textSecondary else colors.textPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            item.reminderAt?.let { at ->
                                ReminderIndicator(overdue = at <= now)
                            }
                        }
                    }
                }
            }
        } else {
            val scrollState = rememberScrollState()
            val focusRequester = remember { FocusRequester() }
            // Avoid repeating the title line already displayed in ScreenHeader.
            val lines = current.note.body.lines()
            val titleIdx = lines.indexOfFirst { it.trim().isNotEmpty() }
            val bodyText = if (titleIdx >= 0 && firstLine == title) {
                lines.drop(titleIdx + 1).dropWhile { it.isBlank() }.joinToString("\n")
            } else {
                current.note.body
            }
            ReadingScaffold(
                scrollState = scrollState,
                focusRequester = focusRequester,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.DirectionCenter, Key.Enter -> {
                                if (isInitialPress(event.nativeKeyEvent.repeatCount)) {
                                    onOpenEdit()
                                }
                                true
                            }

                            else -> false
                        }
                    },
            ) {
                if (bodyText.isNotEmpty()) {
                    Text(
                        text = bodyText,
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.textPrimary,
                    )
                }
            }
        }

        SoftkeyBar(
            left = Softkey(
                key = "Call",
                label = if (kind == NoteKind.CHECKLIST) {
                    stringResource(R.string.note_hint_add_item)
                } else {
                    stringResource(R.string.common_edit)
                },
                onClick = {
                    if (kind == NoteKind.CHECKLIST) onDictateItem() else onOpenEdit()
                },
            ),
            center = Softkey(
                "*",
                stringResource(R.string.common_more),
                { onMore(items.getOrNull(selectedIndex)?.id) },
            ),
            right = Softkey("#", stringResource(R.string.common_find), onFind),
        )
    }
}
