package com.fergolde.velodrome.data.repository

import com.fergolde.velodrome.data.local.datasource.LocalMusicDataSource
import com.fergolde.velodrome.data.remote.NavidromeApi
import com.fergolde.velodrome.data.remote.dto.AlbumDto
import com.fergolde.velodrome.data.remote.dto.AlbumListDto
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
 * Evicción del audio cacheado de los tracks de los álbumes podados en el
 * sync completo (S4): se leen solo los ids de los álbumes huérfanos antes
 * de borrarlos; un fallo de evicción no tumba el sync y la cancelación se
 * propaga.
 */
class AlbumRepositoryCacheEvictionTest {

    private val api: NavidromeApi = mockk()
    private val localDataSource: LocalMusicDataSource = mockk()
    private val cacheManager: CacheManager = mockk()
    private val repository = AlbumRepositoryImpl(api, localDataSource, cacheManager = cacheManager)

    private fun albumDto(id: String) = AlbumDto(
        id = id, name = "Name $id", title = "Title $id", artist = "Artist",
        artistId = "art-$id", coverArt = null, year = 2020, genre = null
    )

    private fun stubPrune(
        localAlbumIds: List<String>,
        trackIdsByAlbum: Map<String, List<String>>
    ) {
        coEvery { api.getAlbumList2(type = "alphabeticalByName", size = 500, offset = 0) } returns
            SubsonicResponse(
                SubsonicResponseDto(
                    status = "ok",
                    albumList2 = AlbumListDto(albums = listOf(albumDto("nuevo")))
                )
            )
        coEvery { localDataSource.insertAlbums(any()) } returns Unit
        coEvery { localDataSource.getAllAlbumIds() } returns localAlbumIds
        coEvery { localDataSource.getTrackIdsForAlbumIds(any()) } answers {
            @Suppress("UNCHECKED_CAST")
            firstArg<List<String>>().flatMap { trackIdsByAlbum[it] ?: emptyList() }
        }
        coEvery { localDataSource.deleteTracksByAlbumIds(any()) } returns Unit
        coEvery { localDataSource.deleteAlbumsByIds(any()) } returns Unit
        coEvery { localDataSource.deleteArtistsWithoutAlbums() } returns Unit
    }

    @Test
    fun `los tracks de los álbumes podados tienen su audio cacheado evictado`() = runTest {
        stubPrune(
            localAlbumIds = listOf("viejo", "nuevo"),
            trackIdsByAlbum = mapOf(
                "viejo" to listOf("t-viejo-1", "t-viejo-2"),
                "nuevo" to listOf("t-nuevo")
            )
        )
        val evicted = mutableListOf<List<String>>()
        coEvery { cacheManager.evictCachedAudioForTracks(any()) } answers {
            @Suppress("UNCHECKED_CAST")
            evicted.add((firstArg<Collection<String>>()).toList())
            Unit
        }

        val result = repository.syncAlbumsFromServer(startOffset = 0) { }

        assertTrue(result.isSuccess)
        // Solo se leen/evictan los ids de los álbumes huérfanos, nunca los del resto.
        coVerify(exactly = 1) { localDataSource.getTrackIdsForAlbumIds(listOf("viejo")) }
        assertEquals(listOf(listOf("t-viejo-1", "t-viejo-2")), evicted)
        coVerify(exactly = 1) { localDataSource.deleteTracksByAlbumIds(listOf("viejo")) }
        coVerify(exactly = 1) { localDataSource.deleteAlbumsByIds(listOf("viejo")) }
    }

    @Test
    fun `un fallo al evictar no convierte el sync en error ni revierte la poda`() = runTest {
        stubPrune(localAlbumIds = listOf("viejo", "nuevo"), trackIdsByAlbum = mapOf("viejo" to listOf("t1")))
        coEvery { cacheManager.evictCachedAudioForTracks(any()) } throws RuntimeException("cache rota")

        val result = repository.syncAlbumsFromServer(startOffset = 0) { }

        assertTrue(result.isSuccess)
        coVerify(exactly = 1) { localDataSource.deleteTracksByAlbumIds(listOf("viejo")) }
        coVerify(exactly = 1) { localDataSource.deleteAlbumsByIds(listOf("viejo")) }
        coVerify(exactly = 1) { localDataSource.deleteArtistsWithoutAlbums() }
    }

    @Test
    fun `la cancelación durante la evicción se propaga`() = runTest {
        stubPrune(localAlbumIds = listOf("viejo", "nuevo"), trackIdsByAlbum = mapOf("viejo" to listOf("t1")))
        coEvery { cacheManager.evictCachedAudioForTracks(any()) } throws CancellationException("cancelado")

        try {
            repository.syncAlbumsFromServer(startOffset = 0) { }
            fail("la CancellationException debe propagarse al llamador")
        } catch (e: CancellationException) {
            assertEquals("cancelado", e.message)
        }
        coVerify(exactly = 1) { localDataSource.deleteTracksByAlbumIds(listOf("viejo")) }
    }

    @Test
    fun `si no hay álbumes huérfanos no se lee ni se evicta ningún track`() = runTest {
        stubPrune(localAlbumIds = listOf("nuevo"), trackIdsByAlbum = emptyMap())

        val result = repository.syncAlbumsFromServer(startOffset = 0) { }

        assertTrue(result.isSuccess)
        coVerify(exactly = 0) { localDataSource.getTrackIdsForAlbumIds(any()) }
        coVerify(exactly = 0) { cacheManager.evictCachedAudioForTracks(any()) }
    }
}
