package app.norppa.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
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
)

/** Which profile's rows the queries read: an account's SoundCloud id, or 0 for a guest. Always one row. */
@Entity(tableName = "active_profile")
data class ActiveProfileEntity(@PrimaryKey val id: Int = 0, val owner: Long)

@Entity(tableName = "liked_track", primaryKeys = ["owner", "trackId"])
data class LikeEntity(val owner: Long, val trackId: Long, val likedAt: Long)

/** Who a download belongs to. Only used while accounts keep their downloads apart. */
@Entity(tableName = "download_owner", primaryKeys = ["owner", "trackId"])
data class DownloadOwnerEntity(val owner: Long, val trackId: Long)

/**
 * A listener's own answer for one track, remembered forever.
 *
 * Kept apart from [LookupEntity] because it is not a cache: nothing expires it, nothing overwrites it,
 * and no lookup is allowed to disagree with it.
 */
@Entity(tableName = "scrobble_fix")
data class FixEntity(
    @PrimaryKey val trackId: Long,
    val artist: String,
    val title: String,
    val savedAt: Long,
)

/**
 * A MusicBrainz answer for one messy upload, or a remembered miss ([artist] empty). Keyed by ISRC when
 * the track has one and by folded artist+title otherwise, so a track is looked up once in its life.
 *
 * The identifiers are kept with the answer: a service files a play by them, and a cache that forgot
 * them would send every later play of the same track without one.
 */
@Entity(tableName = "scrobble_lookup")
data class LookupEntity(
    @PrimaryKey val key: String,
    val artist: String,
    val title: String,
    val score: Int,
    val fetchedAt: Long,
    /** The recording's MBID, empty when the catalogue named no recording. */
    val mbid: String = "",
    /** The credit's act MBIDs, comma-separated, in credit order. */
    val artistMbids: String = "",
    /** The identified recording's first release; empty unless the recording was identified. */
    val releaseMbid: String = "",
    val releaseTitle: String = "",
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

/** One play, as it happened, so the same track can appear at every time it was heard. */
@Entity(tableName = "play_history", indices = [Index(value = ["owner", "playedAt"])])
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0L,
    @ColumnInfo(defaultValue = "0") val owner: Long,
    val trackId: Long,
    val playedAt: Long,
    /** How much of it was heard, or [UNMEASURED] for a play from before the app counted. */
    @ColumnInfo(defaultValue = "-1") val listenedMs: Long = UNMEASURED,
) {
    companion object {
        const val UNMEASURED = -1L
    }
}

/** A correction and the cached track it belongs to. */
data class CorrectedRow(val artist: String, val title: String, val json: String)

/** One play with what the statistics need of its track. */
data class PlayRow(
    val trackId: Long,
    val playedAt: Long,
    val listenedMs: Long,
    val title: String,
    val artist: String,
    val artworkUrl: String?,
    val duration: Long,
)

/** A track of a list that fills itself: enough to count it and draw its cover. */
data class MixRow(val id: Long, val artworkUrl: String?)

/**
 * How the catalogue spells one act, so a later reading of the same act is written the same way.
 *
 * The name the catalogue files an act under is the name every listener's library uses, and it is not
 * always the one the uploader typed: "MakerA" for an account called "Maker A". A per-track
 * cache settles that once per track, which still lets two uploads of the same act leave with two
 * spellings — and two artist pages for one act, each with half the plays.
 *
 * Two keys share the table, because two claims of different strength are worth remembering:
 *
 *  - `act:<folded name>` — learned *only* when the catalogue confirmed the exact recording this
 *    upload is, so the spelling is not a guess but the catalogue's own answer about this song. It
 *    applies to every later credit of that act, whoever uploaded it.
 *  - `account:<folded uploader>` — learned when the catalogue respelled the act the *account itself*
 *    is named after, without needing a recording: an upload called "Maker A" by the account
 *    "Maker A" can only be that act, so its spelling belongs to the account.
 */
@Entity(tableName = "canonical_artist")
data class CanonicalArtistEntity(
    @PrimaryKey val key: String,
    /** The spelling to write, as the catalogue files it. */
    val name: String,
    /** `act` or `account`, matching the key's prefix. */
    val kind: String,
    val learnedAt: Long,
)

/**
 * One scrobble on its way to one service: the queue and the history are the same rows.
 *
 * A row is written before anything is sent, so a play survives the process that heard it. [payload]
 * is the whole submission, and [account] is who it was heard as: a play waiting for one account is
 * never handed to another one that signs in later.
 */
@Entity(
    tableName = "scrobble_log",
    indices = [
        Index(value = ["service", "account", "startedAt", "trackId"], unique = true),
        Index(value = ["status"]),
    ],
)
data class ScrobbleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val trackId: Long,
    /** Epoch seconds, as the services count it. */
    val startedAt: Long,
    /** A `ScrobbleService` name. */
    val service: String,
    val account: String,
    val artist: String,
    val title: String,
    val payload: String,
    /** A `ScrobbleStatus` name. */
    val status: String,
    /** Why it is waiting or was refused, in words; empty when there is nothing to say. */
    val note: String = "",
    val attempts: Int = 0,
)

/** A scrobble with the cover of the track it was, for the history screen. */
data class ScrobbleLogRow(
    @Embedded val entry: ScrobbleEntity,
    val artworkUrl: String?,
)

/** An artist whose tracks the app must not pick by itself; see [app.norppa.data.BlockedArtists]. */
@Entity(tableName = "blocked_artist", primaryKeys = ["owner", "id"])
data class BlockedArtistEntity(
    val owner: Long,
    val id: Long,
    val name: String,
    val avatarUrl: String?,
    val blockedAt: Long,
)

/** The timed lyrics found for a track, or a remembered miss ([lrc] empty). */
@Entity(tableName = "lyrics_cache")
data class LyricsEntity(
    @PrimaryKey val trackId: Long,
    /** The artist and title they were looked up with: another reading of the track asks again. */
    val key: String,
    val lrc: String,
    val fetchedAt: Long,
)

/** The most recent play of a cached track. */
data class HistoryEntry(val playedAt: Long, @Embedded val track: TrackEntity)

/** Just the like timestamp of a cached track, for keeping order stable across syncs. */
data class LikedStamp(val id: Long, val likedAt: Long)

/** Read from a table, so that every open query answers again when the profile changes. */
private const val ACTIVE = "(SELECT owner FROM active_profile)"

private const val PLAYED = "play_history h JOIN track_cache t ON t.id = h.trackId AND h.owner = $ACTIVE"
private const val LIKED = "liked_track l JOIN track_cache t ON t.id = l.trackId AND l.owner = $ACTIVE"

@Dao
interface NorppaDb {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setActiveProfile(row: ActiveProfileEntity)

    @Query("DELETE FROM liked_track WHERE owner = :owner")
    suspend fun deleteLikes(owner: Long)

    @Query("DELETE FROM play_history WHERE owner = :owner")
    suspend fun deleteHistory(owner: Long)

    @Query("DELETE FROM blocked_artist WHERE owner = :owner")
    suspend fun deleteBlocks(owner: Long)

    @Query("SELECT * FROM download_owner")
    fun downloadOwners(): Flow<List<DownloadOwnerEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addDownloadOwners(rows: List<DownloadOwnerEntity>)

    @Query("DELETE FROM download_owner WHERE trackId = :trackId AND owner = :owner")
    suspend fun deleteDownloadOwner(trackId: Long, owner: Long)

    @Query("SELECT EXISTS (SELECT 1 FROM download_owner WHERE trackId = :trackId)")
    suspend fun isDownloadOwned(trackId: Long): Boolean

    @Query("DELETE FROM download_owner WHERE trackId = :trackId")
    suspend fun deleteDownloadOwners(trackId: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTracks(tracks: List<TrackEntity>)

    @Query("UPDATE track_cache SET title = :title, artist = :artist, artworkUrl = :artworkUrl, duration = :duration, json = :json WHERE id = :id")
    suspend fun updateTrackMeta(id: Long, title: String, artist: String, artworkUrl: String?, duration: Long, json: String)

    @Query("SELECT t.* FROM $LIKED ORDER BY l.likedAt DESC")
    fun likedTracks(): Flow<List<TrackEntity>>

    @Query("SELECT COUNT(*) FROM $LIKED")
    fun likedCount(): Flow<Int>

    @Query("SELECT t.artworkUrl FROM $LIKED ORDER BY l.likedAt DESC LIMIT 4")
    fun likedCovers(): Flow<List<String?>>

    @Query("SELECT trackId AS id, likedAt FROM liked_track WHERE owner = $ACTIVE")
    suspend fun likedStamps(): List<LikedStamp>

    @Query("SELECT trackId AS id, likedAt FROM liked_track WHERE owner = :owner")
    suspend fun likedStampsOf(owner: Long): List<LikedStamp>

    @Query("SELECT trackId FROM liked_track WHERE owner = $ACTIVE")
    fun likedIds(): Flow<List<Long>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putLikes(rows: List<LikeEntity>)

    @Query("DELETE FROM liked_track WHERE owner = :owner AND trackId IN (:trackIds)")
    suspend fun deleteLikes(owner: Long, trackIds: List<Long>)

    /** The stamp a like carried before an optimistic write, so a rollback restores it exactly. */
    @Query("SELECT likedAt FROM liked_track WHERE owner = :owner AND trackId = :trackId")
    suspend fun likedAt(owner: Long, trackId: Long): Long?

    @Insert
    suspend fun insertPlay(row: HistoryEntity): Long

    /** Never shorter than it was: two saves of one play may land in either order. */
    @Query("UPDATE play_history SET listenedMs = MAX(listenedMs, :listenedMs) WHERE rowId = :rowId")
    suspend fun setListened(rowId: Long, listenedMs: Long)

    @Query(
        "SELECT h.trackId, h.playedAt, h.listenedMs, t.title, t.artist, t.artworkUrl, t.duration " +
            "FROM $PLAYED WHERE h.playedAt >= :since ORDER BY h.playedAt"
    )
    fun plays(since: Long = 0L): Flow<List<PlayRow>>

    @Query("SELECT * FROM track_cache WHERE id IN (:ids)")
    suspend fun tracks(ids: List<Long>): List<TrackEntity>

    @Query("SELECT trackId FROM play_history WHERE owner = :owner UNION SELECT trackId FROM liked_track WHERE owner = :owner")
    suspend fun familiarTrackIds(owner: Long): List<Long>

    /** Everything that says something about the listener's taste: what they liked and what they played, latest first. */
    @Query(
        "SELECT t.* FROM track_cache t JOIN (" +
            "SELECT trackId, MAX(at) AS at FROM (" +
            "SELECT trackId, likedAt AS at FROM liked_track WHERE owner = $ACTIVE " +
            "UNION ALL SELECT trackId, playedAt AS at FROM play_history WHERE owner = $ACTIVE" +
            ") GROUP BY trackId) own ON own.trackId = t.id ORDER BY own.at DESC"
    )
    suspend fun ownTracks(): List<TrackEntity>

    @Query(
        "SELECT t.id, t.artworkUrl FROM $PLAYED " +
            "WHERE h.listenedMs < 0 OR h.listenedMs >= 30000 GROUP BY t.id HAVING COUNT(*) > 1 " +
            "ORDER BY COUNT(*) DESC, MAX(h.playedAt) DESC LIMIT 100"
    )
    fun mostPlayed(): Flow<List<MixRow>>

    @Query(
        "SELECT t.id, t.artworkUrl FROM $PLAYED " +
            "JOIN liked_track l ON l.trackId = t.id AND l.owner = h.owner GROUP BY t.id HAVING MAX(h.playedAt) < :before " +
            "ORDER BY MAX(h.playedAt) LIMIT 100"
    )
    fun likedButNotPlayedSince(before: Long): Flow<List<MixRow>>

    @Query(
        "SELECT t.id, t.artworkUrl FROM $LIKED " +
            "WHERE t.id NOT IN (SELECT trackId FROM play_history WHERE owner = $ACTIVE) ORDER BY l.likedAt DESC LIMIT 100"
    )
    fun likedButNeverPlayed(): Flow<List<MixRow>>

    @Query(
        "SELECT MAX(h.playedAt) AS playedAt, t.* FROM $PLAYED " +
            "WHERE :query = '' OR instr(lower(t.title || ' ' || t.artist), lower(:query)) > 0 GROUP BY t.id " +
            "ORDER BY MAX(h.playedAt) DESC, MAX(h.rowId) DESC LIMIT :limit"
    )
    fun recentHistory(limit: Int, query: String = ""): Flow<List<HistoryEntry>>

    @Query("SELECT COUNT(*) FROM play_history WHERE owner = $ACTIVE")
    fun historyCount(): Flow<Int>

    @Query("SELECT t.artworkUrl FROM $PLAYED GROUP BY t.id ORDER BY MAX(h.playedAt) DESC, MAX(h.rowId) DESC LIMIT 4")
    fun historyCovers(): Flow<List<String?>>

    /** Keeps the history bounded: everything older than the owner's newest [keep] plays goes. */
    @Query(
        "DELETE FROM play_history WHERE rowId IN " +
            "(SELECT rowId FROM play_history WHERE owner = :owner ORDER BY playedAt DESC LIMIT -1 OFFSET :keep)"
    )
    suspend fun pruneHistory(owner: Long, keep: Int)

    @Query("SELECT * FROM track_cache WHERE id = :id")
    suspend fun track(id: Long): TrackEntity?

    @Query("SELECT * FROM scrobble_fix WHERE trackId = :trackId")
    suspend fun fix(trackId: Long): FixEntity?

    /** Every correction with the upload it was made on. */
    @Query("SELECT f.artist, f.title, t.json FROM scrobble_fix f JOIN track_cache t ON t.id = f.trackId")
    suspend fun correctedTracks(): List<CorrectedRow>

    @Query("SELECT trackId FROM scrobble_fix")
    fun correctedIds(): Flow<List<Long>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putFix(row: FixEntity)

    @Query("DELETE FROM scrobble_fix WHERE trackId = :trackId")
    suspend fun deleteFix(trackId: Long)

    @Query("SELECT * FROM scrobble_lookup WHERE key = :key")
    suspend fun lookup(key: String): LookupEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putLookup(row: LookupEntity)

    @Query("DELETE FROM scrobble_lookup WHERE fetchedAt < :before")
    suspend fun pruneLookups(before: Long)

    @Query("SELECT * FROM canonical_artist")
    suspend fun canonicalArtists(): List<CanonicalArtistEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putCanonicalArtists(rows: List<CanonicalArtistEntity>)

    /**
     * Everything the catalogue has answered, forgotten: the per-track verdicts and the spellings
     * remembered per act. Both are caches of what a public service said, so clearing them costs
     * request time and nothing else — the next play asks again, which is the point of the setting.
     */
    @Query("DELETE FROM scrobble_lookup")
    suspend fun clearLookups()

    @Query("DELETE FROM canonical_artist")
    suspend fun clearCanonicalArtists()

    /**
     * Everything the app has seen that is not already in the liked set — those are learned from as
     * tracks, with their full publisher metadata, so they are left out here rather than counted twice.
     */
    @Query(
        "SELECT * FROM learn_sample WHERE id NOT IN (SELECT trackId FROM liked_track) " +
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

    /** The new row's id, or -1 when this play is already on file for this service. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addScrobble(row: ScrobbleEntity): Long

    @Update
    suspend fun updateScrobble(row: ScrobbleEntity)

    /** Fresh plays before ones that keep failing, so one bad row cannot hold up the rest. */
    @Query("SELECT * FROM scrobble_log WHERE status = 'WAITING' ORDER BY attempts, startedAt")
    suspend fun waitingScrobbles(): List<ScrobbleEntity>

    @Query(
        "SELECT s.*, t.artworkUrl AS artworkUrl FROM scrobble_log s " +
            "LEFT JOIN track_cache t ON t.id = s.trackId ORDER BY s.startedAt DESC, s.id LIMIT :limit"
    )
    fun scrobbleLog(limit: Int): Flow<List<ScrobbleLogRow>>

    /** Keeps the history bounded. What is still waiting is not history yet and is never pruned here. */
    @Query(
        "DELETE FROM scrobble_log WHERE status != 'WAITING' AND id IN " +
            "(SELECT id FROM scrobble_log WHERE status != 'WAITING' ORDER BY startedAt DESC LIMIT -1 OFFSET :keep)"
    )
    suspend fun pruneScrobbles(keep: Int)

    @Query("SELECT * FROM blocked_artist WHERE owner = $ACTIVE ORDER BY blockedAt DESC")
    fun blockedArtists(): Flow<List<BlockedArtistEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun blockArtist(row: BlockedArtistEntity)

    @Query("DELETE FROM blocked_artist WHERE owner = :owner AND id = :id")
    suspend fun unblockArtist(owner: Long, id: Long)

    /** A cached track keeps its uploader only inside its JSON, always written as `"user":{"id":…,`. */
    @Query(
        "SELECT t.id FROM track_cache t JOIN blocked_artist b " +
            "ON b.owner = $ACTIVE AND t.json LIKE '%\"user\":{\"id\":' || b.id || ',%'"
    )
    fun blockedTrackIds(): Flow<List<Long>>

    @Query("SELECT * FROM lyrics_cache WHERE trackId = :trackId")
    suspend fun lyrics(trackId: Long): LyricsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putLyrics(row: LyricsEntity)
}

@Database(
    entities = [
        TrackEntity::class,
        LookupEntity::class,
        SampleEntity::class,
        HistoryEntity::class,
        FixEntity::class,
        CanonicalArtistEntity::class,
        ScrobbleEntity::class,
        BlockedArtistEntity::class,
        LyricsEntity::class,
        ActiveProfileEntity::class,
        LikeEntity::class,
        DownloadOwnerEntity::class,
    ],
    version = 15,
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

        /**
         * Adds the remembered artist spellings. A new table, so every existing row stays where it is:
         * the memory is learned again from the next play, and nothing already in the database is
         * affected by its absence.
         */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `canonical_artist` (" +
                        "`key` TEXT NOT NULL, `name` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
                        "`learnedAt` INTEGER NOT NULL, PRIMARY KEY(`key`))"
                )
            }
        }

        /**
         * Adds the identified recording's first release to the lookup cache, so a play inside the
         * cache window keeps the album and the release id the verdict found.
         */
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `scrobble_lookup` ADD COLUMN `releaseMbid` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `scrobble_lookup` ADD COLUMN `releaseTitle` TEXT NOT NULL DEFAULT ''")
            }
        }

        /** Adds how much of each play was heard. Plays already on file say that nobody measured. */
        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `play_history` ADD COLUMN `listenedMs` INTEGER NOT NULL DEFAULT -1")
            }
        }

        /** Adds the blocked artists and the lyrics cache. New tables: no existing row is touched. */
        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `blocked_artist` (`id` INTEGER NOT NULL, `name` TEXT NOT NULL, " +
                        "`avatarUrl` TEXT, `blockedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `lyrics_cache` (`trackId` INTEGER NOT NULL, `key` TEXT NOT NULL, " +
                        "`lrc` TEXT NOT NULL, `fetchedAt` INTEGER NOT NULL, PRIMARY KEY(`trackId`))"
                )
            }
        }

        /** Gives likes, plays and blocked artists an owner: [owner], who had the app to themselves until now. */
        fun migration14To15(owner: Long) = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) = migrationTo15(owner).forEach(db::execSQL)
        }

        internal fun migrationTo15(owner: Long): List<String> = listOf(
            "CREATE TABLE `active_profile` (`id` INTEGER NOT NULL, `owner` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "INSERT INTO active_profile VALUES (0, $owner)",
            "CREATE TABLE `download_owner` (`owner` INTEGER NOT NULL, `trackId` INTEGER NOT NULL, PRIMARY KEY(`owner`, `trackId`))",
            "CREATE TABLE `liked_track` (`owner` INTEGER NOT NULL, `trackId` INTEGER NOT NULL, " +
                "`likedAt` INTEGER NOT NULL, PRIMARY KEY(`owner`, `trackId`))",
            "INSERT INTO liked_track SELECT $owner, id, likedAt FROM track_cache WHERE liked = 1",
            "CREATE TABLE `track_new` (`id` INTEGER NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, " +
                "`artworkUrl` TEXT, `duration` INTEGER NOT NULL, `json` TEXT NOT NULL, PRIMARY KEY(`id`))",
            "INSERT INTO track_new SELECT id, title, artist, artworkUrl, duration, json FROM track_cache",
            "DROP TABLE track_cache",
            "ALTER TABLE track_new RENAME TO track_cache",
            "ALTER TABLE `play_history` ADD COLUMN `owner` INTEGER NOT NULL DEFAULT 0",
            "UPDATE play_history SET owner = $owner",
            "CREATE INDEX `index_play_history_owner_playedAt` ON `play_history` (`owner`, `playedAt`)",
            "CREATE TABLE `blocked_new` (`owner` INTEGER NOT NULL, `id` INTEGER NOT NULL, `name` TEXT NOT NULL, " +
                "`avatarUrl` TEXT, `blockedAt` INTEGER NOT NULL, PRIMARY KEY(`owner`, `id`))",
            "INSERT INTO blocked_new SELECT $owner, id, name, avatarUrl, blockedAt FROM blocked_artist",
            "DROP TABLE blocked_artist",
            "ALTER TABLE blocked_new RENAME TO blocked_artist",
        )

        /** Adds the scrobble queue and history. A new table: no existing row is touched. */
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `scrobble_log` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `trackId` INTEGER NOT NULL, " +
                        "`startedAt` INTEGER NOT NULL, `service` TEXT NOT NULL, `account` TEXT NOT NULL, " +
                        "`artist` TEXT NOT NULL, `title` TEXT NOT NULL, `payload` TEXT NOT NULL, " +
                        "`status` TEXT NOT NULL, `note` TEXT NOT NULL, `attempts` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_scrobble_log_service_account_startedAt_trackId` " +
                        "ON `scrobble_log` (`service`, `account`, `startedAt`, `trackId`)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_scrobble_log_status` ON `scrobble_log` (`status`)")
            }
        }

        /**
         * Adds the catalogue identifiers to the lookup cache, so a play inside the cache window carries
         * the same recording as the one that filled it.
         */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `scrobble_lookup` ADD COLUMN `mbid` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `scrobble_lookup` ADD COLUMN `artistMbids` TEXT NOT NULL DEFAULT ''")
            }
        }

        /**
         * Adds the remembered corrections. One row per track the listener has fixed, keyed by SoundCloud
         * id: a new table, so no existing row is touched.
         */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `scrobble_fix` (" +
                        "`trackId` INTEGER NOT NULL, `artist` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                        "`savedAt` INTEGER NOT NULL, PRIMARY KEY(`trackId`))"
                )
            }
        }

        /**
         * Adds the listening history. The old `track_cache.playedAt` column only ever held the last
         * play of a track, so each of those stamps becomes one history row — the moments the app
         * already knew about — and every play from here on adds its own.
         */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `play_history` (" +
                        "`rowId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`trackId` INTEGER NOT NULL, `playedAt` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "INSERT INTO play_history (trackId, playedAt) " +
                        "SELECT id, playedAt FROM track_cache WHERE playedAt > 0"
                )
            }
        }
    }
}
