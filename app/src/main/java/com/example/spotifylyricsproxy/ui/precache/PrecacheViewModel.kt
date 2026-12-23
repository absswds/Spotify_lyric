package com.example.spotifylyricsproxy.ui.precache

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.spotifylyricsproxy.R
import com.example.spotifylyricsproxy.database.AppDatabase
import com.example.spotifylyricsproxy.database.entity.PlaylistCacheJobEntity
import com.example.spotifylyricsproxy.spotify.auth.NotSignedInException
import com.example.spotifylyricsproxy.spotify.auth.SpotifyAuth
import com.example.spotifylyricsproxy.spotify.auth.authorizedBody
import com.example.spotifylyricsproxy.spotify.webapi.SpotifyPlaylistItem
import com.example.spotifylyricsproxy.spotify.webapi.SpotifyWebApiClient
import com.example.spotifylyricsproxy.worker.PlaylistPrecacheWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import retrofit2.HttpException
import java.util.UUID

data class PrecacheProgress(
    val isRunning: Boolean = false,
    val progressPercent: Int = 0,
    val totalTracks: Int = 0,
    val cachedTracks: Int = 0,
    val failedTracks: Int = 0,
    val notFoundTracks: Int = 0,
    val isError: Boolean = false,
    val errorMessage: String? = null
)

class PrecacheViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase.getInstance(application)
    private val workManager = WorkManager.getInstance(application)

    private val _isAuthorized = MutableStateFlow(SpotifyAuth.session.signedIn.value)
    val isAuthorized: StateFlow<Boolean> = _isAuthorized.asStateFlow()

    private val _playlists = MutableStateFlow<List<SpotifyPlaylistItem>>(emptyList())
    val playlists: StateFlow<List<SpotifyPlaylistItem>> = _playlists.asStateFlow()

    private val _currentUserId = MutableStateFlow("")
    val currentUserId: StateFlow<String> = _currentUserId.asStateFlow()

    private val _cachedJobs = MutableStateFlow<List<PlaylistCacheJobEntity>>(emptyList())
    val cachedJobs: StateFlow<List<PlaylistCacheJobEntity>> = _cachedJobs.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _progressMap = MutableStateFlow<Map<String, PrecacheProgress>>(emptyMap())
    val progressMap: StateFlow<Map<String, PrecacheProgress>> = _progressMap.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private var loadJob: Job? = null

    /** Jobs seen unfinished by this screen: only their outcome is worth a message. */
    private val runningWork = mutableSetOf<UUID>()

    init {
        viewModelScope.launch {
            db.playlistCacheJobDao().observeAll().collect { jobs ->
                _cachedJobs.value = jobs
            }
        }
        viewModelScope.launch {
            SpotifyAuth.session.signedIn.collect { signedIn ->
                _isAuthorized.value = signedIn
                if (signedIn) {
                    loadPlaylists()
                } else {
                    _playlists.value = emptyList()
                    _currentUserId.value = ""
                }
            }
        }
        viewModelScope.launch {
            workManager.getWorkInfosByTagFlow(PlaylistPrecacheWorker.WORK_TAG).collect(::showPrecacheWork)
        }
    }

    fun authorize() = SpotifyAuth.requestLogin()

    fun loadPlaylists() {
        if (!SpotifyAuth.session.signedIn.value) return
        loadJob?.cancel()
        _isLoading.value = true
        loadJob = viewModelScope.launch {
            try {
                val me = SpotifyAuth.session.authorizedBody { SpotifyWebApiClient.api.getMe(auth = it) }
                _currentUserId.value = me.id
                val playlists = SpotifyAuth.session.authorizedBody { SpotifyWebApiClient.api.getPlaylists(auth = it) }.items
                Log.i(
                    "PrecacheVM",
                    "Got ${playlists.size} playlists; ${playlists.count { it.canReadItems(me.id) }} can be precached"
                )
                _playlists.value = playlists
            } catch (e: CancellationException) {
                throw e
            } catch (e: NotSignedInException) {
                _toastMessage.value = getString(R.string.error_auth_required)
            } catch (e: Exception) {
                Log.e("PrecacheVM", "Failed to load playlists", e)
                _playlists.value = emptyList()
                // A 401 that survived a token renewal: the authorization itself is gone.
                if (e is HttpException && e.code() == 401) SpotifyAuth.session.signOut()
                _toastMessage.value = getString(
                    if (e is HttpException && e.code() == 401) R.string.error_auth_required
                    else R.string.playlist_load_failed
                )
            }
            _isLoading.value = false
        }
    }

    fun precachePlaylist(playlist: SpotifyPlaylistItem) {
        if (!playlist.canReadItems(_currentUserId.value)) {
            _toastMessage.value = getApplication<Application>().getString(R.string.precache_owner_only, playlist.tracks.total)
            return
        }
        // Show it right away; the job reports real numbers once it has the track list.
        _progressMap.update {
            it + (playlist.id to PrecacheProgress(isRunning = true, totalTracks = playlist.tracks.total.coerceAtLeast(1)))
        }
        _toastMessage.value = getString(R.string.precache_cd_start) + " ${playlist.name}..."
        PlaylistPrecacheWorker.enqueue(getApplication(), playlist.id, playlist.name)
    }

    private fun showPrecacheWork(infos: List<WorkInfo>) {
        for (info in infos) {
            val playlistId = PlaylistPrecacheWorker.playlistIdOf(info.tags) ?: continue
            if (!info.state.isFinished) {
                runningWork += info.id
                val data = info.progress
                val total = data.getInt(PlaylistPrecacheWorker.KEY_TOTAL, 0)
                _progressMap.update { map ->
                    val previous = map[playlistId] ?: PrecacheProgress()
                    map + (playlistId to previous.copy(
                        isRunning = true,
                        isError = false,
                        totalTracks = if (total > 0) total else previous.totalTracks,
                        progressPercent = if (total > 0) data.getInt(PlaylistPrecacheWorker.KEY_DONE, 0) * 100 / total else 0,
                        cachedTracks = data.getInt(PlaylistPrecacheWorker.KEY_CACHED, 0),
                        failedTracks = data.getInt(PlaylistPrecacheWorker.KEY_FAILED, 0),
                        notFoundTracks = data.getInt(PlaylistPrecacheWorker.KEY_NOT_FOUND, 0)
                    ))
                }
            } else if (runningWork.remove(info.id)) {
                val output = info.outputData
                when (info.state) {
                    WorkInfo.State.SUCCEEDED -> {
                        val total = output.getInt(PlaylistPrecacheWorker.KEY_TOTAL, 0)
                        _toastMessage.value = if (total == 0) getString(R.string.precache_empty)
                        else getApplication<Application>().getString(
                            R.string.precache_complete_format,
                            output.getInt(PlaylistPrecacheWorker.KEY_CACHED, 0),
                            total
                        )
                        _progressMap.update { it - playlistId }
                    }
                    WorkInfo.State.FAILED -> {
                        val message = output.getString(PlaylistPrecacheWorker.KEY_ERROR)
                        _progressMap.update {
                            it + (playlistId to PrecacheProgress(isError = true, errorMessage = message))
                        }
                        _toastMessage.value = getString(R.string.error_precache_failed) + ": " + message.orEmpty()
                    }
                    else -> _progressMap.update { it - playlistId }
                }
            }
        }
    }

    private fun getString(id: Int): String = getApplication<Application>().getString(id)

    fun clearToast() {
        _toastMessage.value = null
    }

    fun logout() {
        workManager.cancelAllWorkByTag(PlaylistPrecacheWorker.WORK_TAG)
        SpotifyAuth.session.signOut()
    }

    fun isPlaylistCacheable(playlist: SpotifyPlaylistItem): Boolean =
        playlist.canReadItems(_currentUserId.value)

    private fun SpotifyPlaylistItem.canReadItems(currentUserId: String): Boolean {
        if (currentUserId.isBlank()) return false
        return collaborative || owner?.id == currentUserId
    }
}
