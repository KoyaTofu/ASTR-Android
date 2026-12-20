package io.github.koyatofu.astr.remote

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.github.koyatofu.astr.arch.remote.CallLog
import javax.inject.Singleton

/** リモコンが共有するもの。 */
@Module
@InstallIn(SingletonComponent::class)
object RemoteModule {
    /** 呼び出しの記録。3 つのリモコンで 1 つを共有する。 */
    @Provides
    @Singleton
    fun callLog(): CallLog = CallLog(capacity = CALL_LOG_CAPACITY)

    private const val CALL_LOG_CAPACITY = 200
}
