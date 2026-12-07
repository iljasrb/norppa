package app.norppa.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.SettingsStore
import app.norppa.data.repo.MusicRepository
import app.norppa.data.repo.StreamQuota
import app.norppa.data.repo.StreamUsage
import app.norppa.data.scrobble.ScrobbleAccount
import app.norppa.data.scrobble.ScrobbleAccountStore
import app.norppa.data.scrobble.Scrobbler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settings: SettingsStore,
    accounts: ScrobbleAccountStore,
    music: MusicRepository,
    private val scrobbler: Scrobbler,
) : ViewModel() {
    val stationMode: StateFlow<Boolean> = settings.stationMode
    val continueAfterQueue: StateFlow<Boolean> = settings.continueAfterQueue
    val deviceRecents: StateFlow<Boolean> = settings.deviceRecents

    /** What the last stream response said is left of the playback quota; null when it reports nothing. */
    val streamQuota: StateFlow<StreamQuota?> = music.streamQuota

    /** Lookups this session and how many the cache answered, which is what we can actually measure. */
    val streamUsage: StateFlow<StreamUsage> = music.streamUsage

    /** Only counted here; the services themselves are set up on the scrobbling page. */
    val scrobbleAccounts: StateFlow<List<ScrobbleAccount>> = accounts.accounts

    val scrobblingEnabled: StateFlow<Boolean> = settings.scrobblingEnabled
    val sendNowPlaying: StateFlow<Boolean> = settings.sendNowPlaying
    val smartScrobble: StateFlow<Boolean> = settings.smartScrobble
    val leadArtistOnly: StateFlow<Boolean> = settings.leadArtistOnly
    val useVersionArtist: StateFlow<Boolean> = settings.useVersionArtist
    val scrobblePercent: StateFlow<Int> = settings.scrobblePercent
    val scrobbleCapMinutes: StateFlow<Int> = settings.scrobbleCapMinutes

    /**
     * How many times the catalogue's answers have been thrown away this session, so the advanced
     * section can say it happened without a transient snackbar the rest of the screen does not use.
     */
    private val _cleared = MutableStateFlow(0)
    val cleared: StateFlow<Int> = _cleared.asStateFlow()

    fun setStationMode(enabled: Boolean) = settings.setStationMode(enabled)
    fun setContinueAfterQueue(enabled: Boolean) = settings.setContinueAfterQueue(enabled)
    fun setDeviceRecents(enabled: Boolean) = settings.setDeviceRecents(enabled)

    fun setScrobblingEnabled(enabled: Boolean) = settings.setScrobblingEnabled(enabled)
    fun setSendNowPlaying(enabled: Boolean) = settings.setSendNowPlaying(enabled)
    fun setSmartScrobble(enabled: Boolean) = settings.setSmartScrobble(enabled)
    fun setLeadArtistOnly(enabled: Boolean) = settings.setLeadArtistOnly(enabled)
    fun setUseVersionArtist(enabled: Boolean) = settings.setUseVersionArtist(enabled)
    fun setScrobblePercent(percent: Int) = settings.setScrobblePercent(percent)
    fun setScrobbleCapMinutes(minutes: Int) = settings.setScrobbleCapMinutes(minutes)

    /** Throw away what the catalogue answered: cached verdicts and remembered spellings alike. */
    fun clearSmartScrobbleCache() {
        viewModelScope.launch {
            scrobbler.forgetSmartScrobbleCache()
            _cleared.update { it + 1 }
        }
    }
}
