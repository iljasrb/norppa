package app.norppa.data.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest
import javax.inject.Inject
import javax.inject.Singleton

/** Whether the phone can reach the internet right now, so waiting work starts when it can succeed. */
@Singleton
@OptIn(ExperimentalCoroutinesApi::class)
class NetworkMonitor @Inject constructor(@ApplicationContext context: Context, private val limit: RateLimit) {

    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    private val _online = MutableStateFlow(
        connectivity.getNetworkCapabilities(connectivity.activeNetwork).reachesInternet()
    )
    val online: StateFlow<Boolean> = _online.asStateFlow()

    /** Whether SoundCloud can be asked: there is a connection, and it has not asked for a break. */
    val soundCloud: Flow<Boolean> = combine(online, limit.until) { online, _ -> online }
        .transformLatest { online ->
            val held = limit.remainingMs()
            if (online && held > 0) {
                emit(false)
                delay(held)
            }
            emit(online)
        }
        .distinctUntilChanged()

    /** SoundCloud has asked for a break. */
    val heldBack: Boolean get() = limit.remainingMs() > 0

    init {
        connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                _online.value = capabilities.reachesInternet()
            }

            override fun onLost(network: Network) {
                _online.value = false
            }
        })
    }

    /**
     * INTERNET and not VALIDATED: a network that blocks the system's own probe can still reach the
     * services, and treating it as offline would hold everything back for nothing.
     */
    private fun NetworkCapabilities?.reachesInternet(): Boolean =
        this?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
}
