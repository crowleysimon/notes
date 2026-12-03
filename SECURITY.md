# Security policy

## Supported versions

Fixes are applied to the `main` branch. There are no maintained release branches.

## Reporting a vulnerability

Please report security issues privately through GitHub's
[security advisories](../../security/advisories/new) for this repository rather than
opening a public issue. Include the app version, device and Android version, and steps
to reproduce.

## Scope

Notes has no accounts, no analytics, no tracking, and no outbound network requests of
its own (`android:usesCleartextTraffic="false"`). `app/src/main/AndroidManifest.xml`
declares `RECORD_AUDIO`, `POST_NOTIFICATIONS`, `SCHEDULE_EXACT_ALARM`, and
`RECEIVE_BOOT_COMPLETED`, and declares no `INTERNET` permission, though
`sentry-android` merges `INTERNET` into the final APK manifest.

Areas worth scrutinising include:

- **Local notes & backup policy (`NotesDatabase`, `backup_rules.xml`,
  `data_extraction_rules.xml`)**: `android:allowBackup="true"` is configured so the
  local Room database and DataStore preferences are included in Android Auto Backup
  and device transfer, alongside manual JSON/Markdown export via Android's document
  picker (`CreateDocument`).
- **Incoming note intents (`IncomingNoteIntent`, `MainActivity`)**: `MainActivity`
  accepts `ACTION_SEND` (`text/plain`) and `ACTION_VIEW` (`content://` and `file://`
  for `text/plain` and `text/markdown`); external URI reads are bounded to 128 KiB
  (`MAX_VIEW_BYTES`) and unsupported types are ignored.
- **Status provider (`NotesStatusProvider`)**: exported read-only `ContentProvider` at
  `content://com.crowleysimon.notes.status/summary` exposing only the next active or
  overdue reminder summary for Launcher (`insert`, `update`, and `delete` throw
  `UnsupportedOperationException`).
- **Reminder receivers (`ReminderReceiver`, `BootReceiver`,
  `ExactAlarmPermissionReceiver`)**: non-exported (`exported="false"`) receivers
  handling local alarms, boot/time-zone re-arming, and notification actions.
- **Optional release crash reporting (`sentry-android-gradle`)**: release builds only
  (skipped when `FLAG_DEBUGGABLE` is set), crash/ANR/app-start timing only
  (`isEnableAutoSessionTracking = false`, bytecode tracing instrumentation and auto
  installations disabled). `sentry.dsn` and mapping upload credentials (`sentry.org`,
  `sentry.authToken`) are read from gitignored `local.properties` or Gradle properties
  and never committed; an empty `sentry.dsn` leaves Sentry disabled.
