package com.fergolde.velodrome.presentation.screen.home

import android.app.Application
import android.content.Context
import com.fergolde.velodrome.domain.model.Album
import com.fergolde.velodrome.domain.model.Track
import com.fergolde.velodrome.domain.usecase.AlbumUseCases
import com.fergolde.velodrome.domain.usecase.PlaylistUseCases
import com.fergolde.velodrome.domain.usecase.TrackUseCases
import com.fergolde.velodrome.presentation.audio.SmartRadioEngine
import com.fergolde.velodrome.presentation.player.PlayerManager
import io.mockk.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {

    private val context: Context = mockk(relaxed = true)
    private val albumUseCases: AlbumUseCases = mockk(relaxed = true)
    private val trackUseCases: TrackUseCases = mockk(relaxed = true)
    private val playerManager: PlayerManager = mockk(relaxed = true)
    private val smartRadioEngine: SmartRadioEngine = mockk(relaxed = true)
    private val playlistUseCases: PlaylistUseCases = mockk(relaxed = true)
    private val testDispatcher = StandardTestDispatcher()

    private val sampleAlbum = Album(id = "a1", artistId = "art1", artistName = "Artist", title = "Album", year = 2020, genre = "Rock", coverUrl = "cov-1")
    private val sampleTrack = Track(id = "t1", albumId = "a1", title = "Song", durationSec = 180, sizeBytes = 5000000, trackNumber = 1)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        coEvery { albumUseCases.albumCount() } returns 10
        coEvery { albumUseCases.getLatestAlbums(any()) } returns Result.success(emptyList())
        coEvery { albumUseCases.getTopAlbums(any()) } returns Result.success(emptyList())
        coEvery { albumUseCases.getRecentlyPlayedAlbums(any()) } returns Result.success(emptyList())
        coEvery { albumUseCases.getRandomAlbums(any()) } returns Result.success(emptyList())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): HomeViewModel {
        return HomeViewModel(
            context, albumUseCases, trackUseCases, playlistUseCases, playerManager, smartRadioEngine,
            defaultDispatcher = testDispatcher
        )
    }

    @Test
    fun loadLatestAlbums_success() = runTest {
        coEvery { albumUseCases.getLatestAlbums(20) } returns Result.success(listOf(sampleAlbum))

        val vm = createViewModel()
        advanceUntilIdle()

        assertEquals(listOf(sampleAlbum), vm.uiState.value.latestAlbums)
    }

    @Test
    fun loadTopAlbums_success() = runTest {
        coEvery { albumUseCases.getTopAlbums(20) } returns Result.success(listOf(sampleAlbum))

        val vm = createViewModel()
        advanceUntilIdle()

        assertEquals(listOf(sampleAlbum), vm.uiState.value.topAlbums)
    }

    @Test
    fun loadRecentlyPlayedAlbums_success() = runTest {
        coEvery { albumUseCases.getRecentlyPlayedAlbums(20) } returns Result.success(listOf(sampleAlbum))

        val vm = createViewModel()
        advanceUntilIdle()

        assertEquals(listOf(sampleAlbum), vm.uiState.value.recentlyPlayedAlbums)
    }

    @Test
    fun loadRandomAlbums_success() = runTest {
        coEvery { albumUseCases.getRandomAlbums(20) } returns Result.success(listOf(sampleAlbum))

        val vm = createViewModel()
        advanceUntilIdle()

        assertEquals(listOf(sampleAlbum), vm.uiState.value.randomAlbums)
    }

    @Test
    fun playShuffle_startsRadio() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.playShuffle()
        advanceUntilIdle()

        verify { smartRadioEngine.startRadio(any()) }
    }

    @Test
    fun playTop100_fetchesTracksAndPlays() = runTest {
        coEvery { trackUseCases.getTopGlobalTracks(100) } returns Result.success(listOf(sampleTrack))

        val vm = createViewModel()
        advanceUntilIdle()

        vm.playTop100()
        advanceUntilIdle()

        verify { playerManager.playNow(listOf(sampleTrack)) }
    }

    @Test
    fun playTop100_emptyPlaylist_doesNotPlay() = runTest {
        coEvery { trackUseCases.getTopGlobalTracks(100) } returns Result.success(emptyList())

        val vm = createViewModel()
        advanceUntilIdle()

        vm.playTop100()
        advanceUntilIdle()

        verify(exactly = 0) { playerManager.playNow(any<List<Track>>()) }
    }

    @Test(timeout = 10_000)
    fun playTop100_setsLoadingFlagWhileFetchingAndClearsAfterSuccess() = runTest {
        val gate = CompletableDeferred<Unit>()
        coEvery { trackUseCases.getTopGlobalTracks(100) } coAnswers {
            gate.await()
            Result.success(listOf(sampleTrack))
        }

        val vm = createViewModel()
        advanceUntilIdle()

        vm.playTop100()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isLoadingTopTracks)

        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isLoadingTopTracks)
        verify(exactly = 1) { playerManager.playNow(listOf(sampleTrack)) }
    }

    @Test(timeout = 10_000)
    fun playTop100_clearsLoadingFlagAfterFailure() = runTest {
        val gate = CompletableDeferred<Unit>()
        coEvery { trackUseCases.getTopGlobalTracks(100) } coAnswers {
            gate.await()
            Result.failure<List<Track>>(RuntimeException("API down"))
        }

        val vm = createViewModel()
        advanceUntilIdle()

        vm.playTop100()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isLoadingTopTracks)

        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isLoadingTopTracks)
        verify(exactly = 0) { playerManager.playNow(any<List<Track>>()) }
    }

    @Test(timeout = 10_000)
    fun playTop100_secondTapWhileLoadingDoesNotRefetch() = runTest {
        val gate = CompletableDeferred<Unit>()
        coEvery { trackUseCases.getTopGlobalTracks(100) } coAnswers {
            gate.await()
            Result.success(listOf(sampleTrack))
        }

        val vm = createViewModel()
        advanceUntilIdle()

        vm.playTop100()
        advanceUntilIdle()
        vm.playTop100()
        advanceUntilIdle()

        gate.complete(Unit)
        advanceUntilIdle()

        coVerify(exactly = 1) { trackUseCases.getTopGlobalTracks(100) }
        verify(exactly = 1) { playerManager.playNow(any<List<Track>>()) }
        assertFalse(vm.uiState.value.isLoadingTopTracks)
    }

    @Test
    fun playOfflineOnly_fetchesOfflineTracks() = runTest {
        coEvery { trackUseCases.getOfflineTracks() } returns listOf(sampleTrack)

        val vm = createViewModel()
        advanceUntilIdle()

        vm.playOfflineOnly()
        advanceUntilIdle()

        verify { playerManager.playNow(any<List<Track>>()) }
    }

    @Test
    fun playDiscovery_startsRadio() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.playDiscovery()

        verify { smartRadioEngine.startRadio(any()) }
    }
}
