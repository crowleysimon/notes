<div align="center">

# Notes

Voice-first local notes and checklists for compact Android keypad phones.

[![CI](https://github.com/crowleysimon/notes/actions/workflows/ci.yml/badge.svg)](https://github.com/crowleysimon/notes/actions/workflows/ci.yml)
![Android 14+](https://img.shields.io/badge/Android-14%2B-3DDC84?logo=android&logoColor=white)
![Kotlin · Jetpack Compose](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white)
[![License: Apache 2.0](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)

</div>

<p align="center"><img src="docs/screenshots/list-light.png" width="240" alt="Notes list in light theme" />&nbsp;&nbsp;<img src="docs/screenshots/note-dark.png" width="240" alt="Open note view in dark theme" /></p>

Notes is built for capturing thoughts quickly on compact Android keypad phones (such as the Doov R77 Pro and Qin F25) without hunting through tiny menus. Press Call from the list to start dictating right away — your note saves before confirmation so nothing is lost — or step through checklists, reminders, and search with the D-pad, `#`, and `*`. Touch still works whenever you want it, while every screen stays 100% usable with the physical keypad alone.

## Highlights

- **Instant voice capture** — pressing Call from the note list starts speech dictation; the note is saved before confirmation so nothing is lost.
- **Checklists** — dictate checklist items (one item per utterance), toggle items with OK, and set per-item reminders.
- **Reminders** — note- and item-level alarms with Snooze / Mark done notification actions, re-armed across reboot, clock/time-zone changes, and exact-alarm grants.
- **Find** — instant search across note bodies and checklist items (`#`).
- **Incoming shares & cross-app status** — accepts incoming `ACTION_SEND` (`text/plain`) and `ACTION_VIEW` (`text/plain`, `text/markdown`) intents, and exposes a read-only reminder summary provider (`content://com.crowleysimon.notes.status/summary`) for [Launcher](https://github.com/crowleysimon/launcher).
- **Export & settings** — export notes to versioned JSON or Markdown via the system file picker, view permission status, and configure theme and hint-bar style (following shared Panel preferences unless overridden locally, with **Follow family** reset).

## Keypad controls

| Screen | Key | Action |
|---|---|---|
| Note list | `Call` | Start voice dictation for a new note |
| Note list | `#` | Open Find |
| Note list | `*` | Open More menu (New text note, New checklist, Settings) |
| Note detail | `Call` | Edit note (or dictate more items on a checklist) |
| Note detail | `*` / `#` | Open More menu / Find |
| Text editor | `Down` / `OK` | Move to Save button / save and close |
| Text editor | `Back` | Erase character in field (or close when Save is focused) |

## Privacy & permissions

- **No accounts, no analytics, no tracking, and no outbound network requests of its own** (`android:usesCleartextTraffic="false"` in `app/src/main/AndroidManifest.xml`).
- **On-device storage & backup.** Notes and checklist items are stored in a local Room database. `android:allowBackup="true"` is enabled deliberately so Android backs up the notes database and preferences; manual JSON/Markdown export uses Android's system file picker.
- **Permissions.** `app/src/main/AndroidManifest.xml` declares `RECORD_AUDIO` (for speech dictation), `POST_NOTIFICATIONS`, `SCHEDULE_EXACT_ALARM`, and `RECEIVE_BOOT_COMPLETED` (for reminders). It declares no `INTERNET` permission, though `sentry-android` merges `INTERNET` into the final APK manifest for optional release crash reporting.
- **Optional release crash reporting.** Release builds support optional Sentry crash, ANR, and app-start reporting configured via gitignored `local.properties` (`sentry.dsn`), disabled by default when left empty (and skipped in debug builds; auto-session tracking and bytecode tracing instrumentation are disabled).

## Building from source

Requires JDK 21 and Android SDK (`minSdk` 34, `compileSdk` 37.1, `targetSdk` 37).

Clone [`crowleysimon/family-ui`](https://github.com/crowleysimon/family-ui) next to this repository (`../family-ui`), or pass `-PfamilyUiDir=/path/to/family-ui` / set `FAMILY_UI_DIR`:

```sh
git clone https://github.com/crowleysimon/family-ui.git
git clone https://github.com/crowleysimon/notes.git
cd notes
```

Create a gitignored `local.properties` with `sdk.dir=/path/to/Android/Sdk` if `ANDROID_HOME` is not set. To enable release APK signing, copy `keystore.properties.example` to `keystore.properties` (gitignored) and point it at your keystore; without `keystore.properties`, `:app:assembleRelease` produces an unsigned release APK.

Run Android Lint and Robolectric unit tests as **separate** Gradle invocations (co-running K2 FIR lint analysis with test sources can intermittently crash):

```sh
./gradlew :app:lintDebug --console=plain
./gradlew :app:testDebugUnitTest --console=plain
./gradlew :app:assembleDebug --console=plain
./gradlew :benchmark:assemble --console=plain
```

`gradlew` applies `gradle/family-ui-isolation.init.gradle` so `family-ui` included-build outputs stay isolated under `.gradle/family-ui-build/`. Baseline and startup profiles are stored under `app/src/main/generated/baselineProfiles/` and exercised via `:benchmark`.

## Project layout

```text
app/src/main/java/com/crowleysimon/notes/
├── NotesApplication.kt       Application entry point and release-only Sentry init
├── IncomingNoteIntent.kt     Incoming ACTION_SEND / ACTION_VIEW draft parser
├── MainActivity.kt           Single activity, key dispatch, and intent handling
├── data/                     Room entities, DAO, database, repository, JSON/Markdown export
├── di/                       Hilt modules
├── reminders/                AlarmManager scheduler, receivers, and notification actions
├── settings/                 DataStore settings store and shared FamilyPreferences bridge
├── status/                   NotesStatusProvider (read-only status provider for Launcher)
├── ui/                       NotesRoot, Navigator/AppController, theme, and screens
└── voice/                    Continuous speech recognition bridge
benchmark/                    Macrobenchmark and baseline profile generator
```

## Part of the keypad suite

Built for compact Android keypad phones (such as the Doov R77 Pro and Qin F25) — touch still works when you want it, but every screen is designed to be 100% usable with the physical keypad alone. All twelve apps share [`family-ui`](https://github.com/crowleysimon/family-ui):

- [Browser](https://github.com/crowleysimon/browser) — WebView browser with host ad-blocking & reader mode
- [Clock](https://github.com/crowleysimon/clock) — Alarms, timers, and stopwatch
- [Contacts](https://github.com/crowleysimon/contacts) — System address book with T9 search
- [Files](https://github.com/crowleysimon/files) — Local file manager and document picker
- [Gallery](https://github.com/crowleysimon/gallery) — Local photo and video gallery
- [Games](https://github.com/crowleysimon/games) — Offline keypad games shelf (Sudoku, 2048)
- [Launcher](https://github.com/crowleysimon/launcher) — 9-slot home screen launcher
- [Notes](https://github.com/crowleysimon/notes) — Voice-first local notes and checklists
- [Panel](https://github.com/crowleysimon/panel) — Notification & quick-settings panel
- [Podcasts](https://github.com/crowleysimon/podcasts) — Offline-capable podcast player
- [RSS](https://github.com/crowleysimon/rss) — Local RSS/Atom feed reader
- [Weather](https://github.com/crowleysimon/weather) — Local-first forecasts and radar

## License

Licensed under the [Apache License 2.0](LICENSE).

- [CONTRIBUTING.md](CONTRIBUTING.md)
- [SECURITY.md](SECURITY.md)
- [THIRD_PARTY.md](THIRD_PARTY.md)
