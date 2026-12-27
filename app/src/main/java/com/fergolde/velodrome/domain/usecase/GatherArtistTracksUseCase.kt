package com.fergolde.velodrome.domain.usecase

import com.fergolde.velodrome.domain.model.Album
import com.fergolde.velodrome.domain.model.Track
import com.fergolde.velodrome.domain.repository.TrackRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import javax.inject.Inject

/**
 * Canciones de todos los álbumes de un artista, listas para reproducir.
 *
 * Prefiere Room: solo sincroniza los álbumes cuyo conteo local no coincide
 * con el `songCount` del servidor (o que no lo traen). Tener alguna canción
 * de un álbum no significa tenerlo completo — la radio aleatoria guarda
 * temas sueltos —, así que el criterio no es "hay canciones", sino el
 * conteo exacto. Si el número coincide, los cambios de metadatos no se
 * refrescan al pulsar reproducir: es la contrapartida aceptada.
 *
 * El resultado va ordenado por la posición del álbum en [albums] y, dentro
 * de cada álbum, por `trackNumber`: la consulta local ordena solo por
 * número de pista, lo que entrelazaba las pistas 1 de todos los álbumes.
 *
 * Contrato: sin álbumes devuelve lista vacía sin tocar el repositorio; un
 * fallo de sincronización (`Result.failure`) se tolera y se devuelve lo que
 * haya en local; la cancelación se propaga sin tragarse.
 */
class GatherArtistTracksUseCase @Inject constructor(
    private val repository: TrackRepository
) {
    suspend operator fun invoke(albums: List<Album>): List<Track> {
        if (albums.isEmpty()) return emptyList()
        val ids = albums.map { it.id }
        val localCount = repository.getTracksForAlbumIds(ids).groupingBy { it.albumId }.eachCount()
        val pending = albums.filter { it.songCount == null || localCount[it.id] != it.songCount }

        val semaphore = Semaphore(5)
        coroutineScope {
            pending.map { async { semaphore.withPermit { repository.syncTracksForAlbum(it.id) } } }.awaitAll()
        }

        val position = ids.withIndex().associate { it.value to it.index }
        return repository.getTracksForAlbumIds(ids)
            .sortedWith(compareBy({ position[it.albumId] }, { it.trackNumber }))
    }
}
