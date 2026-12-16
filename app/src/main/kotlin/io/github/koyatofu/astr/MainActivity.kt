package io.github.koyatofu.astr

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import io.github.koyatofu.astr.ui.navigation.AstrNavHost
import io.github.koyatofu.astr.ui.theme.AstrTheme

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AstrTheme {
                AstrNavHost()
            }
        }
    }
}
