package com.fergolde.velodrome.presentation.screen.artists

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.fergolde.velodrome.domain.model.Artist
import com.fergolde.velodrome.domain.model.Track
import com.fergolde.velodrome.domain.repository.ArtistRepository
import com.fergolde.velodrome.domain.usecase.ArtistUseCases
import com.fergolde.velodrome.domain.usecase.TrackUseCases
import com.fergolde.velodrome.presentation.audio.SmartRadioEngine
import com.fergolde.velodrome.presentation.player.PlayerManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

@Immutable
data class ArtistsUiState(
    val searchQuery: String = "",
    val searchResults: List<Artist> = emptyList(),
    val isSearching: Boolean = false
)

@HiltViewModel
class ArtistsViewModel @Inject constructor(
    private val artistRepository: ArtistRepository,
    private val artistUseCases: ArtistUseCases,
    private val playerManager: PlayerManager,
    private val trackUseCases: TrackUseCases,
    private val smartRadioEngine: SmartRadioEngine
) : ViewModel() {

    private val _uiState = MutableStateFlow(ArtistsUiState())
    val uiState: StateFlow<ArtistsUiState> = _uiState.asStateFlow()

    private val searchQuery = MutableStateFlow("")

    // room-paging invalida la fuente ante cualquier escritura en la tabla
    // (también un UPDATE), así que ya no hace falta invalidarla a mano ni
    // contar filas: sin el antiguo debounce de 500 ms, cada lote guardado
    // por la sincronización puede recargar la lista en pantalla.
    val pagedArtists: Flow<PagingData<Artist>> = Pager(
        config = PagingConfig(pageSize = 20, prefetchDistance = 5, enablePlaceholders = false),
        pagingSourceFactory = {
            artistRepository.getArtistsPaged()
        }
    ).flow.cachedIn(viewModelScope)

    init {
        observeSearch()
    }

    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    private fun observeSearch() {
        viewModelScope.launch {
            searchQuery
                .debounce(500L.milliseconds) // Espera 500 ms tras dejar de escribir
                .distinctUntilChanged() // No busca si la query es idéntica a la anterior
                .flatMapLatest { query ->
                    if (query.isBlank()) {
                        flowOf(emptyList())
                    } else {
                        flowOf(artistRepository.searchLocal(query))
                    }
                }.collect { results ->
                    _uiState.update {
                        it.copy(
                            searchResults = results,
                            isSearching = searchQuery.value.isNotBlank()
                        )
                    }
                }
        }
    }

    fun onSearchQueryChange(query: String) {
        searchQuery.value = query
        _uiState.update { it.copy(searchQuery = query, isSearching = query.isNotBlank()) }
    }

    fun onPlayArtistNow(artist: Artist) {
        smartRadioEngine.stopRadio()
        viewModelScope.launch {
            val allTracks = gatherTracksForArtist(artist)
            playerManager.playNow(allTracks)
        }
    }

    fun onPlayArtistNext(artist: Artist) {
        smartRadioEngine.stopRadio()
        viewModelScope.launch {
            val allTracks = gatherTracksForArtist(artist)
            playerManager.playNext(allTracks)
        }
    }

    fun onAddArtistToQueue(artist: Artist) {
        smartRadioEngine.stopRadio()
        viewModelScope.launch {
            val allTracks = gatherTracksForArtist(artist)
            playerManager.addToQueue(allTracks)
        }
    }

    private suspend fun gatherTracksForArtist(artist: Artist): List<Track> {
        val artistWithAlbums = artistUseCases.getArtist(artist.id).getOrNull() ?: return emptyList()
        return trackUseCases.gatherArtistTracks(artistWithAlbums.albums)
    }
}