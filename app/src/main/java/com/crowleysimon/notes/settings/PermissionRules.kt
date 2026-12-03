package com.crowleysimon.notes.settings

/**
 * The first launch asks for POST_NOTIFICATIONS once (guidelines §7); afterwards the
 * Settings row owns the grant, so a denial is not re-prompted every start.
 */
fun shouldRequestNotificationPermission(granted: Boolean, alreadyRequested: Boolean): Boolean =
    !granted && !alreadyRequested
