package com.crowleysimon.notes.ui.screens.dictate

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import com.crowleysimon.family.ui.input.isInitialPress
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.crowleysimon.notes.R
import com.crowleysimon.family.ui.components.FocusableRow
import com.crowleysimon.family.ui.components.Hint
import com.crowleysimon.family.ui.components.HintBar
import com.crowleysimon.family.ui.icons.FamilyIcons
import com.crowleysimon.notes.ui.theme.LocalNotesAccents
import com.crowleysimon.notes.voice.VoiceError
import com.crowleysimon.notes.voice.VoiceState
import kotlinx.coroutines.delay

@Composable
fun DictateScreen(
    appendToNoteId: String?,
    onDone: () -> Unit,
    onOpenEdit: (String) -> Unit,
    onBack: () -> Unit,
    onOpenAddItem: (String) -> Unit = onOpenEdit,
    viewModel: DictateViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val voiceState by viewModel.voiceState.collectAsStateWithLifecycle()
    val transcript by viewModel.transcript.collectAsStateWithLifecycle()
    val amplitude by viewModel.amplitude.collectAsStateWithLifecycle()
    val mode by viewModel.mode.collectAsStateWithLifecycle()
    val permissionDenied by viewModel.permissionDenied.collectAsStateWithLifecycle()
    val permissionPending by viewModel.permissionPending.collectAsStateWithLifecycle()
    val voiceErrorKind = (voiceState as? VoiceState.Error)?.kind
    val permissionError = permissionDenied || voiceErrorKind == VoiceError.PermissionDenied
    val hasError = voiceState is VoiceState.Error || permissionDenied
    val errorCopy = if (hasError) {
        voiceErrorCopy(context, permissionDenied, voiceErrorKind)
    } else {
        null
    }

    var confirmingDiscard by remember { mutableStateOf(false) }
    // A focused fallback row owns OK, so the hint bar has to follow it instead
    // of always naming "Type instead". Hoisted here because the bar sits
    // outside the mode content that draws the rows.
    var typeInsteadFocused by remember { mutableStateOf(false) }
    var openSettingsFocused by remember { mutableStateOf(false) }
    // Same contract on "Nothing heard": a focused fallback row owns OK, so the
    // bar has to name its action instead of the screen's default. Keyed on the
    // mode so re-entering the state starts with the Box focused, not a stale row.
    var nothingHeardRowFocused by remember(mode is CaptureMode.NothingHeard) {
        mutableStateOf(false)
    }
    var microphoneGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        microphoneGranted = granted
        if (granted) {
            viewModel.startListening()
        } else {
            viewModel.onPermissionDenied()
        }
    }

    LaunchedEffect(Unit) {
        if (microphoneGranted) {
            viewModel.startListening()
        } else {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // "Open settings" is the way out of the permission error, so re-read the
    // grant on return and start capture when it changed from denied to granted.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted && !microphoneGranted) {
            viewModel.startListening()
        }
        microphoneGranted = granted
    }

    LaunchedEffect(confirmingDiscard) {
        if (confirmingDiscard) {
            delay(3_000)
            confirmingDiscard = false
        }
    }

    DisposableEffect(Unit) {
        onDispose { viewModel.onLeave(appendToNoteId) }
    }

    // One definition so a focused fallback row's Back (handled by the preview
    // handler in ListeningContent) and the dispatcher's Back run the same action.
    val onBackAction: () -> Unit = {
        when {
            mode is CaptureMode.Saving -> Unit
            mode is CaptureMode.SaveFailed -> {
                // Navigation may leave while a non-cooperative write settles, but leaving does not
                // prove rollback. Keep its token and reconciling state so no second write can start.
                if (!(mode as CaptureMode.SaveFailed).reconciling) viewModel.discardSave()
                onBack()
            }
            mode is CaptureMode.Listening && transcript.isNotBlank() && !confirmingDiscard ->
                confirmingDiscard = true
            else -> {
                viewModel.cancel()
                onBack()
            }
        }
    }
    BackHandler(onBack = onBackAction)

    // The saved-row selection lives here rather than inside SavedContent so the
    // OK hint can invoke the same action the row would (guidelines §4: hints run
    // the key's shared action). Keyed by note id so a new capture opens on Edit.
    val saved = mode as? CaptureMode.Saved
    var savedSelected by remember(saved?.noteId) { mutableIntStateOf(1) }
    val savedActions: List<Pair<String, () -> Unit>> = if (saved != null) {
        listOf(
            stringResource(R.string.dictate_undo) to viewModel::undo,
            stringResource(R.string.common_edit) to { onOpenEdit(saved.noteId) },
            stringResource(R.string.common_done) to onDone,
        )
    } else {
        emptyList()
    }

    // Type instead keeps the capture scoped to the note it is adding to. A
    // checklist Add item opens the item editor for that checklist rather than
    // creating a standalone note.
    val typeInstead = {
        viewModel.createTypedNote(appendToNoteId) { targetId ->
            if (appendToNoteId != null) {
                onOpenAddItem(targetId)
            } else {
                onOpenEdit(targetId)
            }
        }
    }

    // Shared by the "Open settings" fallback row and the OK hint that names it,
    // so the tap and the key stay wired to the action the label promises.
    val openSettings = {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.fromParts("package", context.packageName, null)),
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        when (val current = mode) {
            CaptureMode.Listening -> if (permissionPending && !hasError) {
                PermissionPendingContent(modifier = Modifier.weight(1f))
            } else {
                ListeningContent(
                    transcript = transcript,
                    amplitude = amplitude,
                    confirmingDiscard = confirmingDiscard,
                    errorCopy = errorCopy,
                    permissionError = permissionError,
                    typeInsteadFocused = typeInsteadFocused,
                    openSettingsFocused = openSettingsFocused,
                    onTypeInsteadFocusedChange = { typeInsteadFocused = it },
                    onOpenSettingsFocusedChange = { openSettingsFocused = it },
                    onStop = { viewModel.stopAndSave(appendToNoteId) },
                    onTypeInstead = typeInstead,
                    onOpenSettings = openSettings,
                    onBack = onBackAction,
                    modifier = Modifier.weight(1f),
                )
            }

            CaptureMode.Saving -> Text(
                text = stringResource(R.string.dictate_saving),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .weight(1f)
                    .padding(16.dp),
            )

            CaptureMode.NothingHeard -> NothingHeardContent(
                onTryAgain = viewModel::tryAgain,
                onTypeInstead = typeInstead,
                onBack = onBackAction,
                typeInsteadFocused = nothingHeardRowFocused,
                onTypeInsteadFocusedChange = { nothingHeardRowFocused = it },
                modifier = Modifier.weight(1f),
            )

            is CaptureMode.SaveFailed -> SaveFailedContent(
                transcript = current.text,
                onRetry = viewModel::retrySave,
                onDiscard = {
                    viewModel.discardSave()
                    onBack()
                },
                modifier = Modifier.weight(1f),
            )

            is CaptureMode.Saved -> SavedContent(
                transcript = transcript,
                appended = current.appendedItemIds.isNotEmpty(),
                appendedCount = current.appendedItemIds.size,
                actions = savedActions,
                selected = savedSelected,
                onSelectedChange = { savedSelected = it },
                modifier = Modifier.weight(1f),
            )
        }

        when {
            mode is CaptureMode.Saved ||
                mode is CaptureMode.Saving ||
                mode is CaptureMode.SaveFailed -> HintBar(hints = emptyList())
            mode is CaptureMode.NothingHeard -> HintBar(
                hints = if (nothingHeardRowFocused) {
                    // The focused row consumes OK and runs "Type instead", and
                    // Down no longer moves anywhere, so name only what works.
                    listOf(
                        Hint("OK", stringResource(R.string.dictate_type_instead), typeInstead),
                    )
                } else {
                    listOf(
                        Hint("OK", stringResource(R.string.dictate_try_again), viewModel::tryAgain),
                        Hint("▼", stringResource(R.string.dictate_type_instead), typeInstead),
                    )
                },
            )
            hasError -> HintBar(
                hints = listOf(
                    // A focused fallback row consumes OK and runs its own click.
                    // Name that action here; only the unfocused screen keeps
                    // the "Type instead" default.
                    if (openSettingsFocused && permissionError) {
                        Hint(
                            key = "OK",
                            label = stringResource(R.string.voice_permission_open_settings),
                            onClick = openSettings,
                        )
                    } else {
                        Hint(
                            key = "OK",
                            label = stringResource(R.string.dictate_type_instead),
                            onClick = typeInstead,
                        )
                    },
                ),
            )
            permissionPending -> HintBar(hints = emptyList())
            else -> HintBar(
                hints = listOf(
                    Hint("OK", stringResource(R.string.dictate_stop), { viewModel.stopAndSave(appendToNoteId) }),
                ),
            )
        }
    }
}

/**
 * The stop found no speech. The microphone is already off, so OK deliberately
 * reopens it and "Type instead" is the escape without dictating again.
 */
@Composable
private fun NothingHeardContent(
    onTryAgain: () -> Unit,
    onTypeInstead: () -> Unit,
    onBack: () -> Unit,
    typeInsteadFocused: Boolean,
    onTypeInsteadFocusedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember { FocusRequester() }
    val typeInsteadFocusRequester = remember { FocusRequester() }
    var boxFocused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    Box(
        modifier = modifier
            .fillMaxSize()
            .focusRequester(focusRequester)
            .onFocusChanged { boxFocused = it.isFocused }
            .focusable()
            .onPreviewKeyEvent { event ->
                // Back is consumed here so a focused fallback row cannot swallow
                // it. Down hands focus to the typed escape.
                if (event.type == KeyEventType.KeyDown && event.key == Key.Back) {
                    onBack()
                    true
                } else if (boxFocused &&
                    event.type == KeyEventType.KeyDown &&
                    event.key == Key.DirectionDown
                ) {
                    typeInsteadFocusRequester.requestFocus()
                    true
                } else {
                    false
                }
            }
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown &&
                    isInitialPress(event.nativeKeyEvent.repeatCount) &&
                    (event.key == Key.DirectionCenter || event.key == Key.Enter)
                ) {
                    onTryAgain()
                    true
                } else {
                    false
                }
            },
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            StatusEntrance {
                Text(
                    text = stringResource(R.string.dictate_nothing_heard),
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
            FocusableRow(
                focused = typeInsteadFocused,
                onClick = onTypeInstead,
                modifier = Modifier
                    .focusRequester(typeInsteadFocusRequester)
                    .onFocusChanged { onTypeInsteadFocusedChange(it.isFocused) }
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown &&
                            event.key == Key.DirectionUp
                        ) {
                            focusRequester.requestFocus()
                            true
                        } else {
                            false
                        }
                    }
                    .padding(horizontal = 16.dp)
                    .testTag("dictate_nothing_heard_type_instead")
                    .semantics { selected = typeInsteadFocused },
            ) {
                Text(
                    text = stringResource(R.string.dictate_type_instead),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
}

@Composable
private fun PermissionPendingContent(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.dictate_permission_waiting),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(16.dp),
    )
}

@Composable
private fun ListeningContent(
    transcript: String,
    amplitude: Float,
    confirmingDiscard: Boolean,
    errorCopy: String?,
    permissionError: Boolean,
    typeInsteadFocused: Boolean,
    openSettingsFocused: Boolean,
    onTypeInsteadFocusedChange: (Boolean) -> Unit,
    onOpenSettingsFocusedChange: (Boolean) -> Unit,
    onStop: () -> Unit,
    onTypeInstead: () -> Unit,
    onOpenSettings: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember { FocusRequester() }
    val typeInsteadFocusRequester = remember { FocusRequester() }
    val openSettingsFocusRequester = remember { FocusRequester() }
    var boxFocused by remember { mutableStateOf(false) }
    // The screen itself owns focus while listening, but an error swaps the
    // status for fallback actions and OK now runs "Type instead". Move the
    // ring onto that row so the first frame names a visible target.
    LaunchedEffect(errorCopy) {
        if (errorCopy != null) {
            typeInsteadFocusRequester.requestFocus()
        } else {
            focusRequester.requestFocus()
        }
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .focusRequester(focusRequester)
            .onFocusChanged { boxFocused = it.isFocused }
            .focusable()
            .onPreviewKeyEvent { event ->
                // Back is consumed here, in the preview phase, so a focused
                // fallback row cannot lose it to focus handling before it
                // reaches the screen's BackHandler. Down hands focus from the
                // screen to the fallback's actions; it is gated on the Box
                // owning focus because preview handlers run before the focused
                // descendant and would otherwise steal their own Down.
                if (event.type == KeyEventType.KeyDown && event.key == Key.Back) {
                    onBack()
                    true
                } else if (boxFocused &&
                    event.type == KeyEventType.KeyDown &&
                    event.key == Key.DirectionDown &&
                    errorCopy != null
                ) {
                    typeInsteadFocusRequester.requestFocus()
                    true
                } else {
                    false
                }
            }
            .onKeyEvent { event ->
                // Stopping dictation is an action, so a held OK must not stop
                // it at repeat rate. Handled in the bubble phase so a focused
                // fallback action consumes OK first and runs its own click.
                if (event.type == KeyEventType.KeyDown &&
                    isInitialPress(event.nativeKeyEvent.repeatCount) &&
                    (event.key == Key.DirectionCenter || event.key == Key.Enter)
                ) {
                    if (errorCopy != null) onTypeInstead() else onStop()
                    true
                } else {
                    false
                }
            },
    ) {
    Column(modifier = Modifier.fillMaxSize()) {
        if (errorCopy != null) {
            Text(
                text = errorCopy,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(16.dp),
            )
            FocusableRow(
                focused = typeInsteadFocused,
                onClick = onTypeInstead,
                modifier = Modifier
                    .focusRequester(typeInsteadFocusRequester)
                    .onFocusChanged { onTypeInsteadFocusedChange(it.isFocused) }
                    .onPreviewKeyEvent { event ->
                        // The keypad path from the first fallback action to
                        // the settings escape hatch.
                        if (event.type == KeyEventType.KeyDown &&
                            event.key == Key.DirectionDown &&
                            permissionError
                        ) {
                            openSettingsFocusRequester.requestFocus()
                            true
                        } else {
                            false
                        }
                    }
                    .padding(horizontal = 16.dp)
                    .testTag(
                        if (typeInsteadFocused) "dictate_fallback_focused"
                        else "dictate_fallback_type_instead",
                    )
                    .semantics { selected = typeInsteadFocused },
            ) {
                Text(
                    text = stringResource(R.string.dictate_type_instead),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            if (permissionError) {
                FocusableRow(
                    focused = openSettingsFocused,
                    onClick = onOpenSettings,
                    modifier = Modifier
                        .focusRequester(openSettingsFocusRequester)
                        .onFocusChanged { onOpenSettingsFocusedChange(it.isFocused) }
                        .onPreviewKeyEvent { event ->
                            // Up hands focus back to the first fallback action.
                            if (event.type == KeyEventType.KeyDown &&
                                event.key == Key.DirectionUp
                            ) {
                                typeInsteadFocusRequester.requestFocus()
                                true
                            } else {
                                false
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .testTag(
                            if (openSettingsFocused) "dictate_fallback_focused"
                            else "dictate_fallback_open_settings",
                        )
                        .semantics { selected = openSettingsFocused },
                ) {
                    Text(
                        text = stringResource(R.string.voice_permission_open_settings),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        } else {
            StatusEntrance {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.error),
                    )
                    Text(
                        text = stringResource(R.string.dictate_listening),
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            LevelMeter(amplitude)
        }
        if (confirmingDiscard) {
            Text(
                text = stringResource(R.string.dictate_discard_confirm),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        Text(
            text = transcript,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        )
    }
    }
}

@Composable
private fun LevelMeter(amplitude: Float) {
    val bars = 10
    val lit = (amplitude * bars).toInt().coerceIn(0, bars)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .testTag("dictate_level_meter"),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        repeat(bars) { index ->
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(10.dp)
                    .background(
                        if (index < lit) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f),
                    ),
            )
        }
    }
}

internal data class DictateActionColors(
    val container: Color,
    val content: Color,
    val border: Color,
)

/**
 * The selected action is a filled primary button with a contrasting keyline;
 * the unselected one sits on a neutral raised surface. Painting the unselected
 * label `onSurface` over the primary container (as this screen used to) left
 * Discard at 1.24:1 in the dark scheme, i.e. an apparently empty yellow button.
 */
internal fun dictateActionColors(selected: Boolean, scheme: ColorScheme): DictateActionColors =
    if (selected) {
        DictateActionColors(
            container = scheme.primary,
            content = scheme.onPrimary,
            // The fill is already primary, so a primary ring would vanish.
            // onPrimary keeps the 2 dp selection/focus outline visible.
            border = scheme.onPrimary,
        )
    } else {
        DictateActionColors(
            container = scheme.surfaceContainerHigh,
            content = scheme.onSurface,
            border = Color.Transparent,
        )
    }

@Composable
private fun DictateActionButton(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = dictateActionColors(isSelected, MaterialTheme.colorScheme)
    Button(
        onClick = onClick,
        modifier = modifier.semantics { this.selected = isSelected },
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.container,
            contentColor = colors.content,
        ),
        border = BorderStroke(2.dp, colors.border),
    ) {
        Text(
            text = label,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SaveFailedContent(
    transcript: String,
    onRetry: () -> Unit,
    onDiscard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember { FocusRequester() }
    val actions = listOf(
        stringResource(R.string.dictate_retry) to onRetry,
        stringResource(R.string.dictate_discard) to onDiscard,
    )
    var selected by remember { mutableIntStateOf(0) }

    Column(modifier = modifier.fillMaxSize()) {
        Text(
            text = stringResource(R.string.dictate_save_failed),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(16.dp),
        )
        Text(
            text = transcript,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester)
                .focusable()
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.DirectionLeft -> {
                            if (selected > 0) selected--
                            true
                        }
                        Key.DirectionRight -> {
                            if (selected < actions.lastIndex) selected++
                            true
                        }
                        Key.DirectionCenter, Key.Enter -> {
                            // Invoking an action is a one-shot, so a held OK must
                            // not retry or discard repeatedly.
                            if (!isInitialPress(event.nativeKeyEvent.repeatCount)) {
                                return@onPreviewKeyEvent true
                            }
                            actions[selected].second()
                            true
                        }
                        else -> false
                    }
                }
                .padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            actions.forEachIndexed { index, (label, action) ->
                DictateActionButton(
                    label = label,
                    isSelected = index == selected,
                    onClick = action,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }
}

@Composable
private fun SavedContent(
    transcript: String,
    appended: Boolean,
    appendedCount: Int,
    actions: List<Pair<String, () -> Unit>>,
    selected: Int,
    onSelectedChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember { FocusRequester() }

    Column(modifier = modifier.fillMaxSize()) {
        StatusEntrance {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(16.dp),
            ) {
                Icon(
                    imageVector = FamilyIcons.Check,
                    contentDescription = null,
                    tint = LocalNotesAccents.current.success,
                    modifier = Modifier.size(28.dp),
                )
                Text(
                    text = if (appended) {
                        pluralStringResource(R.plurals.dictate_items_added, appendedCount, appendedCount)
                    } else {
                        stringResource(R.string.dictate_saved)
                    },
                    style = MaterialTheme.typography.displaySmall,
                    color = LocalNotesAccents.current.success,
                )
            }
        }
        Text(
            text = transcript,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester)
                .focusable()
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.DirectionLeft -> {
                            if (selected > 0) onSelectedChange(selected - 1)
                            true
                        }
                        Key.DirectionRight -> {
                            if (selected < actions.lastIndex) onSelectedChange(selected + 1)
                            true
                        }
                        Key.DirectionCenter, Key.Enter -> {
                            // Invoking a row action is an action, so a held OK must
                            // not invoke it repeatedly.
                            if (!isInitialPress(event.nativeKeyEvent.repeatCount)) {
                                return@onPreviewKeyEvent true
                            }
                            actions[selected].second()
                            true
                        }
                        else -> false
                    }
                }
                .padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            actions.forEachIndexed { index, (label, action) ->
                DictateActionButton(
                    label = label,
                    isSelected = index == selected,
                    onClick = action,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }
}

@Composable
private fun StatusEntrance(content: @Composable () -> Unit) {
    val visibleState = remember { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(
        visibleState = visibleState,
        enter = fadeIn(animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec()) +
            scaleIn(
                initialScale = 0.96f,
                animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
            ),
        label = "statusEntrance",
    ) {
        content()
    }
}

internal fun voiceErrorCopy(context: Context, permissionDenied: Boolean, error: VoiceError?): String = when {
    permissionDenied -> context.getString(R.string.voice_permission_needed)
    error == VoiceError.PermissionDenied -> context.getString(R.string.voice_permission_needed)
    error == VoiceError.RecognizerUnavailable -> context.getString(R.string.voice_unavailable)
    error == VoiceError.Network -> context.getString(R.string.voice_needs_connection)
    else -> context.getString(R.string.voice_failed)
}
