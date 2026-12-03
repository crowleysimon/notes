package com.crowleysimon.notes.ui.components

import com.crowleysimon.family.ui.input.numberedLabel

import org.junit.Assert.assertEquals
import org.junit.Test

class NumberShortcutsTest {
    @Test
    fun `labels within the first nine are numbered from one`() {
        assertEquals("1 Remind me…", numberedLabel(0, "Remind me…"))
        assertEquals("9 Delete note", numberedLabel(8, "Delete note"))
    }

    @Test
    fun `labels past nine are left alone`() {
        assertEquals("Delete note", numberedLabel(9, "Delete note"))
    }
}
