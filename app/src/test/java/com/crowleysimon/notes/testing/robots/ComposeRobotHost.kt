package com.crowleysimon.notes.testing.robots

import androidx.activity.ComponentActivity
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.ext.junit.rules.ActivityScenarioRule
import com.crowleysimon.notes.MainActivity
import kotlin.time.Duration
import org.junit.rules.TestRule

class MainActivityHost : ActivityRobotHost<ActivityScenarioRule<MainActivity>, MainActivity>(
    createAndroidComposeRule<MainActivity>(),
)

class ComponentActivityHost :
    ActivityRobotHost<ActivityScenarioRule<ComponentActivity>, ComponentActivity>(
        createAndroidComposeRule<ComponentActivity>(),
    )

open class ComposeRobotHost(
    val composeRule: ComposeContentTestRule = createComposeRule(),
) : TestRule by composeRule

@Suppress("DEPRECATION")
class LegacyComposeRobotHost : ComposeRobotHost(
    androidx.compose.ui.test.junit4.createComposeRule(),
)

class KeyboardContentRobotHost : ComposeRobotHost(
    createComposeRule(ComposeUiTestConfig(inputMode = InputMode.Keyboard)),
)

open class ActivityRobotHost<R : TestRule, A : ComponentActivity>(
    val composeRule: AndroidComposeTestRule<R, A>,
) : TestRule by composeRule {
    companion object {
        inline operator fun <reified A : ComponentActivity> invoke() =
            ActivityRobotHost(createAndroidComposeRule<A>())

        inline fun <reified A : ComponentActivity> keyboard() =
            ActivityRobotHost(
                createAndroidComposeRule<A>(ComposeUiTestConfig(inputMode = InputMode.Keyboard)),
            )

        inline fun <reified A : ComponentActivity> keyboardWithInfiniteTimeout() =
            ActivityRobotHost(
                createAndroidComposeRule<A>(
                    ComposeUiTestConfig(
                        inputMode = InputMode.Keyboard,
                        testTimeout = Duration.INFINITE,
                    ),
                ),
            )
    }
}

@Suppress("DEPRECATION")
class LegacyDialogActivityHost : TestRule {
    val composeRule = androidx.compose.ui.test.junit4.createAndroidComposeRule<MainActivity>()

    override fun apply(
        base: org.junit.runners.model.Statement,
        description: org.junit.runner.Description,
    ) = composeRule.apply(base, description)
}

class EmptyComposeRobotHost(
    val composeRule: ComposeTestRule = createEmptyComposeRule(
        ComposeUiTestConfig(
            inputMode = InputMode.Keyboard,
            testTimeout = Duration.INFINITE,
        ),
    ),
) : TestRule by composeRule
