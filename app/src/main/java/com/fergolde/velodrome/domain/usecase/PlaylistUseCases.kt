package com.fergolde.velodrome.domain.usecase

import com.fergolde.velodrome.domain.model.Playlist
import com.fergolde.velodrome.domain.repository.PlaylistRepository
import javax.inject.Inject

/**
 * Playlists del servidor.
 *
 * Contrato: devuelve el `Result` del repositorio sin transformar; el fallo llega
 * como `Result.failure` y la lista vacía es un éxito legítimo.
 */
class GetPlaylistsUseCase @Inject constructor(
    private val repository: PlaylistRepository
) {
    suspend operator fun invoke(): Result<List<Playlist>> = repository.getPlaylists()
}

/**
 * Detalle de una playlist por id.
 *
 * Contrato: devuelve el `Result` del repositorio sin transformar; un id
 * desconocido llega como `Result.failure`, no como playlist vacía.
 */
class GetPlaylistUseCase @Inject constructor(
    private val repository: PlaylistRepository
) {
    suspend operator fun invoke(id: String): Result<Playlist> = repository.getPlaylist(id)
}

/**
 * Agregador de los casos de uso de playlists.
 *
 * No añade comportamiento: solo agrupa las dependencias para inyectar un único
 * objeto en el ViewModel.
 */
data class PlaylistUseCases @Inject constructor(
    val getPlaylists: GetPlaylistsUseCase,
    val getPlaylist: GetPlaylistUseCase
)
