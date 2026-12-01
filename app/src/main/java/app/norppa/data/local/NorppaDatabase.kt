package app.norppa.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "track_cache")
data class TrackEntity(
    @PrimaryKey val id: Long,
    val title: String,
    val artist: String,
    val artworkUrl: String?,
    val duration: Long,
    val json: String,
    val liked: Boolean = false,
    val likedAt: Long = 0L,
    val playedAt: Long = 0L,
)

/**
 * A MusicBrainz answer for one messy upload, or a remembered miss ([artist] empty). Keyed by ISRC when
 * the track has one and by folded artist+title otherwise, so a track is looked up once in its life.
 */
@Entity(tableName = "scrobble_lookup")
data class LookupEntity(
    @PrimaryKey val key: String,
    val artist: String,
    val title: String,
    val score: Int,
    val fetchedAt: Long,
)

/**
 * One track the app has seen, reduced to the fields the scrobble rules learn from: what the upload
 * called itself, who uploaded it, and what the publisher says its artist, album and genre are.
 *
 * Kept apart from [TrackEntity] because this table is a corpus, not a play cache: it holds every
 * track that passed through a mix, a station or the feed — a few thousand rows, ~100 bytes each —
 * while `track_cache` holds the full JSON of a few hundred.
 */
@Entity(tableName = "learn_sample")
data class SampleEntity(
    @PrimaryKey val id: Long,
    val title: String,
    val uploader: String,
    /** The publisher credit, empty for an unreleased upload. */
    val artist: String,
    val album: String,
    /** The upload's own genre, so the rules never mine it as promo debris. */
    val genre: String,
    val seenAt: Long,
)

/** Just the like timestamp of a cached track, for keeping order stable across syncs. */
data class LikedStamp(val id: Long, val likedAt: Long)

@Dao
interface NorppaDb {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTracks(tracks: List<TrackEntity>)

    @Query("UPDATE track_cache SET title = :title, artist = :artist, artworkUrl = :artworkUrl, duration = :duration, json = :json WHERE id = :id")
    suspend fun updateTrackMeta(id: Long, title: String, artist: String, artworkUrl: String?, duration: Long, json: String)

    @Query("SELECT * FROM track_cache WHERE liked = 1 ORDER BY likedAt DESC")
    fun likedTracks(): Flow<List<TrackEntity>>

    @Query("SELECT id, likedAt FROM track_cache WHERE liked = 1")
    suspend fun likedStamps(): List<LikedStamp>

    @Query("SELECT id FROM track_cache WHERE liked = 1")
    fun likedIds(): Flow<List<Long>>

    @Query("UPDATE track_cache SET liked = :liked, likedAt = :at WHERE id = :id")
    suspend fun setLiked(id: Long, liked: Boolean, at: Long)

    @Query("SELECT * FROM track_cache WHERE playedAt > 0 ORDER BY playedAt DESC LIMIT 20")
    fun recentlyPlayed(): Flow<List<TrackEntity>>

    @Query("UPDATE track_cache SET playedAt = :at WHERE id = :id")
    suspend fun markPlayed(id: Long, at: Long)

    @Query("SELECT * FROM track_cache WHERE id = :id")
    suspend fun track(id: Long): TrackEntity?

    /** The liked set, which is what the smart scrobble rules learn from. */
    @Query("SELECT json FROM track_cache WHERE liked = 1")
    suspend fun likedJson(): List<String>

    @Query("SELECT * FROM scrobble_lookup WHERE key = :key")
    suspend fun lookup(key: String): LookupEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putLookup(row: LookupEntity)

    @Query("DELETE FROM scrobble_lookup WHERE fetchedAt < :before")
    suspend fun pruneLookups(before: Long)

    /**
     * Everything the app has seen that is not already in the liked set — those are learned from as
     * tracks, with their full publisher metadata, so they are left out here rather than counted twice.
     */
    @Query(
        "SELECT * FROM learn_sample WHERE id NOT IN (SELECT id FROM track_cache WHERE liked = 1) " +
            "ORDER BY seenAt DESC LIMIT :limit"
    )
    suspend fun learnSamples(limit: Int): List<SampleEntity>

    /**
     * REPLACE, not IGNORE: a track seen again is recent again, so it survives [pruneSamples], and the
     * publisher metadata it carries now may be better than the copy cached the first time.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putSamples(samples: List<SampleEntity>)

    /** Keeps the corpus bounded — everything older than the newest [keep] rows goes. */
    @Query(
        "DELETE FROM learn_sample WHERE id IN " +
            "(SELECT id FROM learn_sample ORDER BY seenAt DESC LIMIT -1 OFFSET :keep)"
    )
    suspend fun pruneSamples(keep: Int)

}

@Database(
    entities = [TrackEntity::class, LookupEntity::class, SampleEntity::class],
    version = 6,
    exportSchema = true,
)
abstract class NorppaDatabase : RoomDatabase() {
    abstract fun db(): NorppaDb

    companion object {
        /**
         * Adds the signed-URL cache. Written by hand rather than letting the destructive fallback run:
         * this database also holds your likes and play history, which a wipe would throw away.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `stream_cache` (" +
                        "`id` INTEGER NOT NULL, `url` TEXT NOT NULL, `hls` INTEGER NOT NULL, " +
                        "`expiresAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
            }
        }

        /**
         * Drops the signed-URL cache. SoundCloud re-signs the same stream path on every resolve, so a
         * stored URL is only ever a way to serve a signature that has since been replaced — which is
         * exactly the 403 the player used to sit on. Likes and play history are untouched.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `stream_cache`")
            }
        }

        /**
         * Adds the learning corpus. The rules used to learn from the liked set alone, which is a few
         * hundred tracks and almost no publisher credits; every track the app draws into a mix, a
         * station or the feed is worth learning the naming conventions from, so they are kept here.
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `learn_sample` (" +
                        "`id` INTEGER NOT NULL, `title` TEXT NOT NULL, `uploader` TEXT NOT NULL, " +
                        "`artist` TEXT NOT NULL, `album` TEXT NOT NULL, `genre` TEXT NOT NULL, " +
                        "`seenAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`))"
                )
            }
        }

        /**
         * Adds the MusicBrainz lookup cache. Nothing else changes: likes and play history are what
         * the rules learn from and they stay where they are.
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `scrobble_lookup` (" +
                        "`key` TEXT NOT NULL, `artist` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                        "`score` INTEGER NOT NULL, `fetchedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`key`))"
                )
            }
        }

        /**
         * Drops the playlist cache. Nothing ever wrote a row into it — every playlist the app draws
         * comes from api-v2 or from the playlist screen's own load — so the table was only a schema
         * version and a migration's worth of dead weight.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `playlist_cache`")
            }
        }
    }
}
