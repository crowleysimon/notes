package com.crowleysimon.notes.ui

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.family.ui.components.FamilyHintBarStyle
import com.crowleysimon.family.ui.components.LocalFamilyHintBarStyle
import com.crowleysimon.notes.MainActivity
import com.crowleysimon.notes.R
import com.crowleysimon.notes.testing.GrantPostNotificationsRule
import com.crowleysimon.notes.testing.robots.HintBarRobot
import com.crowleysimon.notes.testing.robots.MainActivityHost
import com.crowleysimon.notes.ui.nav.AppController
import com.crowleysimon.notes.ui.nav.Navigator
import com.crowleysimon.notes.ui.theme.NotesTheme
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Edge-to-edge defect: the hint bar's rounded box sat above the navigation-bar
 * inset and the screen background showed through the strip below it. The root
 * now leaves the bottom inset to the hint bar, whose background owns it, so its
 * colour reaches the bottom of the screen.
 *
 * Falsified by padding the root's bottom again (or dropping the bar's inset
 * padding): the bottom row then renders the screen background and the colour
 * comparison fails.
 *
 * Hosted on the real [NotesRoot] starting on [com.crowleysimon.notes.ui.nav.Screen.List],
 * which always displays its non-obvious hardware hints (`Call · New`, `# · Find`,
 * `* · More`). The window around the root mirrors `MainActivity` (`NotesTheme` +
 * `Surface`). The insets are injected with `DeviceConfigurationOverride.WindowInsets`
 * because Robolectric windows have no system bars; the assertion samples the real
 * rendering, so it needs native graphics.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HintBarEdgeToEdgeTest {
    @get:Rule(order = -1)
    val notificationsRule = GrantPostNotificationsRule()

    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val host = MainActivityHost()
    private val robot = HintBarRobot(host)

    private val navigator = Navigator()
    private val controller = AppController(navigator)

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    private fun str(id: Int): String = context().getString(id)

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    @Test
    fun theHintBarBackgroundReachesTheBottomOfTheScreen() {
        val navBarPx = 96
        robot.setContentWithNavigationBarInset(navBarPx) {
            NotesTheme {
                CompositionLocalProvider(
                    LocalFamilyHintBarStyle provides FamilyHintBarStyle.DEFAULT,
                ) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        NotesRoot(navigator = navigator, controller = controller)
                    }
                }
            }
        }
        robot.waitUntilAtLeastOneExists(
            robot.hasText(str(R.string.list_new)),
            timeoutMillis = 5_000,
        )

        val pixels = robot.samplePixels(navBarPx)
        val bottom = pixels.bottom
        // Inset above the bottom edge: inside the hint bar whether or not the
        // bar covers the navigation-bar strip (its text sits above it either
        // way), so this is the bar's own colour.
        val insideTheHintBar = pixels.insideTheHintBar
        val screenBackground = pixels.screenBackground

        assertNotEquals(
            "the screen background must be visible somewhere other than the bar",
            screenBackground,
            insideTheHintBar,
        )
        assertEquals(
            "the hint bar's colour must extend down to the bottom of the screen",
            insideTheHintBar,
            bottom,
        )
    }
}
