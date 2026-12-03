package com.crowleysimon.notes.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionRulesTest {
    @Test
    fun `asks on first launch when the permission is missing`() {
        assertTrue(shouldRequestNotificationPermission(granted = false, alreadyRequested = false))
    }

    @Test
    fun `does not ask again after a decision`() {
        assertFalse(shouldRequestNotificationPermission(granted = false, alreadyRequested = true))
        assertFalse(shouldRequestNotificationPermission(granted = true, alreadyRequested = false))
        assertFalse(shouldRequestNotificationPermission(granted = true, alreadyRequested = true))
    }
}
