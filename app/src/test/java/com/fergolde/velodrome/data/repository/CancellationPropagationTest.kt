package com.fergolde.velodrome.data.repository

import com.fergolde.velodrome.data.local.dao.TrackDao
import com.fergolde.velodrome.data.remote.NavidromeApi
import com.fergolde.velodrome.data.remote.dto.AlbumDetailDto
import com.fergolde.velodrome.data.remote.dto.AlbumDto
import com.fergolde.velodrome.data.remote.dto.AlbumListDto
import com.fergolde.velodrome.data.remote.dto.SongDto
import com.fergolde.velodrome.data.remote.dto.SubsonicResponse
import com.fergolde.velodrome.data.remote.dto.SubsonicResponseDto
import com.fergolde.velodrome.domain.repository.SearchHistoryRepository
import com.fergolde.velodrome.domain.repository.SearchSuggestionRepository
import com.fergolde.velodrome.domain.usecase.AlbumUseCases
import com.fergolde.velodrome.domain.usecase.ArtistUseCases
import com.fergolde.velodrome.domain.usecase.TrackUseCases
import com.fergolde.velodrome.presentation.audio.SmartRadioEngine
import com.fergolde.velodrome.presentation.player.PlayerManager
import com.fergolde.velodrome.presentation.screen.explore.ExploreMemoryCache
import com.fergolde.velodrome.presentation.screen.explore.ExploreViewModel
import com.fergolde.velodrome.util.CacheManager
import com.fergolde.velodrome.util.CredentialsManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

/**
 * La cancelación de corrutinas no es un fallo de red: nunca debe convertirse
 * en un `Result` de error, en un dato parcial ni en un estado de respaldo.
 * Cada caso cubre un punto donde el código la tragaba.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CancellationPropagationTest {

    private val api: NavidromeApi = mockk()
    private val trackDao: TrackDao = mockk()
    private val cacheManager: CacheManager = mockk()
    private val credentialsManager: CredentialsManager = mockk()
    private val context: android.content.Context = mockk {
        every { getString(any()) } returns "resolved"
    }

    private val authRepository = AuthRepositoryImpl(context, api, credentialsManager)
    private val trackRepository = TrackRepositoryImpl(api, trackDao, cacheManager)

    private val albumUseCases: AlbumUseCases = mockk()
    private val artistUseCases: ArtistUseCases = mockk()
    private val trackUseCases: TrackUseCases = mockk()
    private val playerManager: PlayerManager = mockk(relaxed = true)
    private val smartRadioEngine: SmartRadioEngine = mockk(relaxed = true)
    private val searchHistoryRepository: SearchHistoryRepository = mockk(relaxed = true)
    private val searchSuggestionRepository: SearchSuggestionRepository = mockk(relaxed = true)
    private val testDispatcher = StandardTestDispatcher()

    private val sampleSongDto = SongDto(
        id = "t1", title = "Song 1", album = "Album", albumId = "a1",
        artist = "Artist", track = 1, duration = 200, size = 5000000L,
        coverArt = "cov-1", playCount = 10
    )

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { credentialsManager.setTemporaryCredentials(any(), any(), any()) } just runs
        every { credentialsManager.saveCredentials(any(), any(), any()) } just runs
        every { credentialsManager.clearTemporaryCredentials() } just runs

        coEvery { albumUseCases.getRandomLocalAlbums(any()) } returns emptyList()
        coEvery { albumUseCases.getRandomAlbums(any()) } returns Result.success(emptyList())
        coEvery { albumUseCases.getGenres() } returns Result.success(emptyList())
        coEvery { artistUseCases.getRandomLocalArtists(any()) } returns emptyList()
        coEvery { artistUseCases.observeArtists() } returns flowOf(emptyList())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createExploreViewModel(): ExploreViewModel = ExploreViewModel(
        albumUseCases,
        artistUseCases,
        trackUseCases,
        playerManager,
        smartRadioEngine,
        searchHistoryRepository,
        searchSuggestionRepository,
        ExploreMemoryCache()
    )

    /** Ejecuta [block] y devuelve si la cancelación llegó al llamador. */
    private suspend fun cancellationPropagated(block: suspend () -> Unit): Boolean {
        return try {
            block()
            false
        } catch (e: CancellationException) {
            true
        }
    }

    // ===== AuthRepositoryImpl.login =====

    @Test
    fun `login propagates cancellation instead of returning a failed AuthResult`() = runTest {
        coEvery { api.ping() } throws CancellationException("cancelado")

        val propagated = cancellationPropagated {
            val result = authRepository.login("user", "pass", "https://server.com/")
            assertFalse(
                "la cancelación no debe convertirse en un Result: $result",
                result.isSuccess
            )
        }

        assertTrue("la cancelación debe propagarse al llamador", propagated)
        // La limpieza de credenciales temporales sigue ocurriendo: la
        // cancelación no deja secretos en memoria.
        verify { credentialsManager.clearTemporaryCredentials() }
    }

    @Test
    fun `login still maps non cancellation errors to a failed AuthResult`() = runTest {
        coEvery { api.ping() } throws IOException("boom")

        val result = authRepository.login("user", "pass", "https://server.com/")

        assertTrue(result.isSuccess)
        assertFalse(result.getOrNull()!!.success)
        assertEquals("resolved", result.getOrNull()!!.error)
    }

    // ===== TrackRepositoryImpl.getTopGlobalTracks =====

    @Test
    fun `getTopGlobalTracks propagates cancellation from an album request`() = runTest {
        coEvery { api.getAlbumList2(type = "frequent", size = 50) } returns
            SubsonicResponse(
                SubsonicResponseDto(
                    status = "ok",
                    albumList2 = AlbumListDto(albums = listOf(AlbumDto(id = "a1", name = "Album 1")))
                )
            )
        coEvery { api.getAlbum("a1") } throws CancellationException("cancelado")

        var successResult: Any? = null
        val propagated = cancellationPropagated {
            val result = trackRepository.getTopGlobalTracks(10)
            successResult = result
        }

        assertTrue(
            "la cancelación debe propagarse; se devolvió $successResult",
            propagated
        )
    }

    @Test
    fun `getTopGlobalTracks still tolerates a non cancellation album failure`() = runTest {
        coEvery { api.getAlbumList2(type = "frequent", size = 50) } returns
            SubsonicResponse(
                SubsonicResponseDto(
                    status = "ok",
                    albumList2 = AlbumListDto(
                        albums = listOf(
                            AlbumDto(id = "a1", name = "Album 1"),
                            AlbumDto(id = "a2", name = "Album 2")
                        )
                    )
                )
            )
        coEvery { api.getAlbum("a1") } returns SubsonicResponse(
            SubsonicResponseDto(status = "ok", album = AlbumDetailDto(id = "a1", songs = listOf(sampleSongDto)))
        )
        coEvery { api.getAlbum("a2") } throws IOException("404")

        val result = trackRepository.getTopGlobalTracks(10)

        assertTrue(result.isSuccess)
        assertEquals(1, result.getOrNull()!!.size)
    }

    // ===== ExploreViewModel.getMinYear =====

    @Test
    fun `loadContent does not fall back to the default year when getMinYear is cancelled`() = runTest {
        coEvery { albumUseCases.getMinYear() } throws CancellationException("cancelado")

        val viewModel = createExploreViewModel()
        advanceUntilIdle()

        assertEquals(
            "la cancelación no debe pintar el año de respaldo",
            0,
            viewModel.uiState.value.minYear
        )
    }

    @Test
    fun `loadContent still falls back to the default year when getMinYear fails`() = runTest {
        coEvery { albumUseCases.getMinYear() } throws IOException("db down")

        val viewModel = createExploreViewModel()
        advanceUntilIdle()

        assertEquals(1950, viewModel.uiState.value.minYear)
    }
}
