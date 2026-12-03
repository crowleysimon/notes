package com.crowleysimon.notes.ui.components

import com.crowleysimon.family.ui.components.DpadList

import androidx.compose.material3.Text
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DpadListNumberTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `number keys confirm only the numbered items`() {
        val confirmed = mutableListOf<String>()
        composeRule.setContent {
            DpadList(
                items = listOf("one", "two", "three"),
                keyOf = { it },
                selectedIndex = 0,
                onSelectedIndexChange = {},
                onConfirm = { confirmed += it },
                numberedItems = 2,
            ) { item, _ -> Text(item) }
        }

        composeRule.onRoot().performKeyInput { pressKey(Key.One) }
        composeRule.onRoot().performKeyInput { pressKey(Key.Two) }
        composeRule.onRoot().performKeyInput { pressKey(Key.Three) }

        assertEquals(listOf("one", "two"), confirmed)
    }
}
