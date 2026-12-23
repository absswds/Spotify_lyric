package com.example.spotifylyricsproxy.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.spotifylyricsproxy.database.entity.RejectedLyricMatchEntity

@Dao
interface RejectedLyricMatchDao {

    @Query("SELECT * FROM rejected_lyric_matches WHERE spotify_track_id = :trackId")
    suspend fun getByTrackId(trackId: String): List<RejectedLyricMatchEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: RejectedLyricMatchEntity)

    @Query("DELETE FROM rejected_lyric_matches WHERE spotify_track_id = :trackId AND source_lyric_id = :sourceLyricId")
    suspend fun remove(trackId: String, sourceLyricId: String)
}
