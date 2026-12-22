package io.github.koyatofu.astr.core.voice

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class VoiceModule {
    @Binds
    abstract fun bindSpeechToText(ears: AndroidSpeechToText): SpeechToText

    @Binds
    abstract fun bindSpeechOutput(mouth: AndroidSpeechOutput): SpeechOutput
}
