package com.fergolde.velodrome.presentation.screen.explore

import com.fergolde.velodrome.domain.model.Album
import com.fergolde.velodrome.domain.model.Artist
import com.fergolde.velodrome.domain.model.Track
import com.fergolde.velodrome.domain.repository.SearchHistoryRepository
import com.fergolde.velodrome.domain.repository.SearchSuggestionRepository
import com.fergolde.velodrome.domain.usecase.AlbumUseCases
import com.fergolde.velodrome.domain.usecase.ArtistUseCases
import com.fergolde.velodrome.domain.usecase.TrackUseCases
import com.fergolde.velodrome.presentation.audio.SmartRadioEngine
import com.fergolde.velodrome.presentation.player.PlayerManager
import io.mockk.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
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
class ExploreViewModelTest {

    private val albumUseCases: AlbumUseCases = mockk()
    private val artistUseCases: ArtistUseCases = mockk()
    private val trackUseCases: TrackUseCases = mockk()
    private val playerManager: PlayerManager = mockk(relaxed = true)
    private val smartRadioEngine: SmartRadioEngine = mockk(relaxed = true)
    private val searchHistoryRepository: SearchHistoryRepository = mockk(relaxed = true)
    private val searchSuggestionRepository: SearchSuggestionRepository = mockk(relaxed = true)
    private val testDispatcher = StandardTestDispatcher()

    private val sampleAlbum = Album(id = "a1", artistId = "art1", artistName = "Artist", title = "Album", year = 2020, genre = "Rock", coverUrl = "cov-1")
    private val sampleArtist = Artist(id = "art1", name = "Artist", albumCount = 3, coverUrl = null)
    private val sampleTrack = Track(id = "t1", albumId = "a1", title = "Song", durationSec = 180, sizeBytes = 5000000, trackNumber = 1)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        coEvery { albumUseCases.getMinYear() } returns 1980
        coEvery { artistUseCases.observeArtists() } returns flowOf(emptyList())
        coEvery { albumUseCases.getRandomAlbums(20) } returns Result.success(emptyList())
        coEvery { albumUseCases.getRandomAlbums(10) } returns Result.success(emptyList())
        coEvery { albumUseCases.getRandomAlbums(12) } returns Result.success(emptyList())
        coEvery { albumUseCases.getRandomLocalAlbums(any()) } returns emptyList()
        coEvery { artistUseCases.getRandomLocalArtists(any()) } returns emptyList()
        coEvery { albumUseCases.getGenres() } returns Result.success(emptyList())
        coEvery { albumUseCases.refreshGenres() } returns Result.success(emptyList())
        coEvery { artistUseCases.searchLocal(any()) } returns emptyList()
        coEvery { albumUseCases.searchLocal(any()) } returns emptyList()
        every { searchHistoryRepository.observeHistory() } returns flowOf(emptyList())
        coEvery { searchSuggestionRepository.suggestArtists(any(), any()) } returns emptyList()
        coEvery { searchSuggestionRepository.suggestAlbums(any(), any()) } returns emptyList()
        coEvery { searchSuggestionRepository.suggestTracks(any(), any()) } returns emptyList()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(cache: ExploreMemoryCache = ExploreMemoryCache()): ExploreViewModel {
        return ExploreViewModel(
            albumUseCases,
            artistUseCases,
            trackUseCases,
            playerManager,
            smartRadioEngine,
            searchHistoryRepository,
            searchSuggestionRepository,
            cache
        )
    }

    @Test
    fun initialState_isDefault() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isSearching)
        assertEquals("", state.searchQuery)
        assertTrue(state.genres.isEmpty())
        assertTrue(state.selectedGenres.isEmpty())
        assertNull(state.selectedYearRange)
    }

    @Test
    fun onGenreToggle_addsGenre() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.onGenreToggle("Rock")

        assertTrue(vm.uiState.value.selectedGenres.contains("Rock"))
    }

    @Test
    fun onGenreToggle_removesGenre() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.onGenreToggle("Rock")
        vm.onGenreToggle("Rock")

        assertFalse(vm.uiState.value.selectedGenres.contains("Rock"))
    }

    @Test
    fun onGenreToggle_multipleGenres() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.onGenreToggle("Rock")
        vm.onGenreToggle("Pop")

        assertEquals(setOf("Rock", "Pop"), vm.uiState.value.selectedGenres)
    }

    @Test
    fun onSearchQueryChange_updatesQuery() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.onSearchQueryChange("test query")

        assertEquals("test query", vm.uiState.value.searchQuery)
    }

    @Test
    fun clearSearch_resetsState() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.clearSearch()

        assertEquals("", vm.uiState.value.searchQuery)
        assertFalse(vm.uiState.value.isSearching)
    }

    @Test
    fun onPlayGenres_callsSmartRadioEngine() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.onPlayGenres()
        advanceUntilIdle()

        verify { smartRadioEngine.startRadio(any()) }
    }

    @Test
    fun onYearRangeSelected_updatesState() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        val range = 2000..2020
        vm.onYearRangeSelected(range)

        assertEquals(range, vm.uiState.value.selectedYearRange)
    }

    @Test
    fun onYearRangeSelected_null() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.onYearRangeSelected(null)

        assertNull(vm.uiState.value.selectedYearRange)
    }

    @Test
    fun playSearchedTrack_delegatesToPlayerManager() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.playSearchedTrack(sampleTrack)

        verify { playerManager.playTrack(sampleTrack) }
    }

    @Test
    fun onPlayTrackNow_delegates() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.onPlayTrackNow(sampleTrack)

        verify { playerManager.playNow(sampleTrack) }
    }

    @Test
    fun onPlayTrackNext_delegates() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.onPlayTrackNext(sampleTrack)

        verify { playerManager.playNext(sampleTrack) }
    }

    @Test
    fun onAddTrackToQueue_delegates() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.onAddTrackToQueue(sampleTrack)

        verify { playerManager.addToQueue(sampleTrack) }
    }

    @Test
    fun localRandomAlbums_shownInstantlyWhenRemoteFails() = runTest {
        coEvery { albumUseCases.getRandomLocalAlbums(12) } returns listOf(sampleAlbum)
        coEvery { albumUseCases.getRandomAlbums(12) } returns Result.failure(IllegalStateException("sin red"))

        val vm = createViewModel()
        advanceUntilIdle()

        assertEquals(listOf(sampleAlbum), vm.uiState.value.randomAlbums)
    }

    @Test
    fun remoteRandomAlbums_replaceLocalOnSuccess() = runTest {
        val remote = sampleAlbum.copy(id = "remote")
        coEvery { albumUseCases.getRandomLocalAlbums(12) } returns listOf(sampleAlbum)
        coEvery { albumUseCases.getRandomAlbums(12) } returns Result.success(listOf(remote))

        val vm = createViewModel()
        advanceUntilIdle()

        assertEquals(listOf(remote), vm.uiState.value.randomAlbums)
    }

    @Test
    fun refresh_fetchesRemoteRandomAndGenres() = runTest {
        val remote = sampleAlbum.copy(id = "remote")
        coEvery { albumUseCases.getRandomAlbums(12) } returns Result.success(listOf(remote))
        coEvery { albumUseCases.refreshGenres() } returns Result.success(listOf("Rock"))

        val vm = createViewModel()
        advanceUntilIdle()
        vm.refresh()
        advanceUntilIdle()

        assertEquals(listOf(remote), vm.uiState.value.randomAlbums)
        assertEquals(listOf("Rock"), vm.uiState.value.genres)
        assertFalse(vm.uiState.value.isRefreshing)
    }

    @Test
    fun cachedContent_paintedInstantly() = runTest {
        val cache = ExploreMemoryCache()
        cache.storeAlbums(listOf(sampleAlbum))
        cache.storeArtists(listOf(sampleArtist))
        cache.storeGenres(listOf("Rock"))
        coEvery { albumUseCases.getRandomAlbums(12) } returns Result.success(listOf(sampleAlbum))

        val vm = createViewModel(cache)
        advanceUntilIdle()

        assertEquals(listOf(sampleAlbum), vm.uiState.value.randomAlbums)
        assertEquals(listOf(sampleArtist), vm.uiState.value.randomArtists)
        assertEquals(listOf("Rock"), vm.uiState.value.genres)
        assertFalse(vm.uiState.value.isLoading)
    }

    @Test
    fun localArtists_shownInstantlyWithoutCollecting() = runTest {
        coEvery { artistUseCases.getRandomLocalArtists(20) } returns listOf(sampleArtist)

        val vm = createViewModel()
        advanceUntilIdle()

        assertEquals(listOf(sampleArtist), vm.uiState.value.randomArtists)
    }

    @Test
    fun emptyLocalArtists_fallsBackToFirstFlowEmission() = runTest {
        coEvery { artistUseCases.getRandomLocalArtists(20) } returns emptyList()
        every { artistUseCases.observeArtists() } returns flowOf(listOf(sampleArtist))

        val vm = createViewModel()
        advanceUntilIdle()

        assertEquals(listOf(sampleArtist), vm.uiState.value.randomArtists)
    }

    @Test
    fun refresh_rerollsLocalArtists() = runTest {
        val rerolled = sampleArtist.copy(id = "fresh")
        coEvery { artistUseCases.getRandomLocalArtists(20) } returns listOf(rerolled)

        val vm = createViewModel()
        advanceUntilIdle()
        vm.refresh()
        advanceUntilIdle()

        assertEquals(listOf(rerolled), vm.uiState.value.randomArtists)
        assertFalse(vm.uiState.value.isRefreshing)
    }

    @Test
    fun freshCache_skipsRemoteReload() = runTest {
        val cache = ExploreMemoryCache()
        cache.storeAlbums(listOf(sampleAlbum))
        cache.storeGenres(listOf("Rock"))

        val vm = createViewModel(cache)
        advanceUntilIdle()

        coVerify(exactly = 0) { albumUseCases.getRandomAlbums(12) }
    }

    @Test
    fun cacheFreshness_respectsTtl() {
        assertFalse(isExploreCacheFresh(0L, 1_000L))
        assertTrue(isExploreCacheFresh(1_000L, 1_000L + 10_000L))
        assertFalse(isExploreCacheFresh(1_000L, 1_000L + EXPLORE_MEMORY_TTL_MS + 1))
        assertFalse(isExploreCacheFresh(2_000L, 1_000L))
    }

    @Test
    fun loadContent_fetchesGenres() = runTest {
        coEvery { albumUseCases.getGenres() } returns Result.success(listOf("Rock", "Pop"))

        val vm = createViewModel()
        advanceUntilIdle()

        assertEquals(listOf("Rock", "Pop"), vm.uiState.value.genres)
    }

    // ── Historial de búsquedas (S1) ──────────────────────────────────────

    @Test
    fun storedHistory_isExposedInState() = runTest {
        every { searchHistoryRepository.observeHistory() } returns flowOf(listOf("daft punk", "air"))

        val vm = createViewModel()
        advanceUntilIdle()

        assertEquals(listOf("daft punk", "air"), vm.uiState.value.searchHistory)
    }

    @Test
    fun successfulRemoteSearch_recordsTheQueryInHistory() = runTest {
        coEvery { trackUseCases.searchRemoteTracks("daft") } returns Result.success(listOf(sampleTrack))

        val vm = createViewModel()
        advanceUntilIdle()

        vm.onSearchQueryChange("daft")
        advanceUntilIdle()

        coVerify { searchHistoryRepository.recordQuery("daft") }
    }

    @Test
    fun failedRemoteSearch_doesNotRecordTheQuery() = runTest {
        coEvery { trackUseCases.searchRemoteTracks("daft") } returns
            Result.failure(IllegalStateException("sin red"))

        val vm = createViewModel()
        advanceUntilIdle()

        vm.onSearchQueryChange("daft")
        advanceUntilIdle()

        coVerify(exactly = 0) { searchHistoryRepository.recordQuery(any()) }
    }

    @Test
    fun blankQuery_isNeverRecorded() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.onSearchQueryChange("   ")
        advanceUntilIdle()

        coVerify(exactly = 0) { searchHistoryRepository.recordQuery(any()) }
    }

    @Test
    fun historyEntriesCanBeRemovedAndCleared() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.onRemoveHistoryEntry("air")
        vm.onClearSearchHistory()
        advanceUntilIdle()

        coVerify { searchHistoryRepository.removeQuery("air") }
        coVerify { searchHistoryRepository.clearHistory() }
    }

    @Test
    fun tappingAHistoryEntry_runsThatSearchAgain() = runTest {
        coEvery { trackUseCases.searchRemoteTracks("air") } returns Result.success(emptyList())

        val vm = createViewModel()
        advanceUntilIdle()

        vm.onHistoryEntryClick("air")
        advanceUntilIdle()

        assertEquals("air", vm.uiState.value.searchQuery)
        coVerify { trackUseCases.searchRemoteTracks("air") }
    }

    // ── Sugerencias locales (S3) ──────────────────────────────────────────

    @Test
    fun typing_exposesLocalPrefixSuggestions() = runTest {
        coEvery { trackUseCases.searchRemoteTracks("art") } returns Result.success(emptyList())
        coEvery { searchSuggestionRepository.suggestArtists("art") } returns listOf(sampleArtist)
        coEvery { searchSuggestionRepository.suggestAlbums("art") } returns listOf(sampleAlbum)
        coEvery { searchSuggestionRepository.suggestTracks("art") } returns listOf(sampleTrack)

        val vm = createViewModel()
        advanceUntilIdle()

        vm.onSearchQueryChange("art")
        advanceUntilIdle()

        val suggestions = vm.uiState.value.suggestions
        assertEquals(listOf(sampleArtist), suggestions.artists)
        assertEquals(listOf(sampleAlbum), suggestions.albums)
        assertEquals(listOf(sampleTrack), suggestions.tracks)
    }

    @Test
    fun clearingTheSearch_dropsTheSuggestions() = runTest {
        coEvery { trackUseCases.searchRemoteTracks("art") } returns Result.success(emptyList())
        coEvery { searchSuggestionRepository.suggestArtists("art") } returns listOf(sampleArtist)

        val vm = createViewModel()
        advanceUntilIdle()
        vm.onSearchQueryChange("art")
        advanceUntilIdle()

        vm.clearSearch()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.suggestions.isEmpty)
    }
}
