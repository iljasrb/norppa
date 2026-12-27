package app.norppa.di

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import app.norppa.data.local.NorppaDatabase
import app.norppa.data.local.NorppaDb
import app.norppa.data.remote.AuthInterceptor
import app.norppa.data.remote.RateLimit
import app.norppa.data.remote.RateLimitInterceptor
import app.norppa.data.remote.ServerRetryInterceptor
import app.norppa.data.remote.SessionStore
import app.norppa.data.remote.SoundCloudApi
import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import java.util.concurrent.TimeUnit
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class PlainClient

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApiClient

/** For audio and file transfers: the same connections as every other call, with no overall deadline. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class TransferClient

/**
 * For the `client_id` scrape and nothing else. It gets its own dispatcher because it is the one call that
 * runs while an api-v2 request is already in flight, waiting on it: a bundle that never answers must
 * not hold an OkHttp dispatcher thread for a read timeout of 30 s, let alone for four of them.
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ScrapeClient

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ImageClient

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    @ApplicationScope
    fun applicationScope(): kotlinx.coroutines.CoroutineScope =
        kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default
        )

    @Provides
    @Singleton
    fun json(): Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
        isLenient = true
    }

    @Provides
    @Singleton
    @PlainClient
    fun plainClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        // The whole call, retries and redirects included: a caller is always answered.
        .callTimeout(45, TimeUnit.SECONDS)
        .cache(null)
        .build()

    @Provides
    @Singleton
    @TransferClient
    fun transferClient(@PlainClient base: OkHttpClient): OkHttpClient = base.newBuilder()
        // Audio and whole files take as long as they take; only a silent connection is given up on.
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()

    @Provides
    @Singleton
    @ScrapeClient
    fun scrapeClient(@PlainClient base: OkHttpClient): OkHttpClient = base.newBuilder()
        .dispatcher(Dispatcher())
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        // One scrape is a page plus at most four bundles; past this it is not going to finish.
        .callTimeout(12, TimeUnit.SECONDS)
        .build()

    /** Covers. They come in screenfuls, and must not stand in line with anything else. */
    @Provides
    @Singleton
    @ImageClient
    fun imageClient(@PlainClient base: OkHttpClient): OkHttpClient = base.newBuilder()
        .dispatcher(Dispatcher().apply { maxRequestsPerHost = 12 })
        .build()

    @Provides
    @Singleton
    @ApiClient
    fun apiClient(@PlainClient base: OkHttpClient, auth: AuthInterceptor, limit: RateLimit): OkHttpClient =
        base.newBuilder()
            // One HTTP/2 connection carries them all; five at a time made a profile come in two waves.
            .dispatcher(Dispatcher().apply { maxRequestsPerHost = 8 })
            .addInterceptor(RateLimitInterceptor(limit))
            .addInterceptor(ServerRetryInterceptor())
            .addInterceptor(auth)
            // OkHttp can retain an explicitly supplied Cookie across redirects.
            .addNetworkInterceptor { chain ->
                val request = chain.request()
                val url = request.url
                if (url.port == 443 && app.norppa.data.remote.carriesWebSession(url.scheme, url.host)) {
                    chain.proceed(request)
                } else {
                    chain.proceed(request.newBuilder().removeHeader("Authorization").removeHeader("Cookie").build())
                }
            }
            .apply {
                if (app.norppa.BuildConfig.DEBUG || app.norppa.BuildConfig.LOG_HTTP) {
                    addInterceptor(
                        HttpLoggingInterceptor { message ->
                            android.util.Log.i("NorppaHttp", message.substringBefore('?'))
                        }.apply { level = HttpLoggingInterceptor.Level.BASIC }
                    )
                }
            }
            .build()

    @Provides
    @Singleton
    fun api(@ApiClient client: OkHttpClient, json: Json): SoundCloudApi = Retrofit.Builder()
        .baseUrl("https://api-v2.soundcloud.com/")
        .client(client)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(SoundCloudApi::class.java)

    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context, session: SessionStore): NorppaDatabase =
        Room.databaseBuilder(context, NorppaDatabase::class.java, "norppa.db")
            .addMigrations(
                NorppaDatabase.MIGRATION_1_2,
                NorppaDatabase.MIGRATION_2_3,
                NorppaDatabase.MIGRATION_3_4,
                NorppaDatabase.MIGRATION_4_5,
                NorppaDatabase.MIGRATION_5_6,
                NorppaDatabase.MIGRATION_6_7,
                NorppaDatabase.MIGRATION_7_8,
                NorppaDatabase.MIGRATION_8_9,
                NorppaDatabase.MIGRATION_9_10,
                NorppaDatabase.MIGRATION_10_11,
                NorppaDatabase.MIGRATION_11_12,
                NorppaDatabase.MIGRATION_12_13,
                NorppaDatabase.MIGRATION_13_14,
                NorppaDatabase.migration14To15(owner = session.profile.value),
            )
            .addCallback(object : RoomDatabase.Callback() {
                override fun onOpen(db: SupportSQLiteDatabase) =
                    db.execSQL("INSERT OR REPLACE INTO active_profile VALUES (0, ${session.profile.value})")
            })
            .build()

    @Provides
    @Singleton
    fun dao(db: NorppaDatabase): NorppaDb = db.db()
}
