package com.crowleysimon.notes.ui.screens.licences

import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import com.crowleysimon.notes.R
import com.crowleysimon.family.ui.components.DpadList
import com.crowleysimon.family.ui.components.FocusableRow
import com.crowleysimon.family.ui.components.HintBar
import com.crowleysimon.family.ui.components.ScreenHeader
import com.crowleysimon.notes.ui.nav.Screen
import com.crowleysimon.notes.ui.nav.saveKey

private data class LicenceRow(
    val key: String,
    val title: String,
    val subtitle: String?,
    val kind: LicenceKind?,
    val url: String?,
)

@Composable
fun LicencesScreen(
    onOpenLicence: (LicenceKind) -> Unit,
) {
    val context = LocalContext.current
    val fullTextLabel = stringResource(R.string.licences_full_text)
    val rows = remember(fullTextLabel) {
        LicenceKind.entries.map { kind ->
            LicenceRow(
                key = kind.id,
                title = kind.label,
                subtitle = fullTextLabel,
                kind = kind,
                url = null,
            )
        } + LICENCE_ENTRIES
            .sortedBy { it.name.lowercase() }
            .map { entry ->
                LicenceRow(
                    key = entry.name,
                    title = entry.name,
                    subtitle = entry.licence.label,
                    kind = null,
                    url = entry.url,
                )
            }
    }
    var selected by rememberSaveable(Screen.Licences.saveKey()) { mutableIntStateOf(0) }
    // One action for the row, so the keypad path, the tap path and the OK hint
    // cannot drift apart.
    val openRow: (LicenceRow) -> Unit = { row ->
        val kind = row.kind
        if (kind != null) {
            onOpenLicence(kind)
        } else {
            row.url?.let { url ->
                context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
            }
        }
    }

    LaunchedEffect(rows.size) {
        selected = selected.coerceIn(0, rows.lastIndex.coerceAtLeast(0))
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(
            title = stringResource(R.string.title_licences),
            subtitle = pluralStringResource(
                R.plurals.licences_library_count,
                LICENCE_ENTRIES.size,
                LICENCE_ENTRIES.size,
            ),
        )
        DpadList(
            items = rows,
            keyOf = { it.key },
            selectedIndex = selected,
            onSelectedIndexChange = { selected = it },
            onConfirm = openRow,
            modifier = Modifier.weight(1f),
        ) { row, focused ->
            FocusableRow(
                focused = focused,
                onClick = { openRow(row) },
            ) {
                Text(
                    text = row.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                row.subtitle?.let { subtitle ->
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
        }
        HintBar(hints = emptyList())
    }
}
