package app.norppa.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Scheduler
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class NorppaDownloadService : DownloadService(
    FOREGROUND_NOTIFICATION_ID,
    DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
    CHANNEL_ID,
    app.norppa.R.string.download_channel,
    android.R.drawable.stat_sys_download,
) {

    @Inject lateinit var manager: DownloadManager

    override fun getDownloadManager(): DownloadManager = manager

    override fun getScheduler(): Scheduler? = null

    override fun getForegroundNotification(
        downloads: MutableList<Download>,
        notMetRequirements: Int,
    ): Notification {
        val channels = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            channels.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(app.norppa.R.string.download_channel),
                    NotificationManager.IMPORTANCE_LOW,
                )
            )
        }
        val count = downloads.size
        val progress = downloads
            .map { it.percentDownloaded.coerceIn(0f, 100f) }
            .average()
            .takeIf { it.isFinite() }
            ?.toInt() ?: 0
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(app.norppa.R.drawable.ic_norppa_notification)
            .setContentTitle(getString(app.norppa.R.string.download_channel))
            .setContentText(if (count == 1) "1 track" else "$count tracks")
            .setProgress(100, progress, count == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private companion object {
        const val FOREGROUND_NOTIFICATION_ID = 4712
        const val CHANNEL_ID = "norppa_downloads"
    }
}
