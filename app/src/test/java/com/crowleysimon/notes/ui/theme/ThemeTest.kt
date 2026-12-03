package com.crowleysimon.notes.ui.theme

import androidx.compose.ui.graphics.Color
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ThemeTest {
    private fun luminance(color: Color): Double {
        fun channel(value: Float): Double {
            val v = value.toDouble()
            return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(color.red) +
            0.7152 * channel(color.green) +
            0.0722 * channel(color.blue)
    }

    private fun contrast(a: Color, b: Color): Double {
        val lighter = max(luminance(a), luminance(b))
        val darker = min(luminance(a), luminance(b))
        return (lighter + 0.05) / (darker + 0.05)
    }

    @Test
    fun `notesColorScheme selects the scheme for the theme`() {
        assertEquals(Color(0xFFFFD166), notesColorScheme(darkTheme = true).primary)
        assertEquals(Color(0xFF945E00), notesColorScheme(darkTheme = false).primary)
    }

    @Test
    fun `dark scheme meets contrast targets`() {
        val scheme = notesColorScheme(darkTheme = true)
        assertTrue(contrast(scheme.onSurface, scheme.background) >= 4.5)
        assertTrue(contrast(scheme.onSurfaceVariant, scheme.background) >= 4.5)
        assertTrue(contrast(scheme.onPrimary, scheme.primary) >= 4.5)
        assertTrue(contrast(scheme.onError, scheme.error) >= 4.5)
        assertTrue(contrast(notesAccents(darkTheme = true).success, scheme.background) >= 4.5)
        assertTrue(contrast(scheme.primary, scheme.surfaceContainerHigh) >= 3.0)
    }

    @Test
    fun `light scheme meets contrast targets`() {
        val scheme = notesColorScheme(darkTheme = false)
        assertTrue(contrast(scheme.onSurface, scheme.background) >= 4.5)
        assertTrue(contrast(scheme.onSurfaceVariant, scheme.background) >= 4.5)
        assertTrue(contrast(scheme.onPrimary, scheme.primary) >= 4.5)
        assertTrue(contrast(scheme.onError, scheme.error) >= 4.5)
        assertTrue(contrast(notesAccents(darkTheme = false).success, scheme.background) >= 4.5)
        assertTrue(contrast(scheme.primary, scheme.surfaceContainerHigh) >= 3.0)
    }
}
