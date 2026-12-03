package com.crowleysimon.notes.ui.screens.licences

enum class LicenceKind(
    val id: String,
    val label: String,
    val assetPath: String,
) {
    APACHE_2("apache-2.0", "Apache License 2.0", "licenses/apache-2.0.txt"),
    MIT("mit", "MIT License", "licenses/mit.txt"),
    EPL_1("epl-1.0", "Eclipse Public License 1.0", "licenses/epl-1.0.txt"),
    ;

    companion object {
        fun fromId(id: String): LicenceKind? = entries.firstOrNull { it.id == id }
    }
}

data class LicenceEntry(
    val name: String,
    val licence: LicenceKind,
    val url: String,
    val coordinates: List<String>,
)

/**
 * The libraries that ship with the app, with the licence declared in each library's
 * published metadata. [coordinates] are the `group:name` keys from
 * `gradle/libs.versions.toml`; LicenceNotesTest fails if a declared library is not
 * covered here, so this list cannot drift from the build.
 */
val LICENCE_ENTRIES: List<LicenceEntry> = listOf(
    LicenceEntry(
        name = "AndroidX Core, Lifecycle & DataStore",
        licence = LicenceKind.APACHE_2,
        url = "https://github.com/androidx/androidx",
        coordinates = listOf(
            "androidx.core:core-ktx",
            "androidx.activity:activity-compose",
            "androidx.lifecycle:lifecycle-runtime-ktx",
            "androidx.lifecycle:lifecycle-runtime-compose",
            "androidx.lifecycle:lifecycle-viewmodel-compose",
            "androidx.datastore:datastore-preferences",
            "androidx.profileinstaller:profileinstaller",
        ),
    ),
    LicenceEntry(
        name = "Jetpack Compose",
        licence = LicenceKind.APACHE_2,
        url = "https://github.com/androidx/androidx",
        coordinates = listOf(
            "androidx.compose:compose-bom",
            "androidx.compose.ui:ui",
            "androidx.compose.ui:ui-graphics",
            "androidx.compose.ui:ui-tooling",
            "androidx.compose.ui:ui-tooling-preview",
            "androidx.compose.ui:ui-test-manifest",
            "androidx.compose.ui:ui-test-junit4",
            "androidx.compose.material3:material3",
        ),
    ),
    LicenceEntry(
        name = "AndroidX Room",
        licence = LicenceKind.APACHE_2,
        url = "https://github.com/androidx/androidx",
        coordinates = listOf(
            "androidx.room:room-runtime",
            "androidx.room:room-ktx",
            "androidx.room:room-compiler",
            "androidx.room:room-testing",
        ),
    ),
    LicenceEntry(
        name = "AndroidX Hilt",
        licence = LicenceKind.APACHE_2,
        url = "https://github.com/androidx/androidx",
        coordinates = listOf("androidx.hilt:hilt-lifecycle-viewmodel-compose"),
    ),
    LicenceEntry(
        name = "AndroidX Test",
        licence = LicenceKind.APACHE_2,
        url = "https://github.com/androidx/androidx",
        coordinates = listOf(
            "androidx.test:core",
            "androidx.test.ext:junit",
            "androidx.test.espresso:espresso-core",
        ),
    ),
    LicenceEntry(
        name = "AndroidX Benchmark",
        licence = LicenceKind.APACHE_2,
        url = "https://github.com/androidx/androidx",
        coordinates = listOf(
            "androidx.benchmark:benchmark-macro-junit4",
            "androidx.test.uiautomator:uiautomator",
        ),
    ),
    LicenceEntry(
        name = "Dagger & Hilt",
        licence = LicenceKind.APACHE_2,
        url = "https://github.com/google/dagger",
        coordinates = listOf(
            "com.google.dagger:hilt-android",
            "com.google.dagger:hilt-compiler",
            "com.google.dagger:hilt-android-testing",
        ),
    ),
    LicenceEntry(
        name = "Error Prone annotations",
        licence = LicenceKind.APACHE_2,
        url = "https://github.com/google/error-prone",
        coordinates = listOf("com.google.errorprone:error_prone_annotations"),
    ),
    LicenceEntry(
        name = "Sentry Android SDK",
        licence = LicenceKind.MIT,
        url = "https://github.com/getsentry/sentry-java",
        coordinates = listOf("io.sentry:sentry-android"),
    ),
    LicenceEntry(
        name = "Kotlin & KotlinX",
        licence = LicenceKind.APACHE_2,
        url = "https://github.com/Kotlin",
        coordinates = listOf("org.jetbrains.kotlinx:kotlinx-coroutines-test"),
    ),
    LicenceEntry(
        name = "Robolectric",
        licence = LicenceKind.MIT,
        url = "https://github.com/robolectric/robolectric",
        coordinates = listOf("org.robolectric:robolectric"),
    ),
    LicenceEntry(
        name = "JUnit 4",
        licence = LicenceKind.EPL_1,
        url = "https://github.com/junit-team/junit4",
        coordinates = listOf("junit:junit"),
    ),
)
