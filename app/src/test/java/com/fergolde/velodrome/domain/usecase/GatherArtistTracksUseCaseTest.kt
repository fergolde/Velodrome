package com.fergolde.velodrome.domain.usecase

import com.fergolde.velodrome.domain.model.Album
import com.fergolde.velodrome.domain.model.Track
import com.fergolde.velodrome.domain.repository.TrackRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GatherArtistTracksUseCaseTest {

    private val repository: TrackRepository = mockk()
    private val useCase = GatherArtistTracksUseCase(repository)

    private fun album(id: String, songCount: Int?) = Album(
        id = id,
        artistId = "artist1",
        artistName = "Artist",
        title = "Album $id",
        year = 2020,
        genre = null,
        coverUrl = null,
        songCount = songCount
    )

    private fun track(id: String, albumId: String, trackNumber: Int) = Track(
        id = id,
        albumId = albumId,
        albumName = "Album $albumId",
        artistName = "Artist",
        title = "Track $id",
        durationSec = 180,
        sizeBytes = 0L,
        trackNumber = trackNumber
    )

    @Test(timeout = 5_000)
    fun `álbum completo no se sincroniza`() = runTest {
        val albums = listOf(album("a1", songCount = 2))
        val local = listOf(track("t1", "a1", 1), track("t2", "a1", 2))
        coEvery { repository.getTracksForAlbumIds(any()) } returnsMany listOf(local, local)

        val result = useCase(albums)

        assertEquals(local.map { it.id }, result.map { it.id })
        coVerify(exactly = 0) { repository.syncTracksForAlbum(any()) }
    }

    @Test(timeout = 5_000)
    fun `álbum parcial se sincroniza`() = runTest {
        val albums = listOf(album("a1", songCount = 12))
        val partial = listOf(track("t1", "a1", 1))
        val full = (1..12).map { track("t$it", "a1", it) }
        coEvery { repository.getTracksForAlbumIds(any()) } returnsMany listOf(partial, full)
        coEvery { repository.syncTracksForAlbum(any()) } returns Result.success(Unit)

        val result = useCase(albums)

        assertEquals(full.map { it.id }, result.map { it.id })
        coVerify(exactly = 1) { repository.syncTracksForAlbum("a1") }
    }

    @Test(timeout = 5_000)
    fun `álbum con más canciones locales que songCount se sincroniza`() = runTest {
        val albums = listOf(album("a1", songCount = 2))
        val local = listOf(track("t1", "a1", 1), track("t2", "a1", 2), track("t3", "a1", 3))
        coEvery { repository.getTracksForAlbumIds(any()) } returnsMany listOf(local, local)
        coEvery { repository.syncTracksForAlbum(any()) } returns Result.success(Unit)

        useCase(albums)

        coVerify(exactly = 1) { repository.syncTracksForAlbum("a1") }
    }

    @Test(timeout = 5_000)
    fun `álbum con songCount nulo se sincroniza`() = runTest {
        val albums = listOf(album("a1", songCount = null))
        val local = listOf(track("t1", "a1", 1))
        coEvery { repository.getTracksForAlbumIds(any()) } returnsMany listOf(local, local)
        coEvery { repository.syncTracksForAlbum(any()) } returns Result.success(Unit)

        useCase(albums)

        coVerify(exactly = 1) { repository.syncTracksForAlbum("a1") }
    }

    @Test(timeout = 5_000)
    fun `todos completos cero sincronizaciones y devuelve las locales`() = runTest {
        val albums = listOf(album("a1", songCount = 1), album("a2", songCount = 1))
        val local = listOf(track("t1", "a1", 1), track("t2", "a2", 1))
        coEvery { repository.getTracksForAlbumIds(any()) } returnsMany listOf(local, local)

        val result = useCase(albums)

        assertEquals(local.map { it.id }, result.map { it.id })
        coVerify(exactly = 0) { repository.syncTracksForAlbum(any()) }
    }

    @Test(timeout = 5_000)
    fun `ordena por posición del álbum y luego por trackNumber`() = runTest {
        val albums = listOf(album("a1", songCount = 2), album("a2", songCount = 2))
        // La consulta local ordena solo por trackNumber: todos los 1 antes que los 2.
        val interleaved = listOf(
            track("a1-1", "a1", 1),
            track("a2-1", "a2", 1),
            track("a1-2", "a1", 2),
            track("a2-2", "a2", 2)
        )
        coEvery { repository.getTracksForAlbumIds(any()) } returnsMany listOf(interleaved, interleaved)

        val result = useCase(albums)

        assertEquals(listOf("a1-1", "a1-2", "a2-1", "a2-2"), result.map { it.id })
        coVerify(exactly = 0) { repository.syncTracksForAlbum(any()) }
    }

    @Test(timeout = 5_000)
    fun `fallo de sincronización se tolera y devuelve las canciones locales`() = runTest {
        val albums = listOf(album("a1", songCount = 12))
        val partial = listOf(track("t1", "a1", 1))
        coEvery { repository.getTracksForAlbumIds(any()) } returnsMany listOf(partial, partial)
        coEvery { repository.syncTracksForAlbum(any()) } returns
            Result.failure(RuntimeException("sin red"))

        val result = useCase(albums)

        assertEquals(partial.map { it.id }, result.map { it.id })
        coVerify(exactly = 1) { repository.syncTracksForAlbum("a1") }
    }

    @Test(timeout = 5_000)
    fun `cancelación se propaga`() = runTest {
        val albums = listOf(album("a1", songCount = 1))
        coEvery { repository.getTracksForAlbumIds(any()) } coAnswers { awaitCancellation() }

        val job = async { useCase(albums) }
        job.cancel()
        job.join()

        assertTrue(job.isCancelled)
    }

    @Test(timeout = 5_000)
    fun `entrada vacía devuelve vacío sin tocar el repositorio`() = runTest {
        val result = useCase(emptyList())

        assertTrue(result.isEmpty())
        coVerify(exactly = 0) { repository.getTracksForAlbumIds(any()) }
        coVerify(exactly = 0) { repository.syncTracksForAlbum(any()) }
    }
}
