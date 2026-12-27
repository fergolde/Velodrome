package com.fergolde.velodrome.domain.usecase

import com.fergolde.velodrome.domain.model.Track
import com.fergolde.velodrome.domain.repository.TrackRepository
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

/**
 * Flujo reactivo de los temas de un álbum desde la base local.
 *
 * Contrato: reemite cuando cambian las filas de ese álbum y no completa mientras
 * se colecte; el álbum sin temas emite lista vacía, no un error.
 */
class ObserveTracksByAlbumUseCase @Inject constructor(
    private val repository: TrackRepository
) {
    operator fun invoke(albumId: String): Flow<List<Track>> = repository.observeTracksByAlbum(albumId)
}

/**
 * Sincroniza desde el servidor los temas de un álbum y los guarda en local.
 *
 * Contrato: `Result<Unit>` sin transformar; el fallo de red llega como
 * `Result.failure` y no deja la sincronización a medias desde el punto de vista
 * del llamante.
 */
class SyncTracksForAlbumUseCase @Inject constructor(
    private val repository: TrackRepository
) {
    suspend operator fun invoke(albumId: String): Result<Unit> = repository.syncTracksForAlbum(albumId)
}

/**
 * Canciones aleatorias del servidor, opcionalmente filtradas.
 *
 * Contrato: devuelve el `Result` del repositorio sin transformar; `genre` nulo y
 * los años nulos significan "sin filtro", y `size` es el tope pedido.
 */
class GetRandomSongsUseCase @Inject constructor(
    private val repository: TrackRepository
) {
    suspend operator fun invoke(
        size: Int = 50,
        genre: String? = null,
        fromYear: Int? = null,
        toYear: Int? = null
    ): Result<List<Track>> {
        return repository.getRandomSongs(size, genre, fromYear, toYear)
    }
}

/**
 * Búsqueda de temas en el servidor.
 *
 * Contrato: devuelve el `Result` del repositorio sin transformar; no consulta la
 * base local, así que puede fallar sin conexión.
 */
class SearchRemoteTracksUseCase @Inject constructor(
    private val repository: TrackRepository
) {
    suspend operator fun invoke(query: String): Result<List<Track>> {
        return repository.searchRemoteTracks(query)
    }
}

/**
 * Temas disponibles sin conexión (descargados en el dispositivo).
 *
 * Contrato: devuelve la lista directamente, vacía si no hay nada descargado, y
 * nunca consulta el servidor.
 */
class GetOfflineTracksUseCase @Inject constructor(
    private val repository: TrackRepository
) {
    suspend operator fun invoke(): List<Track> {
        return repository.getOfflineTracks()
    }
}

/**
 * Temas más escuchados del servidor (top global).
 *
 * Contrato: devuelve el `Result` del repositorio sin transformar; `size` es el
 * tope pedido, no un tamaño garantizado.
 */
class GetTopGlobalTracksUseCase @Inject constructor(
    private val repository: TrackRepository
) {
    suspend operator fun invoke(size: Int = 100): Result<List<Track>> {
        return repository.getTopGlobalTracks(size)
    }
}

/**
 * Instantánea de todos los temas de la biblioteca local.
 *
 * Contrato: devuelve la lista directamente con lo sincronizado hasta ahora; es
 * la fuente de los pools de la radio inteligente y no descarga nada.
 */
class GetAllLocalTracksUseCase @Inject constructor(
    private val repository: TrackRepository
) {
    suspend operator fun invoke(): List<Track> = repository.getAllLocalTracks()
}

/**
 * Temas locales de un conjunto de álbumes.
 *
 * Contrato: devuelve la lista directamente; los ids sin temas en local se omiten
 * en lugar de fallar.
 */
class GetTracksForAlbumIdsUseCase @Inject constructor(
    private val repository: TrackRepository
) {
    suspend operator fun invoke(albumIds: List<String>): List<Track> = repository.getTracksForAlbumIds(albumIds)
}

// ========== WRAPPER ==========

/**
 * Agregador de los casos de uso de temas.
 *
 * No añade comportamiento: solo agrupa las dependencias para inyectar un único
 * objeto en el ViewModel.
 */
class TrackUseCases @Inject constructor(
    val observeTracksByAlbum: ObserveTracksByAlbumUseCase,
    val syncTracksForAlbum: SyncTracksForAlbumUseCase,
    val getRandomSongs: GetRandomSongsUseCase,
    val searchRemoteTracks: SearchRemoteTracksUseCase,
    val getOfflineTracks: GetOfflineTracksUseCase,
    val getTopGlobalTracks: GetTopGlobalTracksUseCase,
    val getAllLocalTracks: GetAllLocalTracksUseCase,
    val getTracksForAlbumIds: GetTracksForAlbumIdsUseCase,
    val gatherArtistTracks: GatherArtistTracksUseCase
)