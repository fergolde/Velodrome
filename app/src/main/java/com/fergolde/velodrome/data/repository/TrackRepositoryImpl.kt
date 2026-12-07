package com.fergolde.velodrome.data.repository

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.fergolde.velodrome.data.local.dao.TrackDao
import com.fergolde.velodrome.data.local.mapper.toDomain
import com.fergolde.velodrome.data.local.mapper.toEntity
import com.fergolde.velodrome.data.remote.NavidromeApi
import com.fergolde.velodrome.data.remote.dto.SongDto
import com.fergolde.velodrome.data.remote.requireOk
import com.fergolde.velodrome.data.remote.runCatchingWithCancellation
import com.fergolde.velodrome.domain.model.Track
import com.fergolde.velodrome.domain.repository.TrackRepository
import com.fergolde.velodrome.util.CacheManager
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

    override fun observeTracksByAlbum(albumId: String): Flow<List<Track>> {
        return trackDao.observeTracksByAlbum(albumId).map { entities ->
            entities.map { it.toDomain() }
        }
    }

    override suspend fun syncTracksForAlbum(albumId: String): Result<Unit> {
        return runCatchingWithCancellation {
            val response = api.getMusicDirectory(albumId)
            response.requireOk()

            // Filtramos asegurando que solo procesamos archivos (isDir = false o null)
            val songsList = response.response.directory?.child?.filter { it.isDir != true }
                ?: return@runCatchingWithCancellation // Si no hay directorio o hijos, terminamos exitosamente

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

            if (entities.isNotEmpty()) {
                trackDao.insertTracks(entities)
            }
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

    override suspend fun getTracksForAlbumIds(albumIds: List<String>): List<Track> {
        if (albumIds.isEmpty()) return emptyList()
        return trackDao.getTracksForAlbumIds(albumIds).map { it.toDomain() }
    }

    @OptIn(UnstableApi::class)
    override suspend fun getOfflineTracks(): List<Track> = withContext(Dispatchers.IO) {
        val allLocalTracks = trackDao.getAllTracksOnce()

        allLocalTracks.filter { track ->
            cacheManager.isTrackFullyCached(track.id, track.sizeBytes)
        }.map { it.toDomain() }
    }


    @OptIn(UnstableApi::class)
    override suspend fun getTopGlobalTracks(size: Int): Result<List<Track>> {
        return runCatchingWithCancellation {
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

            allTracks
                .filter { it.playCount > 0 }
                .distinctBy { it.id }
                .sortedByDescending { it.playCount }
                .take(size)
        }
    }

    // Usa este método para guardar canciones cada vez que las obtengas de la API
    private suspend fun saveTracksToLocalDb(tracks: List<Track>) {
        trackDao.insertTracks(tracks.map { it.toEntity() })
    }
}