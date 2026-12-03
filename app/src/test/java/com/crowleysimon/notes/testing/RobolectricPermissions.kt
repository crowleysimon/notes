package com.crowleysimon.notes.testing

import android.Manifest
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.robolectric.Shadows.shadowOf

/**
 * Robolectric denies runtime permissions by default, so tests that post reminder
 * notifications must grant POST_NOTIFICATIONS explicitly.
 */
fun grantPostNotifications() {
    shadowOf(ApplicationProvider.getApplicationContext<Application>())
        .grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
}
