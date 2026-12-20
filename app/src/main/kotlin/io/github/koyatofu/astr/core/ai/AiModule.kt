package io.github.koyatofu.astr.core.ai

import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import javax.inject.Qualifier
import javax.inject.Singleton
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/** Anthropic の API の置き場所。テストでは手元の偽のサーバーに差し替える。 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class AnthropicBaseUrl

@Module
@InstallIn(SingletonComponent::class)
abstract class AiModule {
    @Binds
    abstract fun bindLlmClient(client: AnthropicLlmClient): LlmClient

    companion object {
        @Provides
        @AnthropicBaseUrl
        fun provideAnthropicBaseUrl(): HttpUrl = "https://api.anthropic.com/".toHttpUrl()

        /**
         * 締め切りは会話の機能が持つので、ここの時間切れは止まったときの歯止めだけにする。
         * 自動の再試行は、締め切りの中に収まらないので切る。
         */
        @Provides
        @Singleton
        fun provideOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }
}
