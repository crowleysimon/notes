package com.crowleysimon.notes.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigatorTest {
    @Test
    fun `starts at list without back`() {
        val navigator = Navigator()
        assertEquals(Screen.List, navigator.current)
        assertFalse(navigator.canGoBack)
        assertFalse(navigator.pop())
    }

    @Test
    fun `push and pop restore previous screen`() {
        val navigator = Navigator()
        navigator.push(Screen.Dictate(null))
        assertTrue(navigator.canGoBack)
        assertTrue(navigator.pop())
        assertEquals(Screen.List, navigator.current)
    }

    @Test
    fun `pushing the current screen again is ignored`() {
        val navigator = Navigator()
        navigator.push(Screen.Note("a"))

        navigator.push(Screen.Note("a"))
        assertTrue(navigator.pop())

        assertEquals(Screen.List, navigator.current)
    }

    @Test
    fun `popToRoot clears the stack`() {
        val navigator = Navigator()
        navigator.push(Screen.Note("a"))
        navigator.push(Screen.Edit("a"))
        navigator.popToRoot()
        assertEquals(Screen.List, navigator.current)
        assertFalse(navigator.canGoBack)
    }

    @Test
    fun `call from list opens dictation`() {
        val navigator = Navigator()
        val controller = AppController(navigator)
        controller.handleKey(HardwareKey.Call)
        assertEquals(Screen.Dictate(null), navigator.current)
    }

    @Test
    fun `star from note opens more for that note`() {
        val navigator = Navigator()
        val controller = AppController(navigator)
        navigator.push(Screen.Note("abc"))
        controller.handleKey(HardwareKey.Star)
        assertEquals(Screen.More(MoreContext.NoteContext("abc", null)), navigator.current)
    }

    @Test
    fun `pound from list opens find`() {
        val navigator = Navigator()
        val controller = AppController(navigator)
        controller.handleKey(HardwareKey.Pound)
        assertEquals(Screen.Find, navigator.current)
    }

    @Test
    fun `disabled shortcuts are ignored`() {
        val navigator = Navigator()
        val controller = AppController(navigator)
        controller.hardwareShortcutsEnabled = false
        controller.handleKey(HardwareKey.Call)
        assertEquals(Screen.List, navigator.current)
    }

    @Test
    fun `key override intercepts before default routing`() {
        val navigator = Navigator()
        val controller = AppController(navigator)
        val owner = Any()
        var intercepted = false
        controller.setKeyOverride(owner) { key ->
            intercepted = key == HardwareKey.Call
            intercepted
        }
        controller.handleKey(HardwareKey.Call)
        assertTrue(intercepted)
        assertEquals(Screen.List, navigator.current)
    }
}
