package io.github.koyatofu.astr.core.network

import kotlinx.coroutines.flow.MutableStateFlow

/** テスト用のネットの見張り。初めはつながっている。 */
class FakeNetworkMonitor : NetworkMonitor {
    override val isOnline = MutableStateFlow(true)
}
