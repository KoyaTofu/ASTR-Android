package io.github.koyatofu.astr

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlin.time.Clock

/** アプリ全体で使うもの。 */
@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    /** 時刻はここから取る。テストでは手で進める時計に差し替える。 */
    @Provides
    fun clock(): Clock = Clock.System
}
