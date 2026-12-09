package com.fergolde.velodrome.domain.repository

import com.fergolde.velodrome.domain.model.Playlist

/**
 * Contrato de acceso a playlists del servidor.
 *
 * Es la única puerta de la capa de presentación hacia las playlists: la
 * implementación vive en `data/repository` y la presentación no toca DAOs ni la
 * API. El `Result` es parte del contrato: los fallos (red, autenticación,
 * servidor) llegan como `Result.failure` y nunca como excepción, y una lista
 * vacía es un éxito.
 */
interface PlaylistRepository {
    /**
     * Playlists disponibles para el usuario.
     *
     * Contrato: `Result.success` con la lista (vacía si el usuario no tiene
     * ninguna) o `Result.failure` si la consulta no se puede completar; no lanza.
     */
    suspend fun getPlaylists(): Result<List<Playlist>>

    /**
     * Detalle de una playlist por id.
     *
     * Contrato: `Result.success` solo si la playlist existe; un id desconocido o
     * inaccesible es `Result.failure`, nunca una playlist vacía.
     */
    suspend fun getPlaylist(id: String): Result<Playlist>
}
