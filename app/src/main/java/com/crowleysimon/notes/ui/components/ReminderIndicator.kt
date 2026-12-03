package com.crowleysimon.notes.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.crowleysimon.notes.R

/**
 * A tintable bell for a reminder. Overdue reminders also carry the word when
 * [showLabel] is true, so the state does not depend on colour alone; both
 * states publish the same label through [stateDescription] for screen readers
 * and JVM tests. Compact list rows pass false and rely on that state instead,
 * leaving the word for screens with room to show it.
 */
@Composable
fun ReminderIndicator(
    overdue: Boolean,
    modifier: Modifier = Modifier,
    showLabel: Boolean = true,
) {
    val stateLabel = stringResource(
        if (overdue) R.string.note_reminder_overdue else R.string.note_reminder_upcoming,
    )
    val color = if (overdue) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.tertiary
    }
    Row(
        modifier = modifier.semantics { stateDescription = stateLabel },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_bell),
            contentDescription = stringResource(R.string.common_reminder),
            tint = color,
            modifier = Modifier.size(16.dp),
        )
        if (overdue && showLabel) {
            Text(
                text = stateLabel,
                style = MaterialTheme.typography.bodySmall,
                color = color,
            )
        }
    }
}
