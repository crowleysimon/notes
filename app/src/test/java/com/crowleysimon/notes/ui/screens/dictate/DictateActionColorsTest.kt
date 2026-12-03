package com.crowleysimon.notes.ui.screens.dictate

import androidx.compose.ui.graphics.Color
import com.crowleysimon.notes.ui.theme.notesColorScheme
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The action rows used to paint the unselected label `onSurface` over the
 * default primary Button container. In the dark Notes scheme that pair is
 * 1.24:1, so Discard read as an empty yellow button. Both states must now use
 * a container/content pair that stays readable, and the selected button must
 * carry a visible (non-transparent) selection ring.
 */
@RunWith(RobolectricTestRunner::class)
class DictateActionColorsTest {
    @Test
    fun `selected and unselected action colours stay readable in both schemes`() {
        listOf(false, true).forEach { dark ->
            val scheme = notesColorScheme(dark)
            val selected = dictateActionColors(selected = true, scheme)
            val unselected = dictateActionColors(selected = false, scheme)

            assertTrue(
                "selected label must be readable (dark=$dark)",
                contrast(selected.content, selected.container) >= 4.5,
            )
            assertTrue(
                "unselected label must be readable (dark=$dark)",
                contrast(unselected.content, unselected.container) >= 4.5,
            )
            assertTrue(
                "the selected button needs a visible 2 dp ring (dark=$dark)",
                contrast(selected.border, selected.container) >= 3.0,
            )
            assertTrue("the selection ring must not be transparent", selected.border.alpha > 0f)
            assertNotEquals(
                "selected and unselected must not share a container (dark=$dark)",
                selected.container,
                unselected.container,
            )
        }
    }

    private fun contrast(a: Color, b: Color): Double {
        val first = luminance(a)
        val second = luminance(b)
        return (max(first, second) + 0.05) / (min(first, second) + 0.05)
    }

    private fun luminance(color: Color): Double {
        fun channel(value: Float): Double {
            val channel = value.toDouble()
            return if (channel <= 0.03928) {
                channel / 12.92
            } else {
                ((channel + 0.055) / 1.055).pow(2.4)
            }
        }
        return 0.2126 * channel(color.red) +
            0.7152 * channel(color.green) +
            0.0722 * channel(color.blue)
    }
}
