package com.example.spotifylyricsproxy.spotify.webapi

import com.google.gson.annotations.SerializedName
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Path
import retrofit2.http.Query

interface SpotifyWebApi {

    @GET("v1/me")
    suspend fun getMe(
        @Header("Authorization") auth: String
    ): SpotifyUserProfile

    @GET("v1/me/playlists")
    suspend fun getPlaylists(
        @Header("Authorization") auth: String,
        @Query("limit") limit: Int = 50,
        @Query("offset") offset: Int = 0
    ): SpotifyPlaylistResponse

    @GET("v1/playlists/{id}/items")
    suspend fun getPlaylistTracks(
        @Header("Authorization") auth: String,
        @Path("id") playlistId: String,
        @Query("limit") limit: Int = 100,
        @Query("offset") offset: Int = 0,
        @Query("market") market: String = "from_token"
    ): SpotifyPlaylistTracksResponse

    // Playback control on the active Connect device (scope user-modify-playback-state).
    @retrofit2.http.PUT("v1/me/player/play")
    suspend fun resume(@Header("Authorization") auth: String): retrofit2.Response<Unit>

    @retrofit2.http.PUT("v1/me/player/pause")
    suspend fun pause(@Header("Authorization") auth: String): retrofit2.Response<Unit>

    @retrofit2.http.POST("v1/me/player/next")
    suspend fun next(@Header("Authorization") auth: String): retrofit2.Response<Unit>

    @retrofit2.http.POST("v1/me/player/previous")
    suspend fun previous(@Header("Authorization") auth: String): retrofit2.Response<Unit>

    @retrofit2.http.PUT("v1/me/player/seek")
    suspend fun seek(@Header("Authorization") auth: String, @Query("position_ms") positionMs: Long): retrofit2.Response<Unit>

    @retrofit2.http.PUT("v1/me/player/shuffle")
    suspend fun shuffle(@Header("Authorization") auth: String, @Query("state") state: Boolean): retrofit2.Response<Unit>

    /** [state]: "track", "context" or "off". */
    @retrofit2.http.PUT("v1/me/player/repeat")
    suspend fun repeat(@Header("Authorization") auth: String, @Query("state") state: String): retrofit2.Response<Unit>

    /** Upcoming tracks (scope user-read-playback-state). */
    @GET("v1/me/player/queue")
    suspend fun getQueue(@Header("Authorization") auth: String): retrofit2.Response<SpotifyQueue>

    /** 204 (no body) when nothing is playing on any device. */
    @GET("v1/me/player")
    suspend fun getPlayer(
        @Header("Authorization") auth: String
    ): retrofit2.Response<SpotifyPlayerState>

    @GET("v1/tracks/{id}")
    suspend fun getTrack(
        @Header("Authorization") auth: String,
        @Path("id") trackId: String
    ): SpotifyTrack?
}

data class SpotifyPlaylistResponse(
    @SerializedName("items") private val _items: List<SpotifyPlaylistItem>? = null,
    val total: Int = 0
) {
    val items: List<SpotifyPlaylistItem> get() = _items.orEmpty()
}

data class SpotifyPlaylistItem(
    @SerializedName("id") private val _id: String? = null,
    @SerializedName("name") private val _name: String? = null,
    val description: String? = null,
    val collaborative: Boolean = false,
    val owner: SpotifyPlaylistOwner? = null,
    @SerializedName("items") private val _tracks: SpotifyPlaylistTracksInfo? = null,
    @SerializedName("tracks") private val _legacyTracks: SpotifyPlaylistTracksInfo? = null,
    @SerializedName("images") private val _images: List<SpotifyImage>? = null
) {
    val id: String get() = _id.orEmpty()
    val name: String get() = _name.orEmpty()
    val tracks: SpotifyPlaylistTracksInfo get() = _tracks ?: _legacyTracks ?: SpotifyPlaylistTracksInfo()
    val images: List<SpotifyImage> get() = _images.orEmpty()
}

data class SpotifyPlaylistOwner(
    @SerializedName("id") private val _id: String? = null,
    @SerializedName("display_name")
    val displayName: String? = null
) {
    val id: String get() = _id.orEmpty()
}

data class SpotifyPlaylistTracksInfo(
    val total: Int = 0
)

data class SpotifyPlaylistTracksResponse(
    @SerializedName("items") private val _items: List<SpotifyPlaylistTrackItem>? = null,
    val total: Int = 0
) {
    val items: List<SpotifyPlaylistTrackItem> get() = _items.orEmpty()
}

data class SpotifyPlaylistTrackItem(
    @SerializedName("item")
    private val item: SpotifyTrack? = null,
    @SerializedName("track")
    private val legacyTrack: SpotifyTrack? = null
) {
    val track: SpotifyTrack?
        get() = item ?: legacyTrack
}

data class SpotifyTrack(
    @SerializedName("id") private val _id: String? = null,
    @SerializedName("uri") private val _uri: String? = null,
    @SerializedName("name") private val _name: String? = null,
    @SerializedName("artists") private val _artists: List<SpotifyArtist>? = null,
    val album: SpotifyAlbum? = null,
    @SerializedName("duration_ms")
    val durationMs: Long = 0
) {
    val id: String get() = _id.orEmpty()
    val uri: String get() = _uri.orEmpty()
    val name: String get() = _name.orEmpty()
    val artists: List<SpotifyArtist> get() = _artists.orEmpty()
}

data class SpotifyPlayerState(
    @SerializedName("is_playing")
    val isPlaying: Boolean = false,
    @SerializedName("progress_ms")
    val progressMs: Long? = null,
    val item: SpotifyTrack? = null,
    val device: SpotifyDevice? = null,
    @SerializedName("shuffle_state")
    val shuffleState: Boolean = false,
    /** "off", "track" or "context". */
    @SerializedName("repeat_state") private val _repeatState: String? = null
) {
    val repeatState: String get() = _repeatState ?: "off"
}

data class SpotifyQueue(
    @SerializedName("queue") private val _queue: List<SpotifyTrack>? = null
) {
    val queue: List<SpotifyTrack> get() = _queue.orEmpty()
}

data class SpotifyDevice(
    @SerializedName("id") private val _id: String? = null,
    @SerializedName("name") private val _name: String? = null,
    /** "Smartphone", "Tablet", "Computer", "Speaker", ... */
    @SerializedName("type") private val _type: String? = null
) {
    val id: String get() = _id.orEmpty()
    val name: String get() = _name.orEmpty()
    val type: String get() = _type.orEmpty()
}

data class SpotifyArtist(
    @SerializedName("name") private val _name: String? = null
) {
    val name: String get() = _name.orEmpty()
}

data class SpotifyAlbum(
    @SerializedName("name") private val _name: String? = null,
    @SerializedName("images") private val _images: List<SpotifyImage>? = null
) {
    val name: String get() = _name.orEmpty()
    val images: List<SpotifyImage> get() = _images.orEmpty()
}

data class SpotifyImage(
    @SerializedName("url") private val _url: String? = null,
    val width: Int? = null,
    val height: Int? = null
) {
    val url: String get() = _url.orEmpty()
}

data class SpotifyUserProfile(
    @SerializedName("display_name")
    val displayName: String? = null,
    @SerializedName("id") private val _id: String? = null,
    val email: String? = null
) {
    val id: String get() = _id.orEmpty()
}
