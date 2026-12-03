package com.crowleysimon.notes

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.XmlResourceParser
import androidx.test.core.app.ApplicationProvider
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The app's backup policy as the platform reads it: the real merged manifest's
 * `allowBackup` flag plus the real rule resources. `README.md:22-26` states Auto
 * Backup is deliberately enabled so the notes database is included; the rule files
 * are the untouched AOSP stubs (TODO comments, nothing include/exclude), and an
 * absent rule means the mode is fully enabled for all content except no-backup and
 * cache, so the database is included in both cloud backup and device transfer.
 *
 * The test pins exactly that: any `<exclude domain="database">` or a dropped
 * `allowBackup` changes what the OS would upload, and the assertions here fail.
 * The stub TODO text is a documentation smell, not a behavioural one — it is
 * reported in the pass, not "fixed" silently.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class BackupRulesFlowTest {
    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    @Test
    fun `auto backup is enabled and no transfer mode excludes app data`() {
        val context: Context = ApplicationProvider.getApplicationContext<Application>()
        val appInfo = context.packageManager.getApplicationInfo(context.packageName, 0)
        assertTrue(
            "allowBackup must be enabled for the README's stated database backup",
            appInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP != 0,
        )

        // Android 11- and Android 12+ rules both ride the manifest; with no
        // include/exclude the default is full inclusion, so the database is in.
        val legacy = elementNames(context, R.xml.backup_rules)
        assertFalse(
            "no domain may be excluded from full backup, found $legacy",
            legacy.contains("exclude"),
        )
        assertFalse(
            "an explicit include would narrow backup to only that data, found $legacy",
            legacy.contains("include"),
        )

        val extraction = elementNames(context, R.xml.data_extraction_rules)
        assertFalse(
            "no domain may be excluded from cloud backup or device transfer, found $extraction",
            extraction.contains("exclude"),
        )
        assertFalse(
            "an explicit include would narrow transfer to only that data, found $extraction",
            extraction.contains("include"),
        )
    }

    /** Every element name in an XML resource, through the real resource parser. */
    private fun elementNames(context: Context, resourceId: Int): List<String> {
        val parser: XmlResourceParser = context.resources.getXml(resourceId)
        val names = mutableListOf<String>()
        var event = parser.eventType
        while (event != XmlResourceParser.END_DOCUMENT) {
            if (event == XmlResourceParser.START_TAG) names += parser.name
            event = parser.next()
        }
        return names
    }
}
