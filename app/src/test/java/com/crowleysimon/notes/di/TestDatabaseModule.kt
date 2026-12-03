package com.crowleysimon.notes.di

import android.content.Context
import androidx.room.Room
import com.crowleysimon.notes.data.NotesDao
import com.crowleysimon.notes.data.NotesDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn
import javax.inject.Singleton

@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [DatabaseModule::class])
object TestDatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): NotesDatabase =
        Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .build()

    @Provides
    fun provideNotesDao(database: NotesDatabase): NotesDao = database.notesDao()
}
