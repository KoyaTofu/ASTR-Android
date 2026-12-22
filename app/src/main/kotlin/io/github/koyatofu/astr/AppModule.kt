package io.github.koyatofu.astr

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.ZoneId
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** アプリ全体で使うもの。 */
@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    /** 時刻はここから取る。テストでは手で進める時計に差し替える。 */
    @Provides
    fun clock(): Clock = Clock.System

    /** 端末のタイムゾーン。「今月」や日の区切りを数えるのに使う。 */
    // 旅先などで変わるので、使う側は Provider で受け取り、使うたびに聞く
    @Provides
    fun zone(): ZoneId = ZoneId.systemDefault()

    /** 画面を閉じても最後まで続けたい処理に使う。アプリが動いている間ずっと生きている。 */
    @Provides
    @Singleton
    @ApplicationScope
    fun applicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
}

/** アプリが動いている間ずっと生きている CoroutineScope の印。 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope
