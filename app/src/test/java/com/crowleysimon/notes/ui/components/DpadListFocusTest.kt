package com.crowleysimon.notes.ui.components

import com.crowleysimon.family.ui.components.DpadList

import androidx.compose.material3.Text
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DpadListFocusTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun setList(focusRequester: FocusRequester, autoFocus: Boolean) {
        composeRule.setContent {
            DpadList(
                items = listOf("one", "two"),
                keyOf = { it },
                selectedIndex = 0,
                onSelectedIndexChange = {},
                onConfirm = {},
                autoFocus = autoFocus,
                focusRequester = focusRequester,
            ) { item, focused ->
                Text(if (focused) "$item focused" else item)
            }
        }
    }

    @Test
    fun `the selected row is not drawn focused while the list is unfocused`() {
        setList(FocusRequester(), autoFocus = false)

        composeRule.onNodeWithText("one focused").assertDoesNotExist()
        composeRule.onNodeWithText("one").assertIsDisplayed()
    }

    @Test
    fun `the selected row is drawn focused once the list has focus`() {
        setList(FocusRequester(), autoFocus = true)

        composeRule.onNodeWithText("one focused").assertIsDisplayed()
    }

    @Test
    fun `a stale selected index does not crash on Up`() {
        var selected = 5
        composeRule.setContent {
            DpadList(
                items = listOf("a", "b"),
                keyOf = { it },
                selectedIndex = selected,
                onSelectedIndexChange = { selected = it },
                onConfirm = {},
            ) { item, _ -> Text(item) }
        }

        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionUp) }

        composeRule.runOnIdle { assertEquals(1, selected) }
    }
}
