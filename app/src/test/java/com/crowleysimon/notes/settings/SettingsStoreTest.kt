package com.crowleysimon.notes.settings

import android.content.Context
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SettingsStoreTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        cleanup()
    }

    @After
    fun tearDown() {
        cleanup()
    }

    private fun cleanup() {
        context.preferencesDataStoreFile("settings").delete()
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun newStore(scope: CoroutineScope): SettingsStore =
        SettingsStore(createSettingsDataStore(context, scope))

    @Test
    fun `theme mode defaults to system and persists`() = runTest {
        val store = newStore(backgroundScope)
        assertEquals(ThemeMode.SYSTEM, store.themeMode.first())
        store.setThemeMode(ThemeMode.DARK)
        assertEquals(ThemeMode.DARK, store.themeMode.first())
    }

    @Test
    fun `exact alarm hint defaults to false and persists`() = runTest {
        val store = newStore(backgroundScope)
        assertFalse(store.exactAlarmHintShown.first())
        store.setExactAlarmHintShown(true)
        assertTrue(store.exactAlarmHintShown.first())
    }

    @Test
    fun `hint bar style defaults to full and persists`() = runTest {
        val store = newStore(backgroundScope)
        assertEquals(HintBarStyle.DEFAULT, store.hintBarStyle.first())
        store.setHintBarStyle(HintBarStyle.OFF)
        assertEquals(HintBarStyle.OFF, store.hintBarStyle.first())
    }

    @Test
    fun `notification permission requested defaults to false and persists`() = runTest {
        val store = newStore(backgroundScope)
        assertFalse(store.notificationPermissionRequested.first())
        store.setNotificationPermissionRequested(true)
        assertTrue(store.notificationPermissionRequested.first())
    }

    @Test
    fun `corrupt settings file falls back to defaults`() = runTest {
        val file = context.preferencesDataStoreFile("settings")
        file.parentFile?.mkdirs()
        file.writeBytes(byteArrayOf(0x00, 0x01, 0x02, 0x03))
        val store = newStore(backgroundScope)
        assertEquals(ThemeMode.SYSTEM, store.themeMode.first())
        assertFalse(store.exactAlarmHintShown.first())
    }

    @Test
    fun `corrupt settings file is replaced with defaults on write`() = runTest {
        val file = context.preferencesDataStoreFile("settings")
        file.parentFile?.mkdirs()
        file.writeBytes(byteArrayOf(0x00, 0x01, 0x02, 0x03))
        val store = newStore(backgroundScope)
        store.setThemeMode(ThemeMode.DARK)
        assertEquals(ThemeMode.DARK, store.themeMode.first())
    }

    @Test
    fun `migrates the exact alarm hint from shared preferences`() = runTest {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("exactAlarmHintShown", true)
            .commit()
        val store = newStore(backgroundScope)
        assertTrue(store.exactAlarmHintShown.first())
    }
}
