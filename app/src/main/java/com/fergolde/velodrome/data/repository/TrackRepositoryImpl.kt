package com.fergolde.velodrome.data.repository

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.fergolde.velodrome.data.TimedCache
import com.fergolde.velodrome.data.local.dao.TrackDao
import com.fergolde.velodrome.data.local.mapper.toDomain
import com.fergolde.velodrome.data.local.mapper.toEntity
import com.fergolde.velodrome.data.remote.NavidromeApi
import com.fergolde.velodrome.data.remote.dto.SongDto
import com.fergolde.velodrome.data.remote.requireOk
import com.fergolde.velodrome.data.remote.runCatchingWithCancellation
import com.fergolde.velodrome.domain.model.Track
import com.fergolde.velodrome.domain.repository.TrackRepository
import com.fergolde.velodrome.domain.repository.TrackWithGenre
import com.fergolde.velodrome.util.CacheManager
import com.fergolde.velodrome.util.evictCachedAudioBestEffort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TrackRepositoryImpl @OptIn(UnstableApi::class)
@Inject constructor(
    private val api: NavidromeApi,
    private val trackDao: TrackDao,
    private val cacheManager: CacheManager
) : TrackRepository {

    /**
     * Constructor secundario solo para tests JVM: permite inyectar un reloj
     * falso sobre la caché del Top 100. El constructor de Hilt no cambia.
     */
    @OptIn(UnstableApi::class)
    internal constructor(
        api: NavidromeApi,
        trackDao: TrackDao,
        cacheManager: CacheManager,
        nowMs: () -> Long
    ) : this(api, trackDao, cacheManager) {
        topTracksCache = TimedCache(TOP_GLOBAL_TRACKS_TTL_MS, nowMs)
    }

    // Lista completa ya rankeada del Top global (sin `take(size)`): así un
    // `size` menor posterior se sirve desde caché y uno mayor que lo
    // cacheado re-pide a red. TTL de 24h: el Top cambia despacio y pedía
    // 51 peticiones por pulsación.
    internal var topTracksCache: TimedCache<List<Track>> =
        TimedCache(TOP_GLOBAL_TRACKS_TTL_MS)

    override fun observeTracksByAlbum(albumId: String): Flow<List<Track>> {
        return trackDao.observeTracksByAlbum(albumId).map { entities ->
            entities.map { it.toDomain() }
        }
    }

    /**
     * Sincroniza los tracks de un álbum reemplazando, no acumulando (S2):
     * al terminar, los tracks locales del álbum coinciden exactamente con
     * los que devuelve el servidor, en una sola transacción de Room.
     *
     * Solo se poda tras una respuesta exitosa y autoritativa para este
     * álbum (S6): si `requireOk()` lanza o la petición falla, no se toca
     * ningún track local. Una respuesta `ok` sin canciones —directorio
     * ausente, sin hijos o solo con directorios filtrados— se interpreta
     * como «el servidor ya no tiene canciones para este álbum» y limpia
     * los tracks locales del álbum; ese comportamiento está fijado por
     * test. Los borrados van troceados con parámetros bound (S5) y el diff
     * solo lee ids de este álbum, así que nunca se tocan tracks de otros.
     */
    override suspend fun syncTracksForAlbum(albumId: String): Result<Unit> {
        return runCatchingWithCancellation {
            val response = api.getMusicDirectory(albumId)
            response.requireOk()

            // Filtramos asegurando que solo procesamos archivos (isDir = false o null)
            val songsList = response.response.directory?.child
                ?.filter { it.isDir != true }
                ?: emptyList()

            val entities = songsList.map { song ->
                Track(
                    id = song.id,
                    albumId = albumId,
                    title = song.title,
                    artistName = song.artist ?: "",
                    albumName = song.album ?: "",
                    durationSec = song.duration ?: 0,
                    sizeBytes = song.size ?: 0L,
                    trackNumber = song.track ?: 0,
                    coverArtId = song.coverArt,
                    playCount = song.playCount ?: 0
                ).toEntity()
            }

            val serverTrackIds = entities.map { it.id }.toSet()
            val staleTrackIds = computeStaleTrackIds(
                localTrackIds = trackDao.getTrackIdsForAlbum(albumId),
                serverTrackIds = serverTrackIds
            )
            val staleChunks = staleTrackIds.chunked(TRACK_PRUNE_CHUNK_SIZE)

            trackDao.replaceTracksForAlbum(entities, staleChunks)
            // S4: con las filas ya borradas en la transacción, evictar el
            // audio cacheado de esos ids. Best-effort: un fallo aquí nunca
            // tumba el sync; la cancelación sí se propaga.
            evictCachedAudioBestEffort(cacheManager, staleTrackIds)
        }
    }

    private fun mapSongDto(dto: SongDto, albumId: String): Track {
        val effectiveCoverArtId = dto.coverArt ?: "al-$albumId"
        return Track(
            id = dto.id,
            albumId = albumId,
            title = dto.title,
            artistName = dto.artist ?: "",
            albumName = dto.album ?: albumId,
            durationSec = dto.duration ?: 0,
            sizeBytes = dto.size ?: 0L,
            trackNumber = dto.track ?: 0,
            coverArtId = effectiveCoverArtId,
            playCount = dto.playCount ?: 0
        )
    }

    override suspend fun getRandomSongs(size: Int, genre: String?, fromYear: Int?, toYear: Int?): Result<List<Track>> {
        return runCatchingWithCancellation {
            val response = api.getRandomSongs(size, genre, fromYear, toYear)
            response.requireOk()
            val songDtos = response.response.randomSongs?.song ?: emptyList()
            val tracks = songDtos.map { mapSongDto(it, it.albumId ?: "") }

            // Persist only tracks that belong to an album so the DB stays
            // relationally consistent.
            val tracksToPersist = tracks.filter { it.albumId.isNotBlank() }
            if (tracksToPersist.isNotEmpty()) {
                saveTracksToLocalDb(tracksToPersist)
            }

            tracks
        }
    }

    override suspend fun searchRemoteTracks(query: String): Result<List<Track>> {
        return runCatchingWithCancellation {
            val response = api.search3(query = query, songCount = 100)
            response.requireOk()
            val songDtos = response.response.searchResult3?.songs ?: emptyList()
            songDtos.map { mapSongDto(it, it.albumId ?: "search_res") }
        }
    }

    override suspend fun getAllLocalTracks(): List<Track> {
        return trackDao.getAllTracksOnce().map { it.toDomain() }
    }

    override suspend fun getTrackSizeBytes(trackId: String): Long =
        trackDao.getTrackById(trackId)?.sizeBytes ?: 0L

    override suspend fun getGenreForTrack(trackId: String): String? =
        trackDao.findGenreByTrackId(trackId)

    override suspend fun getLocalTrackById(trackId: String): Track? =
        trackDao.getTrackById(trackId)?.toDomain()

    // Las muestras de la radio inteligente (punto 12) se resuelven en SQL con
    // LEFT JOIN: el género ya viene en la fila y los temas sin álbum llegan
    // con género nulo. La cancelación se propaga sola al no mediar runCatching.
    override suspend fun sampleSongCore(seedTrackId: String, artistName: String, genre: String?, limit: Int): List<TrackWithGenre> =
        trackDao.sampleSongCore(seedTrackId, artistName, genre, limit).map { TrackWithGenre(it.track.toDomain(), it.genre) }

    override suspend fun sampleSongExplore(seedTrackId: String, artistName: String, genre: String?, limit: Int): List<TrackWithGenre> =
        trackDao.sampleSongExplore(seedTrackId, artistName, genre, limit).map { TrackWithGenre(it.track.toDomain(), it.genre) }

    override suspend fun sampleArtistCore(artistName: String, limit: Int): List<TrackWithGenre> =
        trackDao.sampleArtistCore(artistName, limit).map { TrackWithGenre(it.track.toDomain(), it.genre) }

    override suspend fun sampleArtistExplore(artistName: String, limit: Int): List<TrackWithGenre> =
        trackDao.sampleArtistExplore(artistName, limit).map { TrackWithGenre(it.track.toDomain(), it.genre) }

    override suspend fun getTracksForAlbumIds(albumIds: List<String>): List<Track> {
        if (albumIds.isEmpty()) return emptyList()
        return trackDao.getTracksForAlbumIds(albumIds).map { it.toDomain() }
    }

    /**
     * Tracks disponibles offline (punto 11): se parte de los ids con audio
     * en la caché de la cuenta activa, no de toda la tabla de tracks. Sin
     * ids cacheados se retorna vacío sin tocar Room; con ids, solo se leen
     * esas filas (troceadas, S5) y la completitud se verifica después,
     * porque la clave en disco también cubre descargas parciales. El llamante
     * mezcla el resultado, así que el orden no importa y no se ordena.
     */
    @OptIn(UnstableApi::class)
    override suspend fun getOfflineTracks(): List<Track> = withContext(Dispatchers.IO) {
        val cachedTrackIds = cacheManager.cachedTrackIdsForCurrentAccount()
        if (cachedTrackIds.isEmpty()) return@withContext emptyList()

        val localTracks = cachedTrackIds.chunked(OFFLINE_TRACKS_CHUNK_SIZE)
            .flatMap { chunk -> trackDao.getTracksByIds(chunk) }

        localTracks.filter { track ->
            cacheManager.isTrackFullyCached(track.id, track.sizeBytes)
        }.map { it.toDomain() }
    }


    @OptIn(UnstableApi::class)
    override suspend fun getTopGlobalTracks(size: Int): Result<List<Track>> {
        return runCatchingWithCancellation {
            val cached = topTracksCache.get()
            if (cached != null && cached.size >= size) {
                cached.take(size)
            } else {
                val response = api.getAlbumList2(type = "frequent", size = 50)
                response.requireOk()
                val albums = response.response.albumList2?.albums ?: emptyList()

                val semaphore = Semaphore(5)
                val allTracks = supervisorScope {
                    albums.map { album ->
                        async {
                            semaphore.withPermit {
                                // Tolerante a fallos por álbum, pero la cancelación
                                // del scope tiene que propagarse: un `runCatching`
                                // desnudo la convertía en una lista vacía exitosa.
                                runCatchingWithCancellation {
                                    val albumResponse = api.getAlbum(album.id)
                                    albumResponse.response.album?.songs ?: emptyList()
                                }.getOrDefault(emptyList()).map { mapSongDto(it, album.id) }
                            }
                        }
                    }.awaitAll().flatten()
                }

                // Se cachea la lista rankeada completa, sin `take(size)`: cada
                // llamador recibe su `take(size)` y un `size` mayor que lo
                // cacheado vuelve a pedir. Ni los fallos (excepción fuera de
                // este bloque) ni una lista vacía entran en caché.
                val ranked = allTracks
                    .filter { it.playCount > 0 }
                    .distinctBy { it.id }
                    .sortedByDescending { it.playCount }
                if (ranked.isNotEmpty()) {
                    topTracksCache.put(ranked)
                }
                ranked.take(size)
            }
        }
    }

    // Usa este método para guardar canciones cada vez que las obtengas de la API
    private suspend fun saveTracksToLocalDb(tracks: List<Track>) {
        trackDao.insertTracks(tracks.map { it.toEntity() })
    }
}

/** TTL de la caché en memoria del Top global de tracks: 24 horas. */
internal const val TOP_GLOBAL_TRACKS_TTL_MS: Long = 24L * 60 * 60 * 1000

/** Tamaño máximo de chunk al podar tracks: bound y muy por debajo del límite de parámetros de SQLite (S5). */
internal const val TRACK_PRUNE_CHUNK_SIZE = 500

/** Tamaño máximo de chunk al leer tracks offline por ids cacheados: parámetros bound, por debajo del límite de SQLite (S5, punto 11). */
internal const val OFFLINE_TRACKS_CHUNK_SIZE = 500

/**
 * Tracks locales del álbum que el servidor ya no devuelve (S2): la
 * diferencia pura entre los ids locales del álbum y los del servidor.
 * Función pura para que la regla sea testeable en JVM sin Room ni red.
 */
internal fun computeStaleTrackIds(
    localTrackIds: List<String>,
    serverTrackIds: Set<String>
): List<String> = localTrackIds.filter { it !in serverTrackIds }