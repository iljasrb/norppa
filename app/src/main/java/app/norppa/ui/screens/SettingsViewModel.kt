package app.norppa.ui.screens

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.EventLog
import app.norppa.data.SettingsStore
import app.norppa.data.repo.MusicRepository
import app.norppa.data.repo.StreamQuota
import app.norppa.data.repo.StreamUsage
import app.norppa.data.scrobble.ScrobbleAccount
import app.norppa.data.scrobble.ScrobbleAccountStore
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LogExportState(val saving: Boolean = false, val message: String? = null)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settings: SettingsStore,
    accounts: ScrobbleAccountStore,
    music: MusicRepository,
    private val eventLog: EventLog,
) : ViewModel() {
    val stationMode: StateFlow<Boolean> = settings.stationMode
    val continueAfterQueue: StateFlow<Boolean> = settings.continueAfterQueue
    val deviceRecents: StateFlow<Boolean> = settings.deviceRecents
    val castEnabled: StateFlow<Boolean> = settings.castEnabled
    val coverBackdrop: StateFlow<Boolean> = settings.coverBackdrop

    /** What the last stream response said is left of the playback quota; null when it reports nothing. */
    val streamQuota: StateFlow<StreamQuota?> = music.streamQuota

    /** Lookups this session and how many the cache answered, which is what we can actually measure. */
    val streamUsage: StateFlow<StreamUsage> = music.streamUsage

    /** Only counted here; the services themselves are set up on the scrobbling page. */
    val scrobbleAccounts: StateFlow<List<ScrobbleAccount>> = accounts.accounts
    val scrobblingEnabled: StateFlow<Boolean> = settings.scrobblingEnabled

    private val _logExport = MutableStateFlow(LogExportState())
    val logExport: StateFlow<LogExportState> = _logExport.asStateFlow()

    fun exportLogs(resolver: ContentResolver, uri: Uri) {
        if (_logExport.value.saving) return
        _logExport.value = LogExportState(saving = true)
        viewModelScope.launch {
            _logExport.value = try {
                val snapshot = eventLog.snapshot()
                withContext(Dispatchers.IO) {
                    val stream = resolver.openOutputStream(uri, "wt") ?: throw IOException("Unable to open export")
                    stream.bufferedWriter().use { it.write(snapshot) }
                }
                LogExportState(message = "Logs saved.")
            } catch (_: IOException) {
                LogExportState(message = "Couldn’t save the logs.")
            } catch (_: SecurityException) {
                LogExportState(message = "Couldn’t write to that location. Choose another folder.")
            }
        }
    }

    fun setStationMode(enabled: Boolean) = settings.setStationMode(enabled)
    fun setContinueAfterQueue(enabled: Boolean) = settings.setContinueAfterQueue(enabled)
    fun setDeviceRecents(enabled: Boolean) = settings.setDeviceRecents(enabled)
    fun setCastEnabled(enabled: Boolean) = settings.setCastEnabled(enabled)

    fun setCoverBackdrop(enabled: Boolean) = settings.setCoverBackdrop(enabled)
}
