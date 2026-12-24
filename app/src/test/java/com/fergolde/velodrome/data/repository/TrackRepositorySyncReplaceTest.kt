package com.fergolde.velodrome.data.repository

import com.fergolde.velodrome.data.local.dao.TrackDao
import com.fergolde.velodrome.data.local.entity.TrackEntity
import com.fergolde.velodrome.data.remote.NavidromeApi
import com.fergolde.velodrome.data.remote.dto.DirectoryDto
import com.fergolde.velodrome.data.remote.dto.ErrorDto
import com.fergolde.velodrome.data.remote.dto.SongDto
import com.fergolde.velodrome.data.remote.dto.SubsonicResponse
import com.fergolde.velodrome.data.remote.dto.SubsonicResponseDto
import com.fergolde.velodrome.util.CacheManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reemplazo transaccional de los tracks de un álbum (S2, S5, S6): tras un
 * sync exitoso, los tracks locales del álbum que el servidor ya no devuelve
 * se borran y los actuales se upsertan en la misma transacción; un fallo no
 * borra nada y una respuesta ok sin canciones limpia el álbum.
 */
class TrackRepositorySyncReplaceTest {

    private val api: NavidromeApi = mockk()
    private val trackDao: TrackDao = mockk()
    private val cacheManager: CacheManager = mockk()
    private val repository = TrackRepositoryImpl(api, trackDao, cacheManager)

    private var capturedTracks: List<TrackEntity> = emptyList()
    private var capturedStaleChunks: List<List<String>> = emptyList()

    private fun song(id: String, albumId: String = "a1") = SongDto(
        id = id,
        title = "Title $id",
        album = "Album",
        albumId = albumId,
        artist = "Artist",
        track = 1,
        duration = 200,
        size = 1000L,
        coverArt = "cov-$id",
        playCount = 0
    )

    private fun okResponse(children: List<SongDto>?) = SubsonicResponse(
        SubsonicResponseDto(status = "ok", directory = DirectoryDto(child = children))
    )

    /** Stub del DAO con captura de lo que la transacción de reemplazo recibiría. */
    private fun stubDao(localIdsByAlbum: Map<String, List<String>>) {
        coEvery { trackDao.getTrackIdsForAlbum(any()) } answers {
            localIdsByAlbum[firstArg<String>()] ?: emptyList()
        }
        coEvery { trackDao.replaceTracksForAlbum(any(), any()) } answers {
            @Suppress("UNCHECKED_CAST")
            capturedTracks = firstArg<List<TrackEntity>>().toList()
            @Suppress("UNCHECKED_CAST")
            capturedStaleChunks = secondArg<List<List<String>>>().map { it.toList() }
            Unit
        }
    }

    @Test
    fun `un track local ausente en la respuesta exitosa se borra y los actuales se upsertan`() = runTest {
        stubDao(mapOf("a1" to listOf("t1", "t2", "t3")))
        coEvery { api.getMusicDirectory("a1") } returns okResponse(listOf(song("t1"), song("t4")))

        val result = repository.syncTracksForAlbum("a1")

        assertTrue(result.isSuccess)
        assertEquals(listOf("t1", "t4"), capturedTracks.map { it.id })
        assertTrue(capturedTracks.all { it.albumId == "a1" })
        assertEquals(listOf(listOf("t2", "t3")), capturedStaleChunks)
        coVerify(exactly = 1) { trackDao.replaceTracksForAlbum(any(), any()) }
    }

    @Test
    fun `si la petición al servidor lanza, no se borra ni se upserta nada`() = runTest {
        stubDao(mapOf("a1" to listOf("t1", "t2")))
        coEvery { api.getMusicDirectory("a1") } throws RuntimeException("API down")

        val result = repository.syncTracksForAlbum("a1")

        assertTrue(result.isFailure)
        coVerify(exactly = 0) { trackDao.replaceTracksForAlbum(any(), any()) }
        coVerify(exactly = 0) { trackDao.getTrackIdsForAlbum(any()) }
    }

    @Test
    fun `si el servidor responde con error Subsonic, no se borra nada`() = runTest {
        stubDao(mapOf("a1" to listOf("t1", "t2")))
        coEvery { api.getMusicDirectory("a1") } returns SubsonicResponse(
            SubsonicResponseDto(status = "failed", error = ErrorDto(code = 50, message = "Server error"))
        )

        val result = repository.syncTracksForAlbum("a1")

        assertTrue(result.isFailure)
        coVerify(exactly = 0) { trackDao.replaceTracksForAlbum(any(), any()) }
        coVerify(exactly = 0) { trackDao.getTrackIdsForAlbum(any()) }
    }

    @Test
    fun `una respuesta exitosa sin canciones limpia los tracks del álbum`() = runTest {
        stubDao(mapOf("a1" to listOf("t1", "t2")))
        coEvery { api.getMusicDirectory("a1") } returns okResponse(emptyList())

        val result = repository.syncTracksForAlbum("a1")

        assertTrue(result.isSuccess)
        assertEquals(emptyList<TrackEntity>(), capturedTracks)
        assertEquals(listOf(listOf("t1", "t2")), capturedStaleChunks)
    }

    @Test
    fun `una respuesta exitosa sin directorio también limpia los tracks del álbum`() = runTest {
        stubDao(mapOf("a1" to listOf("t1", "t2")))
        coEvery { api.getMusicDirectory("a1") } returns SubsonicResponse(
            SubsonicResponseDto(status = "ok", directory = null)
        )

        val result = repository.syncTracksForAlbum("a1")

        assertTrue(result.isSuccess)
        assertEquals(emptyList<TrackEntity>(), capturedTracks)
        assertEquals(listOf(listOf("t1", "t2")), capturedStaleChunks)
    }

    @Test
    fun `el sync de un álbum nunca toca los tracks de otros álbumes`() = runTest {
        stubDao(mapOf("a1" to listOf("t1", "t2"), "a2" to listOf("other-1", "other-2")))
        coEvery { api.getMusicDirectory("a1") } returns okResponse(listOf(song("t1")))

        val result = repository.syncTracksForAlbum("a1")

        assertTrue(result.isSuccess)
        coVerify(exactly = 1) { trackDao.getTrackIdsForAlbum("a1") }
        coVerify(exactly = 0) { trackDao.getTrackIdsForAlbum("a2") }
        assertEquals(listOf(listOf("t2")), capturedStaleChunks)
        assertTrue(capturedStaleChunks.flatten().none { it.startsWith("other-") })
    }

    @Test
    fun `una poda mayor que el chunk borra todo en trozos de como máximo 500 ids`() = runTest {
        val stale = (0 until 1200).map { "stale-$it" }
        stubDao(mapOf("a1" to listOf("keep-1") + stale))
        coEvery { api.getMusicDirectory("a1") } returns okResponse(listOf(song("keep-1")))

        val result = repository.syncTracksForAlbum("a1")

        assertTrue(result.isSuccess)
        assertEquals(listOf(500, 500, 200), capturedStaleChunks.map { it.size })
        assertEquals(stale.toSet(), capturedStaleChunks.flatten().toSet())
        assertEquals(listOf("keep-1"), capturedTracks.map { it.id })
    }
}
