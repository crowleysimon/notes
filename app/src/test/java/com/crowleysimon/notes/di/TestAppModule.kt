package com.crowleysimon.notes.di

import com.crowleysimon.notes.testing.MutableTestClock
import dagger.Module
import dagger.Provides
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn
import java.time.Clock
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Replaces `AppModule` with a pin-able [MutableTestClock]; the production
 * bindings' shapes are copied verbatim. Default-inert: the clock delegates to
 * the system clock until a test pins it.
 */
@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [AppModule::class])
object TestAppModule {
    val clock = MutableTestClock()

    @Provides
    @Singleton
    fun provideClock(): Clock = clock

    @Provides
    @Singleton
    fun provideApplicationScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Default)
}
