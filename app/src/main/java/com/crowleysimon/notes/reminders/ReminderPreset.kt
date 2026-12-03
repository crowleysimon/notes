package com.crowleysimon.notes.reminders

import java.time.ZonedDateTime

sealed interface ReminderPreset {
    fun resolve(now: ZonedDateTime): ZonedDateTime?

    data object InOneHour : ReminderPreset {
        override fun resolve(now: ZonedDateTime): ZonedDateTime = now.plusHours(1)
    }

    data object Tonight : ReminderPreset {
        override fun resolve(now: ZonedDateTime): ZonedDateTime {
            val six = now.toLocalDate().atTime(18, 0).atZone(now.zone)
            return if (now.isBefore(six)) six else six.plusDays(1)
        }
    }

    data object TomorrowMorning : ReminderPreset {
        override fun resolve(now: ZonedDateTime): ZonedDateTime =
            now.toLocalDate().plusDays(1).atTime(9, 0).atZone(now.zone)
    }

    data object Custom : ReminderPreset {
        override fun resolve(now: ZonedDateTime): ZonedDateTime? = null
    }
}

val reminderPresets: List<ReminderPreset> = listOf(
    ReminderPreset.InOneHour,
    ReminderPreset.Tonight,
    ReminderPreset.TomorrowMorning,
    ReminderPreset.Custom,
)
