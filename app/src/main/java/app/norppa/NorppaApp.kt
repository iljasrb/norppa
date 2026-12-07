package app.norppa

import android.app.Application
import app.norppa.data.DiagnosticEvent
import app.norppa.data.EventLog
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class NorppaApp : Application(), ImageLoaderFactory {
    @Inject lateinit var eventLog: EventLog

    override fun onCreate() {
        super.onCreate()
        eventLog.diagnostic(DiagnosticEvent.APP_STARTED)
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .crossfade(true)
        .respectCacheHeaders(false)
        .memoryCache {
            MemoryCache.Builder(this).maxSizePercent(0.20).build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(cacheDir.resolve("image_cache"))
                .maxSizeBytes(256L * 1024 * 1024)
                .build()
        }
        .build()
}
