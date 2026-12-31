package com.crowleysimon.notes.ui.screens.list

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.crowleysimon.notes.R
import com.crowleysimon.notes.data.NoteKind
import com.crowleysimon.notes.data.NoteListItem
import com.crowleysimon.family.ui.components.DpadList
import com.crowleysimon.family.ui.components.EmptyState
import com.crowleysimon.family.ui.components.FocusableRow
import com.crowleysimon.family.ui.components.ScreenHeader
import com.crowleysimon.family.ui.components.Softkey
import com.crowleysimon.family.ui.components.SoftkeyBar
import com.crowleysimon.family.ui.icons.FamilyIcons
import com.crowleysimon.family.ui.theme.FamilyTheme
import com.crowleysimon.notes.ui.components.ReminderIndicator
import com.crowleysimon.notes.ui.nav.AppController
import com.crowleysimon.notes.ui.nav.HardwareKey

@Composable
fun ListScreen(
    controller: AppController,
    onOpenNote: (String) -> Unit,
    viewModel: ListViewModel = hiltViewModel(),
) {
    val notes by viewModel.notes.collectAsStateWithLifecycle()
    val selectedIndex by viewModel.selectedIndex.collectAsStateWithLifecycle()

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(title = stringResource(R.string.title_list), subtitle = notes.size.toString())
        if (notes.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.list_empty),
                icon = FamilyIcons.FileText,
                modifier = Modifier.weight(1f),
            )
        } else {
            DpadList(
                items = notes,
                keyOf = { it.id },
                selectedIndex = selectedIndex,
                onSelectedIndexChange = viewModel::select,
                onConfirm = { onOpenNote(it.id) },
                modifier = Modifier.weight(1f),
            ) { note, focused ->
                NoteRow(note = note, focused = focused, onClick = { onOpenNote(note.id) })
            }
        }
        SoftkeyBar(
            left = Softkey("Call", stringResource(R.string.list_new), { controller.handleKey(HardwareKey.Call) }),
            center = Softkey("*", stringResource(R.string.common_more), { controller.handleKey(HardwareKey.Star) }),
            right = Softkey("#", stringResource(R.string.common_find), { controller.handleKey(HardwareKey.Pound) }),
        )
    }
}

@Composable
private fun NoteRow(note: NoteListItem, focused: Boolean, onClick: () -> Unit) {
    FocusableRow(focused = focused, onClick = onClick) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (note.pinned) {
                Icon(
                    imageVector = FamilyIcons.PushPin,
                    contentDescription = stringResource(R.string.cd_pinned),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .size(16.dp)
                        .testTag("pin-badge"),
                )
            }
            Text(
                text = note.title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val showProgress = note.kind == NoteKind.CHECKLIST && note.itemCount > 0
        if (showProgress || note.hasReminder || note.snippet.isNotBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (showProgress) {
                    Text(
                        text = stringResource(
                            R.string.list_progress,
                            note.checkedCount,
                            note.itemCount,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                if (note.hasReminder) {
                    ReminderIndicator(
                        overdue = note.reminderOverdue,
                        showLabel = false,
                    )
                }
                if (note.snippet.isNotBlank()) {
                    Text(
                        text = note.snippet,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
