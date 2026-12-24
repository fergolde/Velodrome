package com.fergolde.velodrome.data.repository

import com.fergolde.velodrome.data.local.dao.TrackDao
import com.fergolde.velodrome.data.local.entity.TrackEntity
import com.fergolde.velodrome.data.local.mapper.toDomain
import com.fergolde.velodrome.data.remote.NavidromeApi
import com.fergolde.velodrome.data.remote.dto.*
import com.fergolde.velodrome.domain.model.Track
import com.fergolde.velodrome.util.CacheManager
import io.mockk.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class TrackRepositoryImplTest {

    private val api: NavidromeApi = mockk()
    private val trackDao: TrackDao = mockk()
    private val cacheManager: CacheManager = mockk()
    private val repository = TrackRepositoryImpl(api, trackDao, cacheManager)

    private val sampleSongDto = SongDto(
        id = "t1", title = "Song 1", album = "Album", albumId = "a1",
        artist = "Artist", track = 1, duration = 200, size = 5000000L,
        coverArt = "cov-1", playCount = 10
    )

    @Test
    fun observeTracksByAlbum_mapsFromDao() = runTest {
        val entity = TrackEntity(id = "t1", albumId = "a1", artistName = "A", albumName = "B", title = "T", durationSec = 180, trackNumber = 1, coverArtId = null)
        coEvery { trackDao.observeTracksByAlbum("a1") } returns flowOf(listOf(entity))
        val result = repository.observeTracksByAlbum("a1").first()
        assertEquals(1, result.size)
    }

    @Test
    fun syncTracksForAlbum_success() = runTest {
        val directoryDto = DirectoryDto(child = listOf(sampleSongDto))
        val dto = SubsonicResponseDto(status = "ok", directory = directoryDto)
        coEvery { api.getMusicDirectory("a1") } returns SubsonicResponse(dto)
        coEvery { trackDao.getTrackIdsForAlbum("a1") } returns listOf("t1", "viejo")
        coEvery { trackDao.replaceTracksForAlbum(any(), any()) } just runs

        val result = repository.syncTracksForAlbum("a1")
        assertTrue(result.isSuccess)
        // El reemplazo transaccional upserta el track actual y poda el obsoleto (S2).
        coVerify(exactly = 1) {
            trackDao.replaceTracksForAlbum(
                match { tracks -> tracks.map { it.id } == listOf("t1") && tracks.all { it.albumId == "a1" } },
                listOf(listOf("viejo"))
            )
        }
    }

    @Test
    fun syncTracksForAlbum_filtersNonMusic() = runTest {
        val dirSong = SongDto(id = "t1", title = "Song", isDir = true, albumId = "a1")
        val directoryDto = DirectoryDto(child = listOf(dirSong))
        val dto = SubsonicResponseDto(status = "ok", directory = directoryDto)
        coEvery { api.getMusicDirectory("a1") } returns SubsonicResponse(dto)
        coEvery { trackDao.getTrackIdsForAlbum("a1") } returns listOf("t1")
        coEvery { trackDao.replaceTracksForAlbum(any(), any()) } just runs

        val result = repository.syncTracksForAlbum("a1")
        assertTrue(result.isSuccess)
        // Sin canciones tras filtrar directorios: no se upserta nada y el
        // track local queda obsoleto en la misma transacción (S2).
        coVerify(exactly = 0) { trackDao.insertTracks(any()) }
        coVerify(exactly = 1) {
            trackDao.replaceTracksForAlbum(emptyList(), listOf(listOf("t1")))
        }
    }

    @Test
    fun syncTracksForAlbum_apiError() = runTest {
        coEvery { api.getMusicDirectory("a1") } throws RuntimeException("API down")
        assertTrue(repository.syncTracksForAlbum("a1").isFailure)
    }

    @Test
    fun syncTracksForAlbum_subsonicFailed_returnsFailure() = runTest {
        val dto = SubsonicResponseDto(status = "failed", error = ErrorDto(code = 50, message = "Server error"))
        coEvery { api.getMusicDirectory("a1") } returns SubsonicResponse(dto)
        assertTrue(repository.syncTracksForAlbum("a1").isFailure)
    }

    @Test
    fun getRandomSongs_success() = runTest {
        val randomDto = RandomSongsDto(song = listOf(sampleSongDto))
        val dto = SubsonicResponseDto(status = "ok", randomSongs = randomDto)
        coEvery { api.getRandomSongs(50, null, null, null) } returns SubsonicResponse(dto)
        coEvery { trackDao.insertTracks(any()) } just runs

        val result = repository.getRandomSongs(50)
        assertTrue(result.isSuccess)
        assertEquals(1, result.getOrNull()!!.size)
    }

    @Test
    fun searchRemoteTracks_success() = runTest {
        val searchDto = SearchResultDto(songs = listOf(sampleSongDto))
        val dto = SubsonicResponseDto(status = "ok", searchResult3 = searchDto)
        coEvery { api.search3(query = "query", songCount = 100) } returns SubsonicResponse(dto)

        val result = repository.searchRemoteTracks("query")
        assertTrue(result.isSuccess)
        assertEquals(1, result.getOrNull()!!.size)
    }

    @Test
    fun getOfflineTracks_returnsCached() = runTest {
        val entity = TrackEntity(id = "t1", albumId = "a1", artistName = "A", albumName = "B", title = "T", durationSec = 180, trackNumber = 1, coverArtId = null, sizeBytes = 5000000)
        coEvery { trackDao.getAllTracksOnce() } returns listOf(entity)
        every { cacheManager.isTrackFullyCached("t1", 5000000L) } returns true

        val result = repository.getOfflineTracks()
        assertEquals(1, result.size)
    }

    @Test
    fun getOfflineTracks_excludesUncached() = runTest {
        val entity = TrackEntity(id = "t1", albumId = "a1", artistName = "A", albumName = "B", title = "T", durationSec = 180, trackNumber = 1, coverArtId = null, sizeBytes = 5000000)
        coEvery { trackDao.getAllTracksOnce() } returns listOf(entity)
        every { cacheManager.isTrackFullyCached("t1", 5000000L) } returns false

        val result = repository.getOfflineTracks()
        assertTrue(result.isEmpty())
    }

    @Test
    fun getTopGlobalTracks_ignoresFailedAlbums() = runTest {
        val albumList = AlbumListDto(albums = listOf(
            AlbumDto(id = "a1", name = "Album 1"),
            AlbumDto(id = "a2", name = "Album 2")
        ))
        coEvery { api.getAlbumList2(type = "frequent", size = 50) } returns
                SubsonicResponse(SubsonicResponseDto(status = "ok", albumList2 = albumList))

        val okAlbum = AlbumDetailDto(id = "a1", songs = listOf(sampleSongDto))
        coEvery { api.getAlbum("a1") } returns SubsonicResponse(SubsonicResponseDto(status = "ok", album = okAlbum))
        coEvery { api.getAlbum("a2") } throws RuntimeException("404")

        val result = repository.getTopGlobalTracks(10)

        assertTrue(result.isSuccess)
        assertEquals(1, result.getOrNull()!!.size)
    }

    @Test
    fun getTracksForAlbumIds_returnsMappedTracks() = runTest {
        val entity = TrackEntity(id = "t1", albumId = "a1", artistName = "A", albumName = "B", title = "T", durationSec = 180, trackNumber = 1, coverArtId = null)
        coEvery { trackDao.getTracksForAlbumIds(listOf("a1", "a2")) } returns listOf(entity)

        val result = repository.getTracksForAlbumIds(listOf("a1", "a2"))

        assertEquals(1, result.size)
        assertEquals("t1", result[0].id)
    }

    @Test
    fun getTracksForAlbumIds_emptyInputReturnsEmpty() = runTest {
        val result = repository.getTracksForAlbumIds(emptyList())
        assertTrue(result.isEmpty())
        coVerify(exactly = 0) { trackDao.getTracksForAlbumIds(any()) }
    }

    @Test
    fun getTrackSizeBytes_returnsCachedSize() = runTest {
        val entity = TrackEntity(
            id = "t1", albumId = "a1", artistName = "A", albumName = "B",
            title = "T", durationSec = 180, trackNumber = 1, coverArtId = null,
            sizeBytes = 1234L
        )
        coEvery { trackDao.getTrackById("t1") } returns entity

        assertEquals(1234L, repository.getTrackSizeBytes("t1"))
    }

    @Test
    fun getTrackSizeBytes_missingTrackReturnsZero() = runTest {
        coEvery { trackDao.getTrackById("missing") } returns null

        assertEquals(0L, repository.getTrackSizeBytes("missing"))
    }

    @Test
    fun getGenreForTrack_delegatesToDao() = runTest {
        coEvery { trackDao.findGenreByTrackId("t1") } returns "Rock"

        assertEquals("Rock", repository.getGenreForTrack("t1"))
    }
}
