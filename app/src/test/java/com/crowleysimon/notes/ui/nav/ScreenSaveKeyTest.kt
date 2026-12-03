package com.crowleysimon.notes.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenSaveKeyTest {
    @Test
    fun `save keys are stable for the same screen arguments`() {
        assertEquals("note:a", Screen.Note("a").saveKey())
        assertEquals(
            Screen.More(MoreContext.NoteContext("n", "i")).saveKey(),
            Screen.More(MoreContext.NoteContext("n", "i")).saveKey(),
        )
        assertEquals(Screen.Find.saveKey(), Screen.Find.saveKey())
    }

    @Test
    fun `save keys differ when the arguments differ`() {
        assertNotEquals(Screen.Note("a").saveKey(), Screen.Note("b").saveKey())
        assertNotEquals(
            Screen.More(MoreContext.NoteContext("n", null)).saveKey(),
            Screen.More(MoreContext.NoteContext("n", "i")).saveKey(),
        )
        assertNotEquals(
            Screen.Remind("n", null).saveKey(),
            Screen.Remind("n", "i").saveKey(),
        )
        assertNotEquals(
            Screen.Dictate(null).saveKey(),
            Screen.Dictate("n").saveKey(),
        )
    }

    @Test
    fun `every screen produces a non-blank key`() {
        val screens = listOf(
            Screen.List,
            Screen.Note("n"),
            Screen.Dictate(null),
            Screen.Edit("n"),
            Screen.Edit("n", "i"),
            Screen.Find,
            Screen.More(MoreContext.ListContext),
            Screen.More(MoreContext.NoteContext("n", null)),
            Screen.Remind("n", null),
            Screen.Settings,
        )

        assertTrue(screens.all { it.saveKey().isNotBlank() })
    }
}
