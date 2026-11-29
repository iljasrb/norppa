package app.norppa.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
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

/** Just the like timestamp of a cached track, for keeping order stable across syncs. */
data class LikedStamp(val id: Long, val likedAt: Long)

@Entity(tableName = "playlist_cache")
data class PlaylistEntity(
    @PrimaryKey val id: Long,
    val title: String,
    val artworkUrl: String?,
    val trackCount: Int,
    val json: String,
    val fetchedAt: Long = 0L,
)

@Dao
interface NorppaDb {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTracks(tracks: List<TrackEntity>)

    @Query("UPDATE track_cache SET title = :title, artist = :artist, artworkUrl = :artworkUrl, duration = :duration, json = :json WHERE id = :id")
    suspend fun updateTrackMeta(id: Long, title: String, artist: String, artworkUrl: String?, duration: Long, json: String)

    @Query("SELECT * FROM track_cache WHERE liked = 1 ORDER BY likedAt DESC")
    fun likedTracks(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM track_cache WHERE liked = 1 ORDER BY likedAt DESC")
    suspend fun likedTracksOnce(): List<TrackEntity>

    @Query("SELECT id, likedAt FROM track_cache WHERE liked = 1")
    suspend fun likedStamps(): List<LikedStamp>

    @Query("SELECT id FROM track_cache WHERE liked = 1")
    fun likedIds(): Flow<List<Long>>

    @Query("SELECT id FROM track_cache WHERE liked = 1")
    suspend fun likedIdsOnce(): List<Long>

    @Query("UPDATE track_cache SET liked = :liked, likedAt = :at WHERE id = :id")
    suspend fun setLiked(id: Long, liked: Boolean, at: Long)

    @Query("SELECT * FROM track_cache WHERE playedAt > 0 ORDER BY playedAt DESC LIMIT 20")
    fun recentlyPlayed(): Flow<List<TrackEntity>>

    @Query("UPDATE track_cache SET playedAt = :at WHERE id = :id")
    suspend fun markPlayed(id: Long, at: Long)

    @Query("SELECT * FROM track_cache WHERE id = :id")
    suspend fun track(id: Long): TrackEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putPlaylists(playlists: List<PlaylistEntity>)

    @Query("SELECT * FROM playlist_cache ORDER BY fetchedAt DESC")
    fun playlists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlist_cache WHERE id = :id")
    suspend fun playlist(id: Long): PlaylistEntity?

    @Query("DELETE FROM track_cache WHERE liked = 0 AND playedAt = 0")
    suspend fun prune()
}

@Database(
    entities = [TrackEntity::class, PlaylistEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class NorppaDatabase : RoomDatabase() {
    abstract fun db(): NorppaDb
}
