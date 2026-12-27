package com.fergolde.velodrome.presentation.screen.home

import androidx.compose.runtime.Immutable

import com.fergolde.velodrome.domain.model.Album
import com.fergolde.velodrome.domain.model.Playlist

/**
 * UI State for the Home screen.
 * Represents the complete state of the HomeScreen UI.
 */
@Immutable
data class HomeUiState(
    // True until at least one section has loaded.
    val isLoading: Boolean = true,

    // True mientras se resuelve el Top 100 al pulsar su tarjeta: la primera
    // vez son 51 peticiones y la tarjeta debe dar feedback (y bloquear un
    // segundo toque). Separado de `isLoading`, que es el esqueleto de la
    // pantalla y lo apagan cuatro loaders distintos.
    val isLoadingTopTracks: Boolean = false,

    // Recently added albums (RecentlyAdded section)
    val latestAlbums: List<Album> = emptyList(),

    // Most played albums (MostPlayed section)
    val topAlbums: List<Album> = emptyList(),

    // Recently played albums
    val recentlyPlayedAlbums: List<Album> = emptyList(),

    // Random albums
    val randomAlbums: List<Album> = emptyList(),

    // Server playlists (incl. AudioMuse auto-generated)
    val playlists: List<Playlist> = emptyList()
)