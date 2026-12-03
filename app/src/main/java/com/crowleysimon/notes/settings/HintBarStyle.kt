package com.crowleysimon.notes.settings

import com.crowleysimon.family.ui.components.FamilyHintBarStyle

enum class HintBarStyle {
    DEFAULT,
    COMPACT,
    OFF;

    fun next(): HintBarStyle = entries[(ordinal + 1) % entries.size]
}

fun HintBarStyle.toFamily(): FamilyHintBarStyle = when (this) {
    HintBarStyle.DEFAULT -> FamilyHintBarStyle.DEFAULT
    HintBarStyle.COMPACT -> FamilyHintBarStyle.COMPACT
    HintBarStyle.OFF -> FamilyHintBarStyle.OFF
}

fun FamilyHintBarStyle.toLocal(): HintBarStyle = when (this) {
    FamilyHintBarStyle.DEFAULT -> HintBarStyle.DEFAULT
    FamilyHintBarStyle.COMPACT -> HintBarStyle.COMPACT
    FamilyHintBarStyle.OFF -> HintBarStyle.OFF
}
