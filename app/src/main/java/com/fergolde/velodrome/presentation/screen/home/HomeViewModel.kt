package com.fergolde.velodrome.presentation.screen.home

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fergolde.velodrome.data.remote.runCatchingWithCancellation
import com.fergolde.velodrome.data.worker.SyncLibraryWorker
import com.fergolde.velodrome.domain.usecase.AlbumUseCases
import com.fergolde.velodrome.domain.usecase.PlaylistUseCases
import com.fergolde.velodrome.domain.usecase.TrackUseCases
import com.fergolde.velodrome.presentation.audio.RadioContext
import com.fergolde.velodrome.presentation.audio.SmartRadioEngine
import com.fergolde.velodrome.di.DefaultDispatcher
import com.fergolde.velodrome.presentation.player.PlayerManager
import com.fergolde.velodrome.util.shuffledWithArtistSpacing
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * ViewModel for the Navidrome Home Screen.
 * Manages the state of all home screen features including:
 * - Recently added albums
 * - Most played albums
 * - Initial sync to local DB for search
 */
@HiltViewModel
class HomeViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val albumUseCases: AlbumUseCases,
    private val trackUseCases: TrackUseCases,
    private val playlistUseCases: PlaylistUseCases,
    private val playerManager: PlayerManager,
    private val smartRadioEngine: SmartRadioEngine,
    @DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    init {
        syncIfEmpty()
        loadInitialData()
    }

    private fun syncIfEmpty() {
        viewModelScope.launch {
            // Single owner of library sync: delegate to WorkManager instead of calling
            // use cases directly, avoiding duplicate network work on the UI scope.
            if (albumUseCases.albumCount() == 0) {
                SyncLibraryWorker.enqueueImmediate(context)
            }
        }
    }

    /**
     * Loads all initial data for the home screen.
     * Called on ViewModel initialization.
     */
    private fun loadInitialData() {
        loadLatestAlbums()
        loadTopAlbums()
        loadRecentlyPlayedAlbums()
        loadRandomAlbums()
        loadPlaylists()
    }

    /**
     * Loads the latest added albums.
     * @param size Number of albums to fetch
     */
    fun loadLatestAlbums(size: Int = 20) {
        viewModelScope.launch {
            albumUseCases.getLatestAlbums(size)
                .onSuccess { albums ->
                    _uiState.update { it.copy(latestAlbums = albums, isLoading = false) }
                }
        }
    }

    /**
     * Loads the most played albums.
     * @param size Number of albums to fetch
     */
    fun loadTopAlbums(size: Int = 20) {
        viewModelScope.launch {
            albumUseCases.getTopAlbums(size)
                .onSuccess { albums ->
                    _uiState.update {
                        it.copy(topAlbums = albums, isLoading = false)
                    }
                }
        }
    }

    /**
     * Loads recently played albums.
     */
    fun loadRecentlyPlayedAlbums(size: Int = 20) {
        viewModelScope.launch {
            albumUseCases.getRecentlyPlayedAlbums(size)
                .onSuccess { albums ->
                    _uiState.update {
                        it.copy(recentlyPlayedAlbums = albums, isLoading = false)
                    }
                }
        }
    }

    /**
     * Loads random albums.
     */
    fun loadRandomAlbums(size: Int = 20) {
        viewModelScope.launch {
            albumUseCases.getRandomAlbums(size)
                .onSuccess { albums ->
                    _uiState.update {
                        it.copy(randomAlbums = albums, isLoading = false)
                    }
                }
        }
    }

    private fun loadPlaylists() {
        viewModelScope.launch {
            runCatchingWithCancellation {
                playlistUseCases.getPlaylists().getOrDefault(emptyList())
            }.onSuccess { list ->
                _uiState.update { it.copy(playlists = list.take(10), isLoading = false) }
            }
        }
    }

    /**
     * Plays a random playlist from all available albums.
     * Uses SmartRadioEngine for shuffle logic.
     */
    fun playShuffle() {
        viewModelScope.launch {
            smartRadioEngine.startRadio(RadioContext.Random)
        }
    }

    /**
     * Plays the Top 100 most played songs.
     */
    fun playTop100() {
        // Guarda de reentrada: un segundo toque mientras dura el primer
        // fetch no debe lanzar otra tanda de 51 peticiones.
        if (_uiState.value.isLoadingTopTracks) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingTopTracks = true) }
            try {
                trackUseCases.getTopGlobalTracks(size = 100).onSuccess { tracks ->
                    if (tracks.isNotEmpty()) {
                        val shuffled = withContext(defaultDispatcher) {
                            tracks.shuffledWithArtistSpacing()
                        }
                        playerManager.playNow(shuffled)
                        playerManager.setLoadMoreCallback { /* no auto-load for static list */ }
                    }
                }
            } finally {
                _uiState.update { it.copy(isLoadingTopTracks = false) }
            }
        }
    }

    /**
     * Plays only locally cached/offline tracks.
     */
    fun playOfflineOnly() {
        viewModelScope.launch {
            val offlineTracks = trackUseCases.getOfflineTracks()
            if (offlineTracks.isNotEmpty()) {
                val shuffled = withContext(defaultDispatcher) {
                    offlineTracks.shuffledWithArtistSpacing()
                }
                playerManager.playNow(shuffled)
                playerManager.setLoadMoreCallback { /* no auto-load for offline list */ }
            }
        }
    }

    /**
     * Starts the discovery radio mode with random songs.
     */
    fun playDiscovery() {
        smartRadioEngine.startRadio(RadioContext.Random)
    }

}