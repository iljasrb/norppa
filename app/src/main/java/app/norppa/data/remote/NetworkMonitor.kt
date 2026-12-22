package app.norppa.data.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Whether the phone can reach the internet right now, so waiting work starts when it can succeed. */
@Singleton
class NetworkMonitor @Inject constructor(@ApplicationContext context: Context) {

    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    private val _online = MutableStateFlow(
        connectivity.getNetworkCapabilities(connectivity.activeNetwork).reachesInternet()
    )
    val online: StateFlow<Boolean> = _online.asStateFlow()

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
