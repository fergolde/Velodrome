package com.fergolde.velodrome.domain.usecase

import com.fergolde.velodrome.domain.model.Artist
import com.fergolde.velodrome.domain.model.ArtistWithAlbums
import com.fergolde.velodrome.domain.repository.ArtistRepository
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

/**
 * Detalle de un artista con sus álbumes.
 *
 * Contrato: devuelve el `Result` del repositorio sin transformar; un id
 * desconocido llega como `Result.failure`.
 */
class GetArtistUseCase @Inject constructor(
    private val repository: ArtistRepository
) {
    suspend operator fun invoke(artistId: String): Result<ArtistWithAlbums> {
        return repository.getArtist(artistId)
    }
}

/**
 * Búsqueda de artistas en la base local por nombre.
 *
 * Contrato: devuelve la lista directamente, vacía si no hay coincidencias, y
 * nunca consulta el servidor.
 */
class SearchLocalArtistsUseCase @Inject constructor(
    private val repository: ArtistRepository
) {
    suspend operator fun invoke(query: String): List<Artist> {
        return repository.searchLocal(query)
    }
}

/**
 * Flujo reactivo de todos los artistas locales (offline-first).
 *
 * Contrato: reemite cada vez que cambia la tabla local y no completa mientras se
 * colecte; no lo corta un error de red porque no hay red de por medio.
 */
class ObserveArtistsUseCase @Inject constructor(
    private val repository: ArtistRepository
) {
    operator fun invoke(): Flow<List<Artist>> = repository.observeAllArtists()
}

/**
 * Muestra aleatoria local de un solo disparo para el primer pintado de Explore.
 *
 * Contrato: devuelve la lista directamente (vacía si la tabla local está vacía)
 * en vez de `Result`, y no re-mezcla en cada sync.
 */
class GetRandomLocalArtistsUseCase @Inject constructor(
    private val repository: ArtistRepository
) {
    suspend operator fun invoke(size: Int): List<Artist> {
        return repository.getRandomLocalArtists(size)
    }
}

// ========== WRAPPER ==========

/**
 * Agregador de los casos de uso de artistas.
 *
 * No añade comportamiento: solo agrupa las dependencias para inyectar un único
 * objeto en el ViewModel.
 */
class ArtistUseCases @Inject constructor(
    val getArtist: GetArtistUseCase,
    val searchLocal: SearchLocalArtistsUseCase,
    val observeArtists: ObserveArtistsUseCase,
    val getRandomLocalArtists: GetRandomLocalArtistsUseCase
)