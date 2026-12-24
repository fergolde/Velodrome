package com.fergolde.velodrome.data.repository

import com.fergolde.velodrome.data.local.dao.TrackDao
import com.fergolde.velodrome.data.remote.NavidromeApi
import com.fergolde.velodrome.data.remote.dto.DirectoryDto
import com.fergolde.velodrome.data.remote.dto.SongDto
import com.fergolde.velodrome.data.remote.dto.SubsonicResponse
import com.fergolde.velodrome.data.remote.dto.SubsonicResponseDto
import com.fergolde.velodrome.util.CacheManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Evicción del audio cacheado de los tracks eliminados al reemplazar un
 * álbum (S4): solo se evictan los ids obsoletos, tras el borrado en BD; un
 * fallo de evicción no tumba el sync y la cancelación se propaga.
 */
class TrackRepositoryCacheEvictionTest {

    private val api: NavidromeApi = mockk()
    private val trackDao: TrackDao = mockk()
    private val cacheManager: CacheManager = mockk()
    private val repository = TrackRepositoryImpl(api, trackDao, cacheManager)

    private fun song(id: String) = SongDto(
        id = id, title = "Title $id", album = "Album", albumId = "a1",
        artist = "Artist", track = 1, duration = 200, size = 1000L,
        coverArt = "cov-$id", playCount = 0
    )

    private fun stubReplace(localIds: List<String>, serverIds: List<String>) {
        coEvery { trackDao.getTrackIdsForAlbum("a1") } returns localIds
        coEvery { trackDao.replaceTracksForAlbum(any(), any()) } returns Unit
        coEvery { api.getMusicDirectory("a1") } returns SubsonicResponse(
            SubsonicResponseDto(status = "ok", directory = DirectoryDto(child = serverIds.map { song(it) }))
        )
    }

    @Test
    fun `los tracks obsoletos tienen su audio cacheado evictado tras el reemplazo`() = runTest {
        stubReplace(localIds = listOf("t1", "t2", "t3"), serverIds = listOf("t1", "t4"))
        val evicted = mutableListOf<List<String>>()
        coEvery { cacheManager.evictCachedAudioForTracks(any()) } answers {
            @Suppress("UNCHECKED_CAST")
            evicted.add((firstArg<Collection<String>>()).toList())
            Unit
        }

        val result = repository.syncTracksForAlbum("a1")

        assertTrue(result.isSuccess)
        // Precisión (S4/S5): solo los eliminados, nunca los que siguen en el álbum.
        assertEquals(listOf(listOf("t2", "t3")), evicted)
        coVerify(exactly = 1) { trackDao.replaceTracksForAlbum(any(), any()) }
    }

    @Test
    fun `un fallo al evictar no convierte el sync en error ni revierte el borrado`() = runTest {
        stubReplace(localIds = listOf("t1", "t2"), serverIds = listOf("t1"))
        coEvery { cacheManager.evictCachedAudioForTracks(any()) } throws RuntimeException("cache rota")

        val result = repository.syncTracksForAlbum("a1")

        assertTrue(result.isSuccess)
        coVerify(exactly = 1) {
            trackDao.replaceTracksForAlbum(any(), listOf(listOf("t2")))
        }
    }

    @Test
    fun `la cancelación durante la evicción se propaga`() = runTest {
        stubReplace(localIds = listOf("t1", "t2"), serverIds = listOf("t1"))
        coEvery { cacheManager.evictCachedAudioForTracks(any()) } throws CancellationException("cancelado")

        try {
            repository.syncTracksForAlbum("a1")
            fail("la CancellationException debe propagarse al llamador")
        } catch (e: CancellationException) {
            assertEquals("cancelado", e.message)
        }
        // El reemplazo en BD ya había tenido éxito antes de evictar.
        coVerify(exactly = 1) { trackDao.replaceTracksForAlbum(any(), any()) }
    }

    @Test
    fun `si no hay tracks obsoletos no se evicta nada`() = runTest {
        stubReplace(localIds = listOf("t1"), serverIds = listOf("t1", "t2"))

        val result = repository.syncTracksForAlbum("a1")

        assertTrue(result.isSuccess)
        coVerify(exactly = 0) { cacheManager.evictCachedAudioForTracks(any()) }
    }

    @Test
    fun `si el servidor falla no se evicta ningún audio`() = runTest {
        coEvery { api.getMusicDirectory("a1") } throws RuntimeException("API down")

        val result = repository.syncTracksForAlbum("a1")

        assertTrue(result.isFailure)
        coVerify(exactly = 0) { cacheManager.evictCachedAudioForTracks(any()) }
        coVerify(exactly = 0) { trackDao.replaceTracksForAlbum(any(), any()) }
    }
}
