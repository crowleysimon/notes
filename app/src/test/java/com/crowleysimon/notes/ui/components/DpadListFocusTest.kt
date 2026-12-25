package com.crowleysimon.notes.ui.components

import androidx.compose.material3.Text
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import com.crowleysimon.family.ui.components.DpadList
import com.crowleysimon.notes.testing.robots.ComposeRobotHost
import com.crowleysimon.notes.testing.robots.DpadListRobot
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner


@RunWith(RobolectricTestRunner::class)
class DpadListFocusTest {
    @get:Rule
    val host = ComposeRobotHost()
    private val robot = DpadListRobot(host)

    private fun setList(focusRequester: FocusRequester, autoFocus: Boolean) {
        robot.setContent {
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

        robot.onNodeWithText("one focused").assertDoesNotExist()
        robot.onNodeWithText("one").assertIsDisplayed()
    }

    @Test
    fun `the selected row is drawn focused once the list has focus`() {
        setList(FocusRequester(), autoFocus = true)

        robot.onNodeWithText("one focused").assertIsDisplayed()
    }

    @Test
    fun `a stale selected index does not crash on Up`() {
        var selected = 5
        robot.setContent {
            DpadList(
                items = listOf("a", "b"),
                keyOf = { it },
                selectedIndex = selected,
                onSelectedIndexChange = { selected = it },
                onConfirm = {},
            ) { item, _ -> Text(item) }
        }

        robot.pressKey(Key.DirectionUp)

        robot.runOnIdle { assertEquals(1, selected) }
    }
}
