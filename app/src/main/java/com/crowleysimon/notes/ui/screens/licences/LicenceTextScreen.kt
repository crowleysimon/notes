package com.crowleysimon.notes.ui.screens.licences

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.crowleysimon.notes.R
import com.crowleysimon.family.ui.components.DpadList
import com.crowleysimon.family.ui.components.FocusableRow
import com.crowleysimon.family.ui.components.HintBar
import com.crowleysimon.family.ui.components.ScreenHeader
import com.crowleysimon.notes.ui.nav.Screen
import com.crowleysimon.notes.ui.nav.saveKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun LicenceTextScreen(
    licenceId: String,
) {
    val context = LocalContext.current
    val kind = remember(licenceId) { LicenceKind.fromId(licenceId) }
    val paragraphs by produceState(initialValue = emptyList<String>(), kind) {
        value = kind?.let { licence ->
            withContext(Dispatchers.IO) {
                runCatching {
                    context.assets.open(licence.assetPath)
                        .bufferedReader()
                        .use { it.readText() }
                }.getOrDefault("")
            }
                .split(Regex("\n\\s*\n"))
                .map(String::trim)
                .filter(String::isNotEmpty)
        } ?: emptyList()
    }
    var selected by rememberSaveable(Screen.LicenceText(licenceId).saveKey()) {
        mutableIntStateOf(0)
    }

    LaunchedEffect(paragraphs.size) {
        selected = selected.coerceIn(0, paragraphs.lastIndex.coerceAtLeast(0))
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(
            title = kind?.label ?: stringResource(R.string.title_licence_fallback),
        )
        if (kind == null) {
            Text(
                text = stringResource(R.string.licence_unavailable),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
            // Unknown id is a short fallback state; the weighted spacer keeps the
            // HintBar pinned to the bottom (guidelines §1 height contract).
            Spacer(modifier = Modifier.weight(1f))
        } else {
            val indexed = paragraphs.mapIndexed { index, paragraph -> index to paragraph }
            DpadList(
                items = indexed,
                keyOf = { it.first },
                selectedIndex = selected,
                onSelectedIndexChange = { selected = it },
                onConfirm = {},
                modifier = Modifier.weight(1f),
            ) { (_, paragraph), focused ->
                FocusableRow(focused = focused) {
                    Text(
                        text = paragraph,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
        HintBar(hints = emptyList())
    }
}
