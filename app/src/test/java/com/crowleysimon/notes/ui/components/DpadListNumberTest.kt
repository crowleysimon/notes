package com.crowleysimon.notes.ui.components

import androidx.compose.material3.Text
import androidx.compose.ui.input.key.Key
import com.crowleysimon.family.ui.components.DpadList
import com.crowleysimon.notes.testing.robots.ComposeRobotHost
import com.crowleysimon.notes.testing.robots.DpadListNumberRobot
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner


@RunWith(RobolectricTestRunner::class)
class DpadListNumberTest {
    @get:Rule
    val host = ComposeRobotHost()
    private val robot = DpadListNumberRobot(host)

    @Test
    fun `number keys confirm only the numbered items`() {
        val confirmed = mutableListOf<String>()
        robot.setContent {
            DpadList(
                items = listOf("one", "two", "three"),
                keyOf = { it },
                selectedIndex = 0,
                onSelectedIndexChange = {},
                onConfirm = { confirmed += it },
                numberedItems = 2,
            ) { item, _ -> Text(item) }
        }

        robot.pressKey(Key.One)
        robot.pressKey(Key.Two)
        robot.pressKey(Key.Three)

        assertEquals(listOf("one", "two"), confirmed)
    }
}
