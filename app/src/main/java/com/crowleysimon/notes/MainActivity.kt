package com.crowleysimon.notes

import android.Manifest
import android.app.UiModeManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.crowleysimon.family.ui.components.LocalFamilyHintBarStyle
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.reminders.ReminderScheduler
import com.crowleysimon.notes.settings.HintBarStyle
import com.crowleysimon.notes.settings.SettingsStore
import com.crowleysimon.notes.settings.ThemeMode
import com.crowleysimon.notes.settings.shouldRequestNotificationPermission
import com.crowleysimon.notes.settings.toFamily
import com.crowleysimon.notes.ui.NotesRoot
import com.crowleysimon.notes.ui.nav.AppController
import com.crowleysimon.notes.ui.nav.HardwareKey
import com.crowleysimon.notes.ui.nav.Navigator
import com.crowleysimon.notes.ui.nav.NavigatorSaver
import com.crowleysimon.notes.ui.nav.Screen
import com.crowleysimon.notes.ui.theme.NotesTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    // Family §2: the stack must survive process death, so it is held in
    // rememberSaveable (below) rather than a plain field. These fields mirror
    // the composed navigator for the key and intent paths; the intent path can
    // run before the first composition (a cold start from a notification or
    // share/view intent), so a destination that arrives then waits in
    // [pendingScreen].
    private var navigator: Navigator? = null
    internal var controller: AppController? = null
    private var pendingScreen: Screen? = null

    @Inject
    lateinit var settings: SettingsStore

    @Inject
    lateinit var reminderScheduler: ReminderScheduler

    @Inject
    lateinit var repository: NotesRepository

    private val oversizedImport = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Revoking the exact-alarm permission deletes the armed alarms without a broadcast,
        // so re-arm reminders whenever the app starts.
        lifecycleScope.launch(Dispatchers.IO) {
            repository.purgeExpired()
            reminderScheduler.rescheduleAll()
        }
        setContent {
            // The stack is saveable: a process kill (or any recreation) returns
            // the user to the screen they were on, and NotesRoot restores that
            // screen's saveable state — including an unsaved editor draft.
            val nav = rememberSaveable(saver = NavigatorSaver) { Navigator() }
            val ctl = remember(nav) { AppController(nav) }
            SideEffect {
                navigator = nav
                controller = ctl
                pendingScreen?.let { screen ->
                    pendingScreen = null
                    nav.push(screen)
                }
            }
            val context = LocalContext.current
            val themeMode by settings.themeMode
                .collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
            val hintBarStyle by settings.hintBarStyle
                .collectAsStateWithLifecycle(initialValue = HintBarStyle.DEFAULT)
            val notificationPermissionRequested by settings.notificationPermissionRequested
                .collectAsStateWithLifecycle(initialValue = true)
            val darkTheme = isSystemInDarkTheme()

            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission(),
            ) { }
            var requestedThisSession by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(notificationPermissionRequested) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED
                if (!requestedThisSession &&
                    shouldRequestNotificationPermission(granted, notificationPermissionRequested)
                ) {
                    requestedThisSession = true
                    settings.setNotificationPermissionRequested(true)
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            LaunchedEffect(themeMode) {
                context.getSystemService(UiModeManager::class.java)
                    .setApplicationNightMode(themeMode.toUiNightMode())
            }
            LaunchedEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        )
                    },
                    navigationBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        )
                    },
                )
            }
            NotesTheme(darkTheme = darkTheme) {
                CompositionLocalProvider(LocalFamilyHintBarStyle provides hintBarStyle.toFamily()) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        NotesRoot(navigator = nav, controller = ctl)
                    }
                }
                var tooLarge by oversizedImport
                if (tooLarge) {
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { tooLarge = false },
                        confirmButton = {
                            androidx.compose.material3.TextButton(onClick = { tooLarge = false }) {
                                androidx.compose.material3.Text("Close")
                            }
                        },
                        title = { androidx.compose.material3.Text("File too large") },
                        text = {
                            androidx.compose.material3.Text(
                                "This file is larger than 128 KiB. Nothing was imported. Choose a smaller file; Notes will not save a partial document.",
                            )
                        },
                    )
                }
            }
        }
        if (savedInstanceState == null) {
            handleNoteIntent(intent)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNoteIntent(intent)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val ctl = controller
        if (keyCode == KeyEvent.KEYCODE_CALL) {
            if (ctl != null && event.repeatCount == 0 && ctl.hardwareShortcutsEnabled) {
                ctl.handleKey(HardwareKey.Call)
            }
            return true
        }
        if (ctl != null && event.repeatCount == 0 && ctl.hardwareShortcutsEnabled) {
            when (keyCode) {
                KeyEvent.KEYCODE_STAR -> {
                    ctl.handleKey(HardwareKey.Star)
                    return true
                }
                KeyEvent.KEYCODE_POUND -> {
                    ctl.handleKey(HardwareKey.Pound)
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    internal fun handleNoteIntent(intent: Intent?) {
        if (intent == null) return
        val noteId = intent.getStringExtra(EXTRA_NOTE_ID)
        if (noteId != null) {
            intent.removeExtra(EXTRA_NOTE_ID)
            openScreen(Screen.Note(noteId))
            return
        }
        handleExternalIntent(intent)
    }

    private fun handleExternalIntent(intent: Intent) {
        if (!IncomingNoteIntent.isSupportedAction(intent)) return
        val action = intent.action
        val mimeType = intent.type
        val subject = intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString()
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        val dataUri = intent.data
        intent.action = null

        lifecycleScope.launch {
            val draft = withContext(Dispatchers.IO) {
                try {
                    when (action) {
                        Intent.ACTION_SEND -> IncomingNoteIntent.fromSend(mimeType, subject, text)
                        Intent.ACTION_VIEW -> IncomingNoteIntent.fromView(
                            contentResolver = contentResolver,
                            uri = dataUri,
                            mimeType = mimeType,
                        )
                        else -> null
                    }
                } catch (_: ImportTooLargeException) {
                    oversizedImport.value = true
                    null
                }
            } ?: return@launch
            val body = draft.toNoteBody()
            if (body.isBlank()) return@launch
            val noteId = repository.createTextNote(body)
            openScreen(Screen.Edit(noteId))
        }
    }

    private fun openScreen(screen: Screen) {
        val nav = navigator
        if (nav == null) {
            pendingScreen = screen
        } else {
            nav.push(screen)
        }
    }

    companion object {
        const val EXTRA_NOTE_ID = "com.crowleysimon.notes.extra.NOTE_ID"
    }
}
