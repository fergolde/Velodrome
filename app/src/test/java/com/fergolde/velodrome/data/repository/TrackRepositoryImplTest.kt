package com.fergolde.velodrome.data.repository

import com.fergolde.velodrome.data.local.dao.TrackDao
import com.fergolde.velodrome.data.local.entity.TrackEntity
import com.fergolde.velodrome.data.local.entity.TrackWithGenreEntity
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

    private fun offlineEntity(id: String) = TrackEntity(
        id = id, albumId = "a1", artistName = "A", albumName = "B", title = "T-$id",
        durationSec = 180, trackNumber = 1, coverArtId = null, sizeBytes = 5000000L
    )

    @Test(timeout = 10_000)
    fun getOfflineTracks_returnsCached() = runTest {
        // Punto 11: se parte de los ids cacheados, no de toda la tabla tracks.
        every { cacheManager.cachedTrackIdsForCurrentAccount() } returns listOf("t1")
        coEvery { trackDao.getTracksByIds(listOf("t1")) } returns listOf(offlineEntity("t1"))
        every { cacheManager.isTrackFullyCached("t1", 5000000L) } returns true

        val result = repository.getOfflineTracks()

        assertEquals(setOf("t1"), result.map { it.id }.toSet())
        coVerify(exactly = 0) { trackDao.getAllTracksOnce() }
    }

    @Test(timeout = 10_000)
    fun getOfflineTracks_excludesUncached() = runTest {
        // La clave existe (descarga parcial): la completitud se sigue
        // verificando con isTrackFullyCached y manda sobre la clave.
        every { cacheManager.cachedTrackIdsForCurrentAccount() } returns listOf("t1")
        coEvery { trackDao.getTracksByIds(listOf("t1")) } returns listOf(offlineEntity("t1"))
        every { cacheManager.isTrackFullyCached("t1", 5000000L) } returns false

        val result = repository.getOfflineTracks()

        assertTrue(result.isEmpty())
        coVerify(exactly = 0) { trackDao.getAllTracksOnce() }
    }

    @Test(timeout = 10_000)
    fun getOfflineTracks_noCachedIds_returnsEmptyWithoutDao() = runTest {
        every { cacheManager.cachedTrackIdsForCurrentAccount() } returns emptyList()

        val result = repository.getOfflineTracks()

        assertTrue(result.isEmpty())
        coVerify(exactly = 0) { trackDao.getAllTracksOnce() }
        coVerify(exactly = 0) { trackDao.getTracksByIds(any()) }
    }

    @Test(timeout = 10_000)
    fun getOfflineTracks_cachedIdAbsentFromRoom_isExcluded() = runTest {
        every { cacheManager.cachedTrackIdsForCurrentAccount() } returns listOf("t1", "t-missing")
        coEvery { trackDao.getTracksByIds(any()) } returns listOf(offlineEntity("t1"))
        every { cacheManager.isTrackFullyCached("t1", 5000000L) } returns true

        val result = repository.getOfflineTracks()

        // Sin fila en Room no hay metadatos que devolver, aunque haya audio.
        // Se compara por ids, sin depender del orden del IN (punto 11).
        assertEquals(setOf("t1"), result.map { it.id }.toSet())
    }

    @Test(timeout = 10_000)
    fun getOfflineTracks_moreThan500Ids_queriesInBoundedChunks() = runTest {
        val ids = (1..501).map { "t$it" }
        val capturedChunks = mutableListOf<List<String>>()
        every { cacheManager.cachedTrackIdsForCurrentAccount() } returns ids
        coEvery { trackDao.getTracksByIds(any()) } answers {
            val chunk: List<String> = firstArg()
            capturedChunks.add(chunk)
            chunk.map { offlineEntity(it) }
        }
        every { cacheManager.isTrackFullyCached(any(), any()) } returns true

        val result = repository.getOfflineTracks()

        assertEquals(ids.toSet(), result.map { it.id }.toSet())
        assertEquals(2, capturedChunks.size)
        assertTrue(capturedChunks.all { it.size <= 500 })
        assertEquals(ids.toSet(), capturedChunks.flatten().toSet())
        coVerify(exactly = 0) { trackDao.getAllTracksOnce() }
    }

    @Test(timeout = 10_000)
    fun getOfflineTracks_otherAccountScopeIds_neverReachDao() = runTest {
        // El filtrado por scope lo hace CacheManager vía la factoría (fijado
        // en NavidromeCacheKeyFactoryTest): aquí solo llega «t1».
        val captured = mutableListOf<List<String>>()
        every { cacheManager.cachedTrackIdsForCurrentAccount() } returns listOf("t1")
        coEvery { trackDao.getTracksByIds(any()) } answers {
            val chunk: List<String> = firstArg()
            captured.add(chunk)
            chunk.map { offlineEntity(it) }
        }
        every { cacheManager.isTrackFullyCached(any(), any()) } returns true

        val result = repository.getOfflineTracks()

        assertEquals(setOf("t1"), result.map { it.id }.toSet())
        assertEquals(listOf(setOf("t1")), captured.map { it.toSet() })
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

    private fun topSong(id: String, playCount: Int) = SongDto(
        id = id, title = "Song $id", album = "Album", albumId = "a1",
        artist = "Artist", track = 1, duration = 200, size = 5000000L,
        coverArt = "cov-$id", playCount = playCount
    )

    private fun stubTopGlobalTracks() {
        val albumList = AlbumListDto(albums = listOf(
            AlbumDto(id = "a1", name = "Album 1"),
            AlbumDto(id = "a2", name = "Album 2")
        ))
        coEvery { api.getAlbumList2(type = "frequent", size = 50) } returns
                SubsonicResponse(SubsonicResponseDto(status = "ok", albumList2 = albumList))
        coEvery { api.getAlbum("a1") } returns SubsonicResponse(
            SubsonicResponseDto(status = "ok", album = AlbumDetailDto(id = "a1", songs = listOf(topSong("t1", 30), topSong("t2", 20))))
        )
        coEvery { api.getAlbum("a2") } returns SubsonicResponse(
            SubsonicResponseDto(status = "ok", album = AlbumDetailDto(id = "a2", songs = listOf(topSong("t3", 10))))
        )
    }

    @Test(timeout = 10_000)
    fun getTopGlobalTracks_cachesWithinTtl() = runTest {
        stubTopGlobalTracks()

        val first = repository.getTopGlobalTracks(3)
        val second = repository.getTopGlobalTracks(3)

        assertTrue(first.isSuccess)
        assertEquals(listOf("t1", "t2", "t3"), first.getOrNull()!!.map { it.id })
        assertEquals(listOf("t1", "t2", "t3"), second.getOrNull()!!.map { it.id })
        coVerify(exactly = 1) { api.getAlbumList2(type = "frequent", size = 50) }
        coVerify(exactly = 1) { api.getAlbum("a1") }
        coVerify(exactly = 1) { api.getAlbum("a2") }
    }

    @Test(timeout = 10_000)
    fun getTopGlobalTracks_failureIsNotCached() = runTest {
        coEvery { api.getAlbumList2(type = "frequent", size = 50) } throws RuntimeException("API down")

        val first = repository.getTopGlobalTracks(10)
        assertTrue(first.isFailure)

        stubTopGlobalTracks()
        val second = repository.getTopGlobalTracks(10)

        assertTrue(second.isSuccess)
        assertEquals(3, second.getOrNull()!!.size)
        coVerify(exactly = 2) { api.getAlbumList2(type = "frequent", size = 50) }
    }

    @Test(timeout = 10_000)
    fun getTopGlobalTracks_emptyResultIsNotCached() = runTest {
        val emptyListDto = AlbumListDto(albums = emptyList())
        coEvery { api.getAlbumList2(type = "frequent", size = 50) } returns
                SubsonicResponse(SubsonicResponseDto(status = "ok", albumList2 = emptyListDto))

        val first = repository.getTopGlobalTracks(10)
        assertTrue(first.isSuccess)
        assertTrue(first.getOrNull()!!.isEmpty())

        stubTopGlobalTracks()
        val second = repository.getTopGlobalTracks(10)

        assertTrue(second.isSuccess)
        assertEquals(3, second.getOrNull()!!.size)
        coVerify(exactly = 2) { api.getAlbumList2(type = "frequent", size = 50) }
    }

    @Test(timeout = 10_000)
    fun getTopGlobalTracks_smallerSizeServedFromCache() = runTest {
        stubTopGlobalTracks()

        val first = repository.getTopGlobalTracks(3)
        val second = repository.getTopGlobalTracks(1)

        assertEquals(listOf("t1", "t2", "t3"), first.getOrNull()!!.map { it.id })
        assertEquals(listOf("t1"), second.getOrNull()!!.map { it.id })
        coVerify(exactly = 1) { api.getAlbumList2(type = "frequent", size = 50) }
    }

    @Test(timeout = 10_000)
    fun getTopGlobalTracks_largerSizeThanCachedRefetches() = runTest {
        stubTopGlobalTracks()

        val first = repository.getTopGlobalTracks(2)
        // La lista cacheada tiene 3 tracks: pedir 10 es pedir más que lo
        // cacheado y debe re-pedir a red (devuelve los 3 que hay).
        val second = repository.getTopGlobalTracks(10)

        assertEquals(listOf("t1", "t2"), first.getOrNull()!!.map { it.id })
        assertEquals(listOf("t1", "t2", "t3"), second.getOrNull()!!.map { it.id })
        coVerify(exactly = 2) { api.getAlbumList2(type = "frequent", size = 50) }
    }

    @Test(timeout = 10_000)
    fun getTopGlobalTracks_refetchesAfter24hTtl() = runTest {
        var fakeNowMs = 1_000_000L
        val timedRepository = TrackRepositoryImpl(api, trackDao, cacheManager, nowMs = { fakeNowMs })
        stubTopGlobalTracks()

        timedRepository.getTopGlobalTracks(3)
        fakeNowMs += 23L * 60 * 60 * 1000
        timedRepository.getTopGlobalTracks(3)
        coVerify(exactly = 1) { api.getAlbumList2(type = "frequent", size = 50) }

        fakeNowMs += 2L * 60 * 60 * 1000 // 25h desde el fetch: TTL de 24h caducado
        val third = timedRepository.getTopGlobalTracks(3)

        assertTrue(third.isSuccess)
        assertEquals(3, third.getOrNull()!!.size)
        coVerify(exactly = 2) { api.getAlbumList2(type = "frequent", size = 50) }
        coVerify(exactly = 2) { api.getAlbum("a1") }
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

    @Test(timeout = 10_000)
    fun getLocalTrackById_mapsEntityAndNullWhenMissing() = runTest {
        coEvery { trackDao.getTrackById("t1") } returns offlineEntity("t1")
        coEvery { trackDao.getTrackById("missing") } returns null

        assertEquals("t1", repository.getLocalTrackById("t1")?.id)
        assertEquals(null, repository.getLocalTrackById("missing"))
    }

    @Test(timeout = 10_000)
    fun sampleSongCore_delegatesAndMapsGenre() = runTest {
        // El género nulo viaja tal cual (LEFT JOIN sin fila de álbum): el
        // tema no desaparece de la muestra si su álbum no está en Room.
        coEvery { trackDao.sampleSongCore("seed", "SeedArtist", "Rock", 300) } returns listOf(
            TrackWithGenreEntity(offlineEntity("c1"), "Rock"),
            TrackWithGenreEntity(offlineEntity("c2"), null)
        )

        val result = repository.sampleSongCore("seed", "SeedArtist", "Rock", 300)

        assertEquals(listOf("c1", "c2"), result.map { it.track.id })
        assertEquals(listOf("Rock", null), result.map { it.genre })
        coVerify(exactly = 1) { trackDao.sampleSongCore("seed", "SeedArtist", "Rock", 300) }
    }

    @Test(timeout = 10_000)
    fun sampleSongExplore_delegatesWithNullGenre() = runTest {
        coEvery { trackDao.sampleSongExplore("seed", "SeedArtist", null, 300) } returns listOf(
            TrackWithGenreEntity(offlineEntity("e1"), null)
        )

        val result = repository.sampleSongExplore("seed", "SeedArtist", null, 300)

        assertEquals(listOf("e1"), result.map { it.track.id })
        assertEquals(listOf(null), result.map { it.genre })
        coVerify(exactly = 1) { trackDao.sampleSongExplore("seed", "SeedArtist", null, 300) }
    }

    @Test(timeout = 10_000)
    fun sampleArtistCoreAndExplore_delegateAndMap() = runTest {
        coEvery { trackDao.sampleArtistCore("TheArtist", 300) } returns listOf(
            TrackWithGenreEntity(offlineEntity("a1"), "Rock")
        )
        coEvery { trackDao.sampleArtistExplore("TheArtist", 300) } returns listOf(
            TrackWithGenreEntity(offlineEntity("b1"), null)
        )

        val core = repository.sampleArtistCore("TheArtist", 300)
        val explore = repository.sampleArtistExplore("TheArtist", 300)

        assertEquals("Rock", core.first().genre)
        assertEquals(null, explore.first().genre)
        coVerify(exactly = 1) { trackDao.sampleArtistCore("TheArtist", 300) }
        coVerify(exactly = 1) { trackDao.sampleArtistExplore("TheArtist", 300) }
    }
}
