package com.crowleysimon.notes.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppControllerTest {
    @Test
    fun `override set by owner handles keys instead of default routing`() {
        val navigator = Navigator()
        val controller = AppController(navigator)
        val owner = Any()
        val handled = mutableListOf<HardwareKey>()
        controller.setKeyOverride(owner) { key ->
            handled += key
            true
        }

        controller.handleKey(HardwareKey.Call)

        assertEquals(listOf(HardwareKey.Call), handled)
        assertEquals(Screen.List, navigator.current)
    }

    @Test
    fun `clear from older owner does not remove newer owner's handler`() {
        val navigator = Navigator()
        val controller = AppController(navigator)
        val ownerA = Any()
        val ownerB = Any()
        var aHandled = false
        var bHandled = false
        controller.setKeyOverride(ownerA) {
            aHandled = true
            true
        }
        controller.setKeyOverride(ownerB) {
            bHandled = true
            true
        }

        controller.clearKeyOverride(ownerA)
        controller.handleKey(HardwareKey.Star)

        assertFalse(aHandled)
        assertTrue(bHandled)
        assertEquals(Screen.List, navigator.current)
    }

    @Test
    fun `clear from newest owner restores default routing`() {
        val navigator = Navigator()
        val controller = AppController(navigator)
        val ownerA = Any()
        val ownerB = Any()
        controller.setKeyOverride(ownerA) { true }
        controller.setKeyOverride(ownerB) { true }
        controller.clearKeyOverride(ownerA)
        controller.clearKeyOverride(ownerB)

        controller.handleKey(HardwareKey.Call)

        assertEquals(Screen.Dictate(null), navigator.current)
    }
}
