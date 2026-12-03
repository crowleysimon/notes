package com.crowleysimon.notes.di

import com.crowleysimon.notes.voice.AndroidSpeechEngine
import com.crowleysimon.notes.voice.ContinuousVoiceCapture
import com.crowleysimon.notes.voice.SpeechEngine
import com.crowleysimon.notes.voice.VoiceCapture
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class VoiceModule {
    @Binds
    @Singleton
    abstract fun bindSpeechEngine(impl: AndroidSpeechEngine): SpeechEngine

    @Binds
    @Singleton
    abstract fun bindVoiceCapture(impl: ContinuousVoiceCapture): VoiceCapture
}
