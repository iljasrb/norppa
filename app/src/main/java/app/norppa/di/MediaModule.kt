package app.norppa.di

import android.content.Context
import androidx.media3.database.DatabaseProvider
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import app.norppa.BuildConfig
import app.norppa.playback.audioKey
import okhttp3.OkHttpClient
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import javax.inject.Singleton

/**
 * Playback and offline downloads share one disk cache: downloads are just cache spans that we ask
 * Media3 to fill completely, which means playing an already-downloaded track costs no network and
 * needs no separate offline code path.
 */
@Module
@InstallIn(SingletonComponent::class)
object MediaModule {

    private const val CACHE_BYTES = 3L * 1024 * 1024 * 1024

    @Provides
    @Singleton
    fun databaseProvider(@ApplicationContext context: Context): DatabaseProvider =
        StandaloneDatabaseProvider(context)

    @Provides
    @Singleton
    fun mediaCache(
        @ApplicationContext context: Context,
        databaseProvider: DatabaseProvider,
    ): SimpleCache = SimpleCache(
        File(context.getExternalFilesDir(null) ?: context.filesDir, "media"),
        LeastRecentlyUsedCacheEvictor(CACHE_BYTES),
        databaseProvider,
    )

    @Provides
    @Singleton
    fun upstreamDataSource(@TransferClient client: OkHttpClient): DataSource.Factory =
        // The app's own client, so a stream reuses the connections (and HTTP/2) the API calls opened.
        OkHttpDataSource.Factory(client).setUserAgent("norppa/${BuildConfig.VERSION_NAME}")

    @Provides
    @Singleton
    fun cacheDataSourceFactory(
        cache: SimpleCache,
        upstream: DataSource.Factory,
    ): CacheDataSource.Factory = CacheDataSource.Factory()
        .setCache(cache)
        .setCacheKeyFactory { spec ->
            val address = spec.uri.toString()
            // What is on disk under its whole address stays readable: every download is.
            spec.key ?: if (cache.getCachedSpans(address).isEmpty()) audioKey(address) else address
        }
        .setUpstreamDataSourceFactory(upstream)
        .setCacheWriteDataSinkFactory(
            CacheDataSink.Factory().setCache(cache).setFragmentSize(CacheDataSink.DEFAULT_FRAGMENT_SIZE)
        )

    @Provides
    @Singleton
    fun mediaSourceFactory(cacheDataSourceFactory: CacheDataSource.Factory): MediaSource.Factory =
        DefaultMediaSourceFactory(cacheDataSourceFactory)
            // Lives on the media source factory, not the player: a refused URL is retried in
            // place, so recovery looks like buffering instead of a stop.
            .setLoadErrorHandlingPolicy(app.norppa.playback.StreamRetryPolicy())

    @Provides
    @Singleton
    fun downloadExecutor(): Executor = Executors.newFixedThreadPool(3)

    @Provides
    @Singleton
    fun downloadManager(
        @ApplicationContext context: Context,
        databaseProvider: DatabaseProvider,
        cache: SimpleCache,
        upstream: DataSource.Factory,
        executor: Executor,
    ): DownloadManager = DownloadManager(context, databaseProvider, cache, upstream, executor)
}
