package com.crowleysimon.notes.testing.robots

import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.rules.ActivityScenarioRule
import com.crowleysimon.notes.MainActivity

typealias NotesActivityHost = ActivityRobotHost<ActivityScenarioRule<MainActivity>, MainActivity>
typealias ComponentActivityRobotHost =
    ActivityRobotHost<ActivityScenarioRule<ComponentActivity>, ComponentActivity>

open class NotesActivityRobot(host: NotesActivityHost) :
    ActivityRobot<ActivityScenarioRule<MainActivity>, MainActivity>(host.composeRule) {
    val scenario get() = composeRule.activityRule.scenario
}

open class ComposeScreenRobot(host: ComposeRobotHost) : ComposeRobot(host.composeRule)

open class ComponentActivityRobot(host: ComponentActivityRobotHost) : ActivityRobot<ActivityScenarioRule<ComponentActivity>, ComponentActivity>(host.composeRule) {
    val scenario get() = composeRule.activityRule.scenario
}

class CaptureRobot(host: NotesActivityHost) : NotesActivityRobot(host)
class CaptureSavedItemsRobot(host: NotesActivityHost) : NotesActivityRobot(host)
class ChecklistFlowRobot(host: NotesActivityHost) : NotesActivityRobot(host)
class ChecklistWorkflowRobot(host: NotesActivityHost) : NotesActivityRobot(host)
class EditFindEdgeCasesRobot(host: NotesActivityHost) : NotesActivityRobot(host)
class FocusMemoryRobot(host: NotesActivityHost) : NotesActivityRobot(host)
class KeyNavigationRobot(host: NotesActivityHost) : NotesActivityRobot(host)
class ListEmptyOpenHintRobot(host: NotesActivityHost) : NotesActivityRobot(host)
class MenuReminderRobot(host: NotesActivityHost) : NotesActivityRobot(host)
class MoreFlowRobot(host: NotesActivityHost) : NotesActivityRobot(host)
class NoteEditingRobot(host: NotesActivityHost) : NotesActivityRobot(host)
class NotificationOpenRobot(host: NotesActivityHost) : NotesActivityRobot(host)
class OverdueTickRobot(host: NotesActivityHost) : NotesActivityRobot(host)
class ProcessDeathRobot(host: NotesActivityHost) : NotesActivityRobot(host)
class SettingsStatusRobot(host: NotesActivityHost) : NotesActivityRobot(host)
class SettingsPlatformRobot(host: NotesActivityHost) : NotesActivityRobot(host)
class ThemeToggleRobot(host: NotesActivityHost) : NotesActivityRobot(host)

@Suppress("DEPRECATION")
class DialogKeyRobot(host: LegacyDialogActivityHost) :
    ActivityRobot<ActivityScenarioRule<MainActivity>, MainActivity>(host.composeRule)

class IncomingIntentRobot(host: EmptyComposeRobotHost) : ComposeRobot(host.composeRule)
class FindScreenRobot(host: ComponentActivityRobotHost) : ComponentActivityRobot(host) {
    fun pressShiftLeft() = onRoot().performKeyInput {
        keyDown(Key.ShiftLeft)
        pressKey(Key.DirectionLeft)
        keyUp(Key.ShiftLeft)
    }
}

class DictateSaveFailureRobot(host: ComponentActivityRobotHost) : ComponentActivityRobot(host)
class DictateScreenRobot(host: ComponentActivityRobotHost) : ComponentActivityRobot(host)
class DpadListRobot(host: ComposeRobotHost) : ComposeScreenRobot(host)
class DpadListNumberRobot(host: ComposeRobotHost) : ComposeScreenRobot(host)
class DpadListWrapRobot(host: ComposeRobotHost) : ComposeScreenRobot(host)
class ScreenHeaderRobot(host: ComposeRobotHost) : ComposeScreenRobot(host)
class EditScreenRobot(host: KeyboardContentRobotHost) : ComposeScreenRobot(host)
class LicenceTextScreenRobot(host: ComposeRobotHost) : ComposeScreenRobot(host)
class LicencesScreenRobot(host: ComposeRobotHost) : ComposeScreenRobot(host)
class ListScreenRobot(host: ComposeRobotHost) : ComposeScreenRobot(host)
class DeleteDialogFocusRobot(host: LegacyComposeRobotHost) : ComposeScreenRobot(host)
class MoreScreenRobot(host: ComposeRobotHost) : ComposeScreenRobot(host)
class NoteScreenRobot(host: ComposeRobotHost) : ComposeScreenRobot(host)
class RemindScreenRobot(host: ComposeRobotHost) : ComposeScreenRobot(host)
class SettingsScreenRobot(host: ComposeRobotHost) : ComposeScreenRobot(host)
