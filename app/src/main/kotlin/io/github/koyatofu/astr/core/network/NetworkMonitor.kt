package io.github.koyatofu.astr.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.github.koyatofu.astr.arch.core.StatefulCore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.StateFlow

/** ネットにつながっているかを見張る部品（C3-7）。AI を呼ぶ前に確かめる。 */
interface NetworkMonitor {
    /** 今ネットにつながっているか。 */
    val isOnline: StateFlow<Boolean>
}

/**
 * Android の接続の知らせから、つながっているかを持つ。
 *
 * つながっているとみなすのは、OS がインターネットに届くと確かめた接続があるときだけ。
 * 分からないときは、つながっていない側に倒す。
 */
@Singleton
class ConnectivityNetworkMonitor @Inject constructor(@ApplicationContext context: Context) :
    StatefulCore<Boolean>(initial = false),
    NetworkMonitor {

    override val isOnline: StateFlow<Boolean> = state

    private val manager = context.getSystemService(ConnectivityManager::class.java)

    init {
        update { manager.activeNetwork?.let(manager::getNetworkCapabilities).isOnline() }
        manager.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    update { caps.isOnline() }
                }

                override fun onLost(network: Network) {
                    update { false }
                }
            }
        )
    }

    private fun NetworkCapabilities?.isOnline() = this != null &&
        hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class NetworkModule {
    @Binds
    abstract fun bindNetworkMonitor(monitor: ConnectivityNetworkMonitor): NetworkMonitor
}
