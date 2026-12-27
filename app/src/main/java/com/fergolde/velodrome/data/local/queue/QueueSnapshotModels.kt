package com.fergolde.velodrome.data.local.queue

import com.fergolde.velodrome.domain.model.Track
import kotlinx.serialization.Serializable

/**
 * Local persistence model for the player queue. Deliberately kept out of the
 * domain layer: Track stays serialization-free.
 */
@Serializable
data class TrackDto(
    val id: String,
    val title: String,
    val artistName: String = "",
    val albumName: String = "",
    val albumId: String = "",
    val durationSec: Int = 0,
    val trackNumber: Int = 0,
    val coverArtId: String? = null
)

@Serializable
data class QueueSnapshot(
    val tracks: List<TrackDto> = emptyList(),
    val currentIndex: Int = 0,
    val positionMs: Long = 0
)

/**
 * Estado ligero de la cola (índice, posición y tema sonando), guardado en un
 * DataStore aparte para que pausar o buscar no reescriba la lista entera.
 * [trackId] desambigua la posición si la app muere entre la escritura de la
 * lista y la del estado: el índice viejo podría señalar otro tema.
 */
data class QueueState(
    val currentIndex: Int = 0,
    val positionMs: Long = 0,
    val trackId: String? = null
)

/**
 * Resuelve el índice y la posición a restaurar combinando la lista persistida
 * ([snapshot]) con el estado ligero ([state]), si existe.
 *
 * Sin [state] (cola antigua, formato solo `queue_json`) se usan el índice y la
 * posición del propio snapshot, con el índice recortado a la lista. Con
 * [state], si su `trackId` no coincide con el tema del índice guardado, se
 * busca el tema en la lista y la posición se aplica ahí; si el tema ya no
 * está, se empieza en el índice 0 y la posición 0 en vez de aplicar una
 * posición vieja a otro tema.
 *
 * Función pura de nivel superior para poder probarla en JVM sin DataStore.
 *
 * @return par (índice, posiciónMs) ya saneados.
 */
internal fun resolveRestoredPosition(
    tracks: List<TrackDto>,
    state: QueueState?,
    snapshot: QueueSnapshot
): Pair<Int, Long> {
    if (tracks.isEmpty()) return 0 to 0L
    if (state == null) {
        return snapshot.currentIndex.coerceIn(0, tracks.lastIndex) to
            snapshot.positionMs.coerceAtLeast(0L)
    }
    val clampedIndex = state.currentIndex.coerceIn(0, tracks.lastIndex)
    val trackId = state.trackId
    if (trackId.isNullOrEmpty()) {
        return clampedIndex to state.positionMs.coerceAtLeast(0L)
    }
    if (tracks[clampedIndex].id == trackId) {
        return clampedIndex to state.positionMs.coerceAtLeast(0L)
    }
    val foundIndex = tracks.indexOfFirst { it.id == trackId }
    return if (foundIndex >= 0) {
        foundIndex to state.positionMs.coerceAtLeast(0L)
    } else {
        0 to 0L
    }
}

fun Track.toDto(): TrackDto = TrackDto(
    id = id,
    title = title,
    artistName = artistName,
    albumName = albumName,
    albumId = albumId,
    durationSec = durationSec,
    trackNumber = trackNumber,
    coverArtId = coverArtId
)

fun TrackDto.toDomain(): Track = Track(
    id = id,
    albumId = albumId,
    albumName = albumName,
    artistName = artistName,
    title = title,
    durationSec = durationSec,
    sizeBytes = 0L,
    trackNumber = trackNumber,
    playCount = 0,
    coverArtId = coverArtId
)
