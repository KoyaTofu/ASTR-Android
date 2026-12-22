package io.github.koyatofu.astr.ui

import android.Manifest
import android.os.Build

/** 声で話すときに聞く権限。通知は、断られても話せる。 */
internal val VOICE_PERMISSIONS: Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
    } else {
        arrayOf(Manifest.permission.RECORD_AUDIO)
    }
