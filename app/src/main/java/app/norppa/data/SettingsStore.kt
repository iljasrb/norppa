package app.norppa.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Behaviour switches that decide how a tap turns into a queue. */
@Singleton
class SettingsStore @Inject constructor(@ApplicationContext context: Context) {

    private val prefs = context.getSharedPreferences("norppa_settings", Context.MODE_PRIVATE)

    private val _stationMode = MutableStateFlow(prefs.getBoolean(KEY_STATION, true))

    /**
     * On (default): a track tapped in a shelf, a search result or the feed starts a station seeded
     * from that track, the way SoundCloud's own player does. Off: the visible list is queued.
     */
    val stationMode: StateFlow<Boolean> = _stationMode.asStateFlow()

    private val _continueAfterQueue = MutableStateFlow(prefs.getBoolean(KEY_CONTINUE, false))

    /** On: a playlist or the liked list keeps playing into similar sounds when it runs out. */
    val continueAfterQueue: StateFlow<Boolean> = _continueAfterQueue.asStateFlow()

    private val _deviceRecents = MutableStateFlow(prefs.getBoolean(KEY_DEVICE_RECENTS, false))

    /**
     * Off (default): the "Recently Played" shelf is the one SoundCloud keeps for the account.
     * On: this device's own history, which also works offline and while signed out.
     */
    val deviceRecents: StateFlow<Boolean> = _deviceRecents.asStateFlow()

    fun setDeviceRecents(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DEVICE_RECENTS, enabled).apply()
        _deviceRecents.value = enabled
    }

    fun setStationMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_STATION, enabled).apply()
        _stationMode.value = enabled
    }

    fun setContinueAfterQueue(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CONTINUE, enabled).apply()
        _continueAfterQueue.value = enabled
    }

    private companion object {
        const val KEY_STATION = "station_mode"
        const val KEY_CONTINUE = "continue_after_queue"
        const val KEY_DEVICE_RECENTS = "device_recents"
    }
}
