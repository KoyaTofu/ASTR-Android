package io.github.koyatofu.astr.core.device

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.github.koyatofu.astr.core.voice.MicrophonePermission
import javax.inject.Inject

/** 権限があるかを、使う直前に確かめる部品（C5-5）。権限は、いつでも後から外されうる。 */
class PermissionChecker @Inject constructor(
    @param:ApplicationContext private val context: Context
) : MicrophonePermission {
    override fun granted(): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
}

@Module
@InstallIn(SingletonComponent::class)
abstract class DeviceModule {
    @Binds
    abstract fun bindMicrophonePermission(checker: PermissionChecker): MicrophonePermission
}
