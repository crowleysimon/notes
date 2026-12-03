package com.crowleysimon.notes.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.crowleysimon.family.ui.theme.FamilyAccent
import com.crowleysimon.family.ui.theme.FamilyTheme
import com.crowleysimon.family.ui.theme.familyDarkColorScheme
import com.crowleysimon.family.ui.theme.familyLightColorScheme

val NotesAccent = FamilyAccent(
    lightPrimary = Color(0xFF945E00),
    lightOnPrimary = Color(0xFFFFFFFF),
    lightPrimaryContainer = Color(0xFFFCECC4),
    lightOnPrimaryContainer = Color(0xFF3E2600),
    darkPrimary = Color(0xFFFFD166),
    darkOnPrimary = Color(0xFF2B1A00),
    darkPrimaryContainer = Color(0xFF473100),
    darkOnPrimaryContainer = Color(0xFFFFE8B3),
)

@Immutable
data class NotesAccents(val success: Color)

internal val NotesDarkAccents = NotesAccents(success = Color(0xFF7DDBA0))
internal val NotesLightAccents = NotesAccents(success = Color(0xFF1E6B3A))

val LocalNotesAccents = staticCompositionLocalOf { NotesDarkAccents }

fun notesAccents(darkTheme: Boolean): NotesAccents =
    if (darkTheme) NotesDarkAccents else NotesLightAccents

fun notesColorScheme(darkTheme: Boolean): ColorScheme =
    if (darkTheme) {
        familyDarkColorScheme(NotesAccent).copy(
            tertiary = Color(0xFFF2A08C),
            onTertiary = Color(0xFF4A1408),
            tertiaryContainer = Color(0xFF6B2A1A),
            onTertiaryContainer = Color(0xFFFFDAD0),
        )
    } else {
        familyLightColorScheme(NotesAccent).copy(
            tertiary = Color(0xFF9C4A33),
            onTertiary = Color(0xFFFFFFFF),
            tertiaryContainer = Color(0xFFFFDAD0),
            onTertiaryContainer = Color(0xFF3A0B00),
        )
    }

@Composable
fun NotesTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalNotesAccents provides notesAccents(darkTheme)) {
        FamilyTheme(
            accent = NotesAccent,
            darkTheme = darkTheme,
            colorSchemeOverride = { notesColorScheme(darkTheme) },
            content = content,
        )
    }
}
