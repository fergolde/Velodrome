package com.fergolde.velodrome.data.repository

import com.fergolde.velodrome.data.local.datasource.LocalMusicDataSource
import com.fergolde.velodrome.data.remote.NavidromeApi
import com.fergolde.velodrome.data.remote.dto.AlbumDto
import com.fergolde.velodrome.data.remote.dto.AlbumListDto
import com.fergolde.velodrome.data.remote.dto.SubsonicResponse
import com.fergolde.velodrome.data.remote.dto.SubsonicResponseDto
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Poda de álbumes fantasma tras el sync completo (S1, S5, S6): solo se borra
 * lo que falta en un barrido exitoso y completo; un fallo, un listado vacío
 * o un sync reanudado jamás borran filas locales.
 */
class AlbumRepositorySyncPruneTest {

    private val api: NavidromeApi = mockk()
    private val localDataSource: LocalMusicDataSource = mockk()
    private val repository = AlbumRepositoryImpl(api, localDataSource)

    private fun albumDto(id: String) = AlbumDto(
        id = id,
        name = "Name $id",
        title = "Title $id",
        artist = "Artist",
        artistId = "art-$id",
        coverArt = null,
        year = 2020,
        genre = null
    )

    private fun page(dtos: List<AlbumDto>) = SubsonicResponse(
        SubsonicResponseDto(status = "ok", albumList2 = AlbumListDto(albums = dtos))
    )

    private fun stubLocal(localIds: List<String>) {
        coEvery { localDataSource.insertAlbums(any()) } returns Unit
        coEvery { localDataSource.getAllAlbumIds() } returns localIds
        // Sin CacheManager inyectado la poda no evicta nada (S4), pero sí lee los ids.
        coEvery { localDataSource.getTrackIdsForAlbumIds(any()) } returns emptyList()
        coEvery { localDataSource.deleteTracksByAlbumIds(any()) } returns Unit
        coEvery { localDataSource.deleteAlbumsByIds(any()) } returns Unit
        coEvery { localDataSource.deleteArtistsWithoutAlbums() } returns Unit
    }

    private fun verifyNothingDeleted() {
        coVerify(exactly = 0) { localDataSource.deleteTracksByAlbumIds(any()) }
        coVerify(exactly = 0) { localDataSource.deleteAlbumsByIds(any()) }
        coVerify(exactly = 0) { localDataSource.deleteArtistsWithoutAlbums() }
    }

    @Test
    fun `un álbum local ausente del barrido completo se borra con sus tracks`() = runTest {
        stubLocal(localIds = listOf("viejo", "nuevo"))
        coEvery {
            api.getAlbumList2(type = "alphabeticalByName", size = 500, offset = 0)
        } returns page(listOf(albumDto("nuevo")))

        val offsets = mutableListOf<Int>()
        val result = repository.syncAlbumsFromServer(startOffset = 0) { offsets += it }

        assertTrue(result.isSuccess)
        assertEquals(1, result.getOrNull())
        assertEquals(listOf(1), offsets)
        coVerify(exactly = 1) { localDataSource.deleteTracksByAlbumIds(listOf("viejo")) }
        coVerify(exactly = 1) { localDataSource.deleteAlbumsByIds(listOf("viejo")) }
        coVerify(exactly = 1) { localDataSource.deleteArtistsWithoutAlbums() }
    }

    @Test
    fun `los artistas sin álbumes restantes se podan tras borrar álbumes huérfanos`() = runTest {
        stubLocal(localIds = listOf("viejo"))
        coEvery {
            api.getAlbumList2(type = "alphabeticalByName", size = 500, offset = 0)
        } returns page(listOf(albumDto("otro")))

        val result = repository.syncAlbumsFromServer(startOffset = 0) { }

        assertTrue(result.isSuccess)
        coVerify(exactly = 1) { localDataSource.deleteAlbumsByIds(listOf("viejo")) }
        coVerify(exactly = 1) { localDataSource.deleteArtistsWithoutAlbums() }
    }

    @Test
    fun `una poda mayor que el chunk borra todo en trozos de como máximo 500 ids`() = runTest {
        val orphans = (0 until 1200).map { "orphan-$it" }
        stubLocal(localIds = orphans + "nuevo")
        coEvery {
            api.getAlbumList2(type = "alphabeticalByName", size = 500, offset = 0)
        } returns page(listOf(albumDto("nuevo")))

        val albumChunks = mutableListOf<List<String>>()
        val trackChunks = mutableListOf<List<String>>()
        coEvery { localDataSource.deleteAlbumsByIds(any()) } answers {
            @Suppress("UNCHECKED_CAST")
            albumChunks.add(firstArg<List<String>>().toList())
            Unit
        }
        coEvery { localDataSource.deleteTracksByAlbumIds(any()) } answers {
            @Suppress("UNCHECKED_CAST")
            trackChunks.add(firstArg<List<String>>().toList())
            Unit
        }

        val result = repository.syncAlbumsFromServer(startOffset = 0) { }

        assertTrue(result.isSuccess)
        assertEquals(listOf(500, 500, 200), albumChunks.map { it.size })
        assertEquals(orphans.toSet(), albumChunks.flatten().toSet())
        assertEquals(albumChunks, trackChunks)
        coVerify(exactly = 1) { localDataSource.deleteArtistsWithoutAlbums() }
    }

    @Test
    fun `si una página del servidor falla no se borra nada`() = runTest {
        stubLocal(localIds = listOf("viejo", "nuevo"))
        coEvery {
            api.getAlbumList2(type = "alphabeticalByName", size = 500, offset = 0)
        } throws RuntimeException("API down")

        val result = repository.syncAlbumsFromServer(startOffset = 0) { }

        assertTrue(result.isFailure)
        verifyNothingDeleted()
    }

    @Test
    fun `si una página intermedia falla no se poda aunque la primera trajera álbumes`() = runTest {
        stubLocal(localIds = listOf("viejo"))
        val fullPage = (0 until 500).map { albumDto("srv-$it") }
        coEvery {
            api.getAlbumList2(type = "alphabeticalByName", size = 500, offset = 0)
        } returns page(fullPage)
        coEvery {
            api.getAlbumList2(type = "alphabeticalByName", size = 500, offset = 500)
        } throws RuntimeException("API down")

        val result = repository.syncAlbumsFromServer(startOffset = 0) { }

        assertTrue(result.isFailure)
        verifyNothingDeleted()
    }

    @Test
    fun `un listado vacío del servidor no se interpreta como biblioteca borrada`() = runTest {
        stubLocal(localIds = listOf("viejo", "nuevo"))
        coEvery {
            api.getAlbumList2(type = "alphabeticalByName", size = 500, offset = 0)
        } returns page(emptyList())

        val result = repository.syncAlbumsFromServer(startOffset = 0) { }

        assertTrue(result.isSuccess)
        assertEquals(0, result.getOrNull())
        verifyNothingDeleted()
    }

    @Test
    fun `un barrido completo que aún contiene todo lo local no borra nada`() = runTest {
        stubLocal(localIds = listOf("a1", "a2"))
        coEvery {
            api.getAlbumList2(type = "alphabeticalByName", size = 500, offset = 0)
        } returns page(listOf(albumDto("a1"), albumDto("a2")))

        val result = repository.syncAlbumsFromServer(startOffset = 0) { }

        assertTrue(result.isSuccess)
        assertEquals(2, result.getOrNull())
        verifyNothingDeleted()
    }

    @Test
    fun `un sync reanudado desde un offset no poda porque el barrido está incompleto`() = runTest {
        stubLocal(localIds = listOf("a1", "a2"))
        coEvery {
            api.getAlbumList2(type = "alphabeticalByName", size = 500, offset = 500)
        } returns page(listOf(albumDto("a2")))

        val result = repository.syncAlbumsFromServer(startOffset = 500) { }

        assertTrue(result.isSuccess)
        assertEquals(1, result.getOrNull())
        verifyNothingDeleted()
    }
}
