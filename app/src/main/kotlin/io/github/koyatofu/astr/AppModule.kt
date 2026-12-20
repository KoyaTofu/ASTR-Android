package io.github.koyatofu.astr

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.ZoneId
import kotlin.time.Clock

/** アプリ全体で使うもの。 */
@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    /** 時刻はここから取る。テストでは手で進める時計に差し替える。 */
    @Provides
    fun clock(): Clock = Clock.System

    /** 端末のタイムゾーン。「今月」や日の区切りを数えるのに使う。 */
    @Provides
    fun zone(): ZoneId = ZoneId.systemDefault()
}
