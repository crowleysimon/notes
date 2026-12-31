package com.crowleysimon.notes.di

import android.content.Context
import androidx.room.Room
import com.crowleysimon.notes.R
import com.crowleysimon.notes.data.DisplayTitles
import com.crowleysimon.notes.data.MIGRATION_1_2
import com.crowleysimon.notes.data.NotesDao
import com.crowleysimon.notes.data.NotesDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): NotesDatabase =
        Room.databaseBuilder(context, NotesDatabase::class.java, "notes.db")
            .addMigrations(MIGRATION_1_2)
            .build()

    @Provides
    fun provideNotesDao(database: NotesDatabase): NotesDao = database.notesDao()

    @Provides
    fun provideDisplayTitles(@ApplicationContext context: Context): DisplayTitles =
        DisplayTitles(
            emptyNote = context.getString(R.string.note_empty_title),
            checklist = context.getString(R.string.note_checklist_title),
            reminder = context.getString(R.string.common_reminder),
        )
}
