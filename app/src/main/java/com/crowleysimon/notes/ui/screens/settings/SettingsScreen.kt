package com.crowleysimon.notes.ui.screens.settings

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.crowleysimon.notes.R
import com.crowleysimon.notes.settings.HintBarStyle
import com.crowleysimon.notes.settings.ThemeMode
import com.crowleysimon.family.ui.components.DpadList
import com.crowleysimon.family.ui.components.FocusableRow
import com.crowleysimon.family.ui.components.Hint
import com.crowleysimon.family.ui.components.HintBar
import com.crowleysimon.family.ui.components.ScreenHeader
import com.crowleysimon.family.ui.icons.FamilyIcons
import com.crowleysimon.notes.ui.nav.Screen
import com.crowleysimon.notes.ui.nav.saveKey
import com.crowleysimon.notes.ui.theme.LocalNotesAccents

private data class SettingsItem(
    val key: String,
    val label: String,
    val adjust: ((Int) -> Unit)? = null,
    val action: () -> Unit,
)

@Composable
private fun hintBarLabel(style: HintBarStyle): String = when (style) {
    HintBarStyle.DEFAULT -> stringResource(R.string.hint_bar_full)
    HintBarStyle.COMPACT -> stringResource(R.string.hint_bar_compact)
    HintBarStyle.OFF -> stringResource(R.string.hint_bar_off)
}

@Composable
private fun themeLabel(mode: ThemeMode): String = stringResource(
    when (mode) {
        ThemeMode.SYSTEM -> R.string.theme_system
        ThemeMode.LIGHT -> R.string.theme_light
        ThemeMode.DARK -> R.string.theme_dark
    },
)

private fun notificationsEnabled(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED

private fun areExactAlarmsAllowed(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

@Composable
fun SettingsScreen(
    onOpenLicences: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val hintBarStyle by viewModel.hintBarStyle.collectAsStateWithLifecycle()
    val canFollowFamily by viewModel.canFollowFamily.collectAsStateWithLifecycle()
    val exportedJson = stringResource(R.string.settings_exported_json)
    val exportedMarkdown = stringResource(R.string.settings_exported_markdown)
    val exportFailed = stringResource(R.string.settings_export_failed)
    var notificationsGranted by remember { mutableStateOf(notificationsEnabled(context)) }
    var exactAlarmsAllowed by remember { mutableStateOf(areExactAlarmsAllowed(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        notificationsGranted = notificationsEnabled(context)
        exactAlarmsAllowed = areExactAlarmsAllowed(context)
    }
    var selected by rememberSaveable(Screen.Settings.saveKey()) { mutableIntStateOf(0) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusOk by remember { mutableStateOf(true) }

    val jsonLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) {
            status = null
        } else {
            viewModel.exportJson(context.contentResolver, uri) { ok ->
                status = if (ok) exportedJson else exportFailed
                statusOk = ok
            }
        }
    }
    val markdownLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown"),
    ) { uri ->
        if (uri == null) {
            status = null
        } else {
            viewModel.exportMarkdown(context.contentResolver, uri) { ok ->
                status = if (ok) exportedMarkdown else exportFailed
                statusOk = ok
            }
        }
    }

    val versionName = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty()
    }

    val items = buildList {
        add(
            SettingsItem(
                key = "theme",
                label = stringResource(R.string.settings_theme, themeLabel(themeMode)),
                adjust = viewModel::cycleTheme,
            ) { viewModel.cycleTheme() },
        )
        add(
            SettingsItem(
                key = "hint_bar",
                label = stringResource(R.string.settings_hint_bar, hintBarLabel(hintBarStyle)),
                adjust = viewModel::cycleHintBarStyle,
            ) { viewModel.cycleHintBarStyle() },
        )
        add(
            SettingsItem(
                key = "notifications",
                label = stringResource(
                    R.string.settings_notifications,
                    stringResource(
                        if (notificationsGranted) R.string.permission_on else R.string.permission_off,
                    ),
                ),
            ) {
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                )
            },
        )
        add(
            SettingsItem(
                key = "exact_alarms",
                label = stringResource(
                    R.string.settings_exact_alarms,
                    stringResource(
                        if (exactAlarmsAllowed) {
                            R.string.permission_allowed
                        } else {
                            R.string.permission_not_allowed
                        },
                    ),
                ),
            ) {
                context.startActivity(
                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                        .setData(Uri.fromParts("package", context.packageName, null)),
                )
            },
        )
        add(
            SettingsItem(
                key = "export_json",
                label = stringResource(R.string.settings_export_json),
            ) {
                jsonLauncher.launch(viewModel.suggestedFileName("json"))
            },
        )
        add(
            SettingsItem(
                key = "export_markdown",
                label = stringResource(R.string.settings_export_markdown),
            ) {
                markdownLauncher.launch(viewModel.suggestedFileName("md"))
            },
        )
        add(
            SettingsItem(
                key = "licences",
                label = stringResource(R.string.settings_licences),
            ) { onOpenLicences() },
        )
        add(
            SettingsItem(
                key = "about",
                label = stringResource(R.string.settings_about, versionName),
            ) {},
        )
        if (canFollowFamily) {
            add(
                SettingsItem(
                    key = "follow_family",
                    label = stringResource(R.string.settings_follow_family),
                ) { viewModel.clearAppearanceOverrides() },
            )
        }
    }

    LaunchedEffect(items.size) {
        if (selected >= items.size) {
            selected = (items.size - 1).coerceAtLeast(0)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(title = stringResource(R.string.title_settings))
        DpadList(
            items = items,
            keyOf = { it.key },
            selectedIndex = selected,
            onSelectedIndexChange = { selected = it },
            onConfirm = { it.action() },
            onHorizontal = { direction ->
                val adjust = items.getOrNull(selected)?.adjust
                if (adjust != null) {
                    adjust(direction)
                    true
                } else {
                    false
                }
            },
            modifier = Modifier.weight(1f),
        ) { item, focused ->
            FocusableRow(focused = focused, onClick = item.action) {
                Text(item.label, style = MaterialTheme.typography.bodyLarge)
            }
        }
        status?.let {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                if (statusOk) {
                    Icon(
                        imageVector = FamilyIcons.Check,
                        contentDescription = null,
                        tint = LocalNotesAccents.current.success,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (statusOk) {
                        LocalNotesAccents.current.success
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )
            }
        }
        HintBar(
            hints = listOfNotNull(
                items.getOrNull(selected)?.adjust?.let { adjust ->
                    Hint("◀▶", stringResource(R.string.hint_adjust), onClick = { adjust(1) })
                },
            ),
        )
    }
}
