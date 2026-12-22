package io.github.koyatofu.astr.core.time

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.github.koyatofu.astr.core.notify.AndroidQuietNotifier
import io.github.koyatofu.astr.core.notify.AndroidTimerNotifier
import io.github.koyatofu.astr.core.notify.QuietNotifier
import io.github.koyatofu.astr.core.notify.TimerNotifier

/** 時刻に起こす部品と、通知の部品をつなぐ。 */
@Module
@InstallIn(SingletonComponent::class)
abstract class TimeModule {
    @Binds
    abstract fun wakeScheduler(scheduler: AlarmManagerWakeScheduler): WakeScheduler

    @Binds
    abstract fun timerNotifier(notifier: AndroidTimerNotifier): TimerNotifier

    @Binds
    abstract fun quietNotifier(notifier: AndroidQuietNotifier): QuietNotifier
}
