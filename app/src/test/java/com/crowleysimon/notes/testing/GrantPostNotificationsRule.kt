package com.crowleysimon.notes.testing

import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * Grants `POST_NOTIFICATIONS` before the compose rule launches `MainActivity`.
 *
 * Robolectric denies runtime permissions by default, so without this the activity
 * asks at first launch (SET-15). That ask is never answered in a test, and the
 * platform allows only one outstanding permission request per activity: a later
 * request from a screen under test is then dispatched straight back as an empty
 * result instead of starting the platform request intent, which is a harness
 * artifact, not the behaviour under test. Use this rule in any class that itself
 * asserts a screen's permission request, and deny the permission inside the test
 * body where the screen must see it off.
 *
 * Order it before `HiltAndroidRule` (`@get:Rule(order = -1)`).
 */
class GrantPostNotificationsRule : TestRule {
    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                grantPostNotifications()
                base.evaluate()
            }
        }
}
