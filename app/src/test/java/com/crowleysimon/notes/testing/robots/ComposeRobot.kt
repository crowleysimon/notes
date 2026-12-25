package com.crowleysimon.notes.testing.robots

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.UiComposable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.AccessibilityAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.KeyInjectionScope
import androidx.compose.ui.test.MainTestClock
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextOverflow
import com.crowleysimon.notes.testing.holdDigitsInOrder
import com.crowleysimon.notes.testing.pressDigitsInOrder
import org.junit.rules.TestRule

typealias TestSemanticsMatcher = SemanticsMatcher

open class ComposeRobot(
    private val composeRule: ComposeTestRule,
) {
    val mainClock: MainTestClock get() = composeRule.mainClock

    fun <T> withCompose(block: ComposeTestRule.() -> T): T = block(composeRule)

    fun setContent(composable: @Composable @UiComposable () -> Unit) =
        withCompose {
            (this as ComposeContentTestRule).setContent(composable)
        }

    fun waitForIdle() = composeRule.waitForIdle()

    fun <T> runOnIdle(action: () -> T): T = composeRule.runOnIdle(action)

    fun <T> runOnUiThread(action: () -> T): T = composeRule.runOnUiThread(action)

    fun waitUntil(timeoutMillis: Long = 1_000, condition: () -> Boolean) =
        composeRule.waitUntil(timeoutMillis = timeoutMillis, condition = condition)

    fun waitUntilAtLeastOneExists(matcher: SemanticsMatcher, timeoutMillis: Long = 1_000) =
        withCompose { waitUntilAtLeastOneExists(matcher, timeoutMillis) }

    fun onNode(matcher: SemanticsMatcher, useUnmergedTree: Boolean = false) =
        NodeRobot(withCompose { onNode(matcher, useUnmergedTree) })

    fun onAllNodes(matcher: SemanticsMatcher, useUnmergedTree: Boolean = false) =
        NodesRobot(withCompose { onAllNodes(matcher, useUnmergedTree) })

    fun onNodeWithText(
        text: String,
        substring: Boolean = false,
        ignoreCase: Boolean = false,
        useUnmergedTree: Boolean = false,
    ) = onNode(hasText(text, substring, ignoreCase), useUnmergedTree)

    fun onAllNodesWithText(
        text: String,
        substring: Boolean = false,
        ignoreCase: Boolean = false,
        useUnmergedTree: Boolean = false,
    ) = onAllNodes(hasText(text, substring, ignoreCase), useUnmergedTree)

    fun onNodeWithTag(tag: String, useUnmergedTree: Boolean = false) =
        onNode(hasTestTag(tag), useUnmergedTree)

    fun onAllNodesWithTag(tag: String, useUnmergedTree: Boolean = false) =
        onAllNodes(hasTestTag(tag), useUnmergedTree)

    fun onNodeWithContentDescription(
        label: String,
        substring: Boolean = false,
        ignoreCase: Boolean = false,
        useUnmergedTree: Boolean = false,
    ) = onNode(hasContentDescription(label, substring, ignoreCase), useUnmergedTree)

    fun onAllNodesWithContentDescription(
        label: String,
        substring: Boolean = false,
        ignoreCase: Boolean = false,
        useUnmergedTree: Boolean = false,
    ) = NodesRobot(
        withCompose {
            onAllNodesWithContentDescription(label, substring, ignoreCase, useUnmergedTree)
        },
    )

    fun onRoot() = NodeRobot(withCompose { onRoot() })

    fun hasText(text: String, substring: Boolean = false, ignoreCase: Boolean = false): SemanticsMatcher =
        androidx.compose.ui.test.hasText(text, substring, ignoreCase)

    fun hasTestTag(tag: String): SemanticsMatcher = androidx.compose.ui.test.hasTestTag(tag)

    fun hasSetTextAction(): SemanticsMatcher = androidx.compose.ui.test.hasSetTextAction()

    fun hasScrollAction(): SemanticsMatcher = androidx.compose.ui.test.hasScrollAction()

    fun hasAnyAncestor(matcher: SemanticsMatcher): SemanticsMatcher =
        androidx.compose.ui.test.hasAnyAncestor(matcher)

    fun isFocused(): SemanticsMatcher = androidx.compose.ui.test.isFocused()

    fun isEnabled(): SemanticsMatcher = androidx.compose.ui.test.isEnabled()

    fun pressKey(key: Key) = onRoot().performKeyInput { pressKey(key) }

    /** The original digit loop, including each per-key synchronization. */
    fun pressDigitsInOrder() = composeRule.pressDigitsInOrder()

    /** The original held-key loop, including its 700 ms keyDown/keyUp timing. */
    fun holdDigitsInOrder() = composeRule.holdDigitsInOrder()

    fun hasStateDescription(value: String): SemanticsMatcher =
        SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, value)

    fun firstText(text: String, substring: Boolean = false): String? =
        onAllNodesWithText(text, substring = substring).fetchSemanticsNodes()
            .firstOrNull()?.config?.get(SemanticsProperties.Text)?.firstOrNull()?.text

    fun row(description: String, vararg texts: String): SemanticsMatcher =
        SemanticsMatcher(description) { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.map { it.text } == texts.toList()
        }

    fun rowWithState(state: String, vararg texts: String): SemanticsMatcher =
        SemanticsMatcher("row $texts with state $state") { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.map { it.text } == texts.toList() &&
                node.config.getOrNull(SemanticsProperties.StateDescription) == state
        }

    fun rowWithContentDescription(description: String, vararg texts: String): SemanticsMatcher =
        SemanticsMatcher("row $texts with contentDescription $description") { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.map { it.text } == texts.toList() &&
                node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(description) == true
        }

}

open class ActivityRobot<R : TestRule, A : ComponentActivity>(
    internal val composeRule: AndroidComposeTestRule<R, A>,
) : ComposeRobot(composeRule) {
    val activity: A get() = composeRule.activity
}

class NodeRobot(internal val delegate: SemanticsNodeInteraction) {
    fun assertIsDisplayed() = NodeRobot(delegate.assertIsDisplayed())

    fun assertIsFocused() = NodeRobot(delegate.assertIsFocused())

    fun assertIsNotFocused() = NodeRobot(delegate.assertIsNotFocused())

    fun assertIsSelected() = NodeRobot(delegate.assertIsSelected())

    fun assertIsNotSelected() = NodeRobot(delegate.assertIsNotSelected())

    fun assertExists() = NodeRobot(delegate.assertExists())

    fun assertDoesNotExist() = delegate.assertDoesNotExist()

    fun assertTextEquals(vararg values: String) = NodeRobot(delegate.assertTextEquals(*values))

    fun assert(matcher: SemanticsMatcher, messagePrefixOnError: (() -> String)? = null) =
        NodeRobot(delegate.assert(matcher, messagePrefixOnError))

    fun isDisplayed() = delegate.isDisplayed()

    fun performClick() = NodeRobot(delegate.performClick())

    fun performImeAction() = delegate.performImeAction()

    fun pressKey(key: Key) = NodeRobot(delegate.performKeyInput { pressKey(key) })

    fun performKeyInput(block: KeyInjectionScope.() -> Unit) = NodeRobot(delegate.performKeyInput(block))

    fun performTextInput(text: String) = delegate.performTextInput(text)

    fun performTextReplacement(text: String) = delegate.performTextReplacement(text)

    fun performTextClearance() = delegate.performTextClearance()

    fun performScrollToNode(matcher: SemanticsMatcher) = delegate.performScrollToNode(matcher)

    fun <T : Function<Boolean>> performSemanticsAction(
        key: SemanticsPropertyKey<AccessibilityAction<T>>,
        invocation: (T) -> Unit,
    ) = delegate.performSemanticsAction(key, invocation)

    fun fetchSemanticsNode() = delegate.fetchSemanticsNode()

    fun getBoundsInRoot() = delegate.getBoundsInRoot()

    fun getUnclippedBoundsInRoot() = delegate.getUnclippedBoundsInRoot()

    fun textSelectionRange(): TextRange =
        fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]

    fun verticalScrollRange() =
        fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]

    fun textLayout(): RobotTextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single().let {
            RobotTextLayoutResult(it.hasVisualOverflow, it.layoutInput.overflow)
        }
    }
}

class NodesRobot(internal val delegate: SemanticsNodeInteractionCollection) {
    operator fun get(index: Int) = NodeRobot(delegate[index])

    fun fetchSemanticsNodes() = delegate.fetchSemanticsNodes()
}

data class RobotTextLayoutResult(
    val hasVisualOverflow: Boolean,
    val overflow: TextOverflow,
)
