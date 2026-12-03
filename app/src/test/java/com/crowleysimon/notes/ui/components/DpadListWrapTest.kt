package com.crowleysimon.notes.ui.components

import com.crowleysimon.family.ui.components.DpadList

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DpadListWrapTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun setList(
        items: List<String>,
        wrapUp: Boolean = true,
        selectable: (String) -> Boolean = { true },
        onVerticalMove: ((index: Int, down: Boolean) -> Boolean)? = null,
    ) {
        composeRule.setContent {
            var selected by remember { mutableIntStateOf(0) }
            DpadList(
                items = items,
                keyOf = { it },
                selectedIndex = selected,
                onSelectedIndexChange = { selected = it },
                onConfirm = {},
                wrapUp = wrapUp,
                isSelectable = selectable,
                onVerticalMove = onVerticalMove,
            ) { item, focused ->
                Text(if (focused) "$item focused" else item)
            }
        }
    }

    private fun press(key: Key) {
        composeRule.onRoot().performKeyInput { pressKey(key) }
    }

    @Test
    fun `down at the last row wraps to the first`() {
        setList(listOf("a", "b", "c"))

        press(Key.DirectionDown)
        press(Key.DirectionDown)
        press(Key.DirectionDown)

        composeRule.onNodeWithText("a focused").assertIsDisplayed()
    }

    @Test
    fun `up at the first row wraps to the last`() {
        setList(listOf("a", "b", "c"))

        press(Key.DirectionUp)

        composeRule.onNodeWithText("c focused").assertIsDisplayed()
    }

    @Test
    fun `up at the first row does not wrap when wrapUp is false`() {
        setList(listOf("a", "b", "c"), wrapUp = false)

        press(Key.DirectionUp)

        composeRule.onNodeWithText("a focused").assertIsDisplayed()
        composeRule.onNodeWithText("c focused").assertDoesNotExist()
    }

    @Test
    fun `up at the first row moves to the control above when the hook handles it`() {
        var fieldFocused = false
        setList(
            listOf("a", "b", "c"),
            onVerticalMove = { index, down ->
                if (!down && index == 0) {
                    fieldFocused = true
                    true
                } else {
                    false
                }
            },
        )

        press(Key.DirectionUp)

        assert(fieldFocused)
    }

    @Test
    fun `down wraps past a non-selectable last row`() {
        setList(listOf("a", "b", "c"), selectable = { it != "c" })

        press(Key.DirectionDown)
        press(Key.DirectionDown)

        composeRule.onNodeWithText("a focused").assertIsDisplayed()
    }

    @Test
    fun `up wraps past a non-selectable first row`() {
        setList(listOf("a", "b", "c"), selectable = { it != "a" })

        press(Key.DirectionUp)

        composeRule.onNodeWithText("c focused").assertIsDisplayed()
    }

    @Test
    fun `a single row list does not crash on wrap`() {
        setList(listOf("a"))

        press(Key.DirectionDown)
        press(Key.DirectionUp)

        composeRule.onNodeWithText("a focused").assertIsDisplayed()
    }

    @Test
    fun `an empty list does not crash on wrap`() {
        setList(emptyList())

        press(Key.DirectionDown)
        press(Key.DirectionUp)
    }
}
