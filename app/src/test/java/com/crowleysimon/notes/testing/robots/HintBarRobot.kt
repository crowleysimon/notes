package com.crowleysimon.notes.testing.robots

import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.UiComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowInsets as OverriddenWindowInsets
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat

class HintBarRobot(host: MainActivityHost) : NotesActivityRobot(host) {
    fun setContentWithNavigationBarInset(navBarPx: Int, content: @Composable @UiComposable () -> Unit) {
        runOnUiThread {
            activity.setContent {
                DeviceConfigurationOverride(
                    DeviceConfigurationOverride.OverriddenWindowInsets(
                        WindowInsetsCompat.Builder()
                            .setInsets(
                                WindowInsetsCompat.Type.navigationBars(),
                                Insets.of(0, 0, 0, navBarPx),
                            )
                            .build(),
                    ),
                    content = content,
                )
            }
        }
    }

    fun samplePixels(navBarPx: Int): HintBarPixels {
        val pixels = withCompose { onRoot().captureToImage().toPixelMap() }
        val centre = pixels.width / 2
        return HintBarPixels(
            bottom = pixels[centre, pixels.height - 2],
            insideTheHintBar = pixels[centre, pixels.height - navBarPx - 2],
            screenBackground = pixels[pixels.width - 2, 2],
        )
    }
}

data class HintBarPixels(
    val bottom: Color,
    val insideTheHintBar: Color,
    val screenBackground: Color,
)
