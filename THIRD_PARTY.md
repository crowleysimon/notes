# Third-party software

This project depends on the following open-source software. Licences are as declared
in each library's published metadata. Full licence texts are distributed with the
libraries and shipped under `app/src/main/assets/licenses/` (viewable under
**Settings → Licences** and verified against `gradle/libs.versions.toml` by
`LicenceNotesTest`).

## Apache License 2.0

- `family-ui` — shared keypad-first Compose components, theme, icons, and contracts
  (<https://github.com/crowleysimon/family-ui>)
- AndroidX: `core-ktx`, `activity-compose`, `lifecycle-runtime-ktx`,
  `lifecycle-runtime-compose`, `lifecycle-viewmodel-compose`, Compose UI / Graphics /
  Material 3 (via `compose-bom`), Room (`room-runtime`, `room-ktx`, `room-compiler`,
  `room-testing`), DataStore (`datastore-preferences`), `androidx.hilt`
  (`hilt-lifecycle-viewmodel-compose`), `profileinstaller`, `benchmark-macro-junit4`,
  `uiautomator`, and AndroidX Test (`androidx.test:core`, `androidx.test.ext:junit`,
  `androidx.test.espresso:espresso-core`)
- Dagger / Hilt (<https://github.com/google/dagger>)
- Error Prone annotations (`com.google.errorprone:error_prone_annotations`)
- `kotlinx.coroutines` test library (<https://github.com/Kotlin/kotlinx.coroutines>)

## MIT License

- Sentry Android SDK (`io.sentry:sentry-android`) — optional release-build crash, ANR,
  and app-start reporting; ships native crash-handler libraries (`libsentry.so`,
  `libsentry-android.so`) (<https://github.com/getsentry/sentry-java>)
- Robolectric (<https://github.com/robolectric/robolectric>) — test only

## Eclipse Public License 1.0

- JUnit 4 (<https://github.com/junit-team/junit4>) — test only
