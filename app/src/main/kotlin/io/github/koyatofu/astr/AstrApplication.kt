package io.github.koyatofu.astr

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import io.github.koyatofu.astr.entry.AppStarter
import javax.inject.Inject

@HiltAndroidApp
class AstrApplication : Application() {
    @Inject lateinit var starter: AppStarter

    override fun onCreate() {
        super.onCreate()
        starter.start()
    }
}
