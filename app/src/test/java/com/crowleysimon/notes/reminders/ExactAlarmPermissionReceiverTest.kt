package com.crowleysimon.notes.reminders

import com.crowleysimon.notes.testing.FakeReminderScheduler
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExactAlarmPermissionReceiverTest {
    @Test
    fun `re-arms reminders when the exact alarm permission is granted`() = runTest {
        val scheduler = FakeReminderScheduler()
        val receiver = ExactAlarmPermissionReceiver().apply { this.scheduler = scheduler }

        receiver.handle()

        assertEquals(1, scheduler.rescheduleAllCalls)
    }
}
