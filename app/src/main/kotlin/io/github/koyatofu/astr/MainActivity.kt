package io.github.koyatofu.astr

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import io.github.koyatofu.astr.entry.EventWatcher
import io.github.koyatofu.astr.ui.navigation.AstrNavHost
import io.github.koyatofu.astr.ui.theme.AstrTheme
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var events: EventWatcher

    override fun onStart() {
        super.onStart()
        events.onScreen()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // いつも暗い配色なので、スマホが明るい設定でも、時計などは明るい色で出す
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        setContent {
            AstrTheme {
                AstrNavHost()
            }
        }
    }
}
