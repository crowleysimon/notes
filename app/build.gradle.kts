import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.baselineprofile)
    alias(libs.plugins.sentry.android.gradle)
}

val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

// Sentry account details sit in local.properties next to sdk.dir, so nothing
// credential-shaped is committed. A fresh checkout has none of them, which is
// fine: an empty DSN leaves the SDK disabled rather than failing the build.
val sentryProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

// Values resolve from local.properties first (per-repo: the DSN), then from
// Gradle properties - so the org slug and auth token are declared once in
// ~/.gradle/gradle.properties instead of eight times over.
fun sentryProperty(key: String): String =
    sentryProperties.getProperty(key)?.takeIf { it.isNotBlank() }
        ?: (findProperty(key) as? String)?.takeIf { it.isNotBlank() }
        ?: ""

android {
    namespace = "com.crowleysimon.notes"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.crowleysimon.notes"
        minSdk = 34
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
        manifestPlaceholders["sentryDsn"] = sentryProperty("sentry.dsn")
    }

    signingConfigs {
        create("release") {
            if (keystoreProperties.isNotEmpty()) {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }
    sourceSets {
        getByName("androidTest").assets.srcDir("schemas")
        // Robolectric uses the Android variant's instrumentation and merged assets.
        // Keep the real exported schema fixtures in debug/test only, out of release.
        getByName("debug").assets.srcDir("schemas")
    }
    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            if (keystoreProperties.isNotEmpty()) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles("proguard-rules.pro")
            optimization {
                enable = true
            }
        }
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            isDebuggable = false
        }
        maybeCreate("nonMinifiedRelease").apply {
            initWith(getByName("release"))
            optimization {
                enable = false
            }
            isDebuggable = false
            isProfileable = true
            matchingFallbacks += listOf("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
    defaultConfig {
        // KSP writes one versioned, reviewable schema per application variant.
        javaCompileOptions {
            annotationProcessorOptions.argument("room.schemaLocation", "$projectDir/schemas")
        }
    }
    lint {
        abortOnError = true
        warningsAsErrors = false
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
    defaultConfig {
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        testInstrumentationRunnerArguments["migration_test_helper_classname"] =
            "com.crowleysimon.notes.ArchitecturePersistenceTest"
    }
}

androidComponents {
    beforeVariants { variantBuilder ->
        variantBuilder.androidTest.enable = false
    }
}

// Mapping upload is the plugin's only job here: it is what turns R8's
// `a.b.c.a(:12)` frames back into real names. It is skipped unless both
// credentials are present, so a checkout without them still builds a release.
val hasSentryCredentials = listOf("sentry.org", "sentry.authToken")
    .all { sentryProperty(it).isNotBlank() }
if (!hasSentryCredentials) {
    logger.warn(
        "Sentry: sentry.org/sentry.authToken not set in local.properties or Gradle properties; " +
            "skipping R8 mapping upload, so release stack traces will be obfuscated."
    )
}

sentry {
    org = sentryProperty("sentry.org")
    projectName = "notes"
    authToken = sentryProperty("sentry.authToken")
    autoUploadProguardMapping = hasSentryCredentials

    // Crash reporting, ANR detection and app-start timing only. Bytecode
    // instrumentation is off, so no database, file I/O, OkHttp or Compose
    // spans are woven in - app start is measured by the SDK itself.
    tracingInstrumentation {
        enabled = false
    }

    // The SDK dependency is declared below. Left on, this would also drag in
    // the OkHttp, Timber and Fragment integrations and the spans they create.
    autoInstallation {
        enabled = false
    }
}

baselineProfile {
    saveInSrc = true
    mergeIntoMain = true
}

tasks.withType<Test>().configureEach {
    testLogging {
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}
dependencies {
    testImplementation(libs.family.ui)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    compileOnly(libs.family.ui)
    releaseImplementation(libs.family.ui)
    compileOnly(libs.errorprone.annotations)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.sentry.android)
    baselineProfile(project(":benchmark"))

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.hilt.android.testing)
    // hilt-android-testing pulls hilt-android in transitively, but a
    // @TestInstallIn module that resolves @ApplicationContext and friends
    // binds against error.NonExistentClass unless it is declared directly.
    testImplementation(libs.hilt.android)
    kspTest(libs.hilt.compiler)

    debugImplementation(libs.family.ui)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
