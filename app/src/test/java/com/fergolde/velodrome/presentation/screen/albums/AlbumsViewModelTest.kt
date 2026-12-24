package com.fergolde.velodrome.presentation.screen.albums

import androidx.paging.PagingSource
import com.fergolde.velodrome.domain.model.Album
import com.fergolde.velodrome.domain.model.AlbumSortOrder
import com.fergolde.velodrome.domain.repository.AlbumRepository
import com.fergolde.velodrome.domain.usecase.TrackUseCases
import com.fergolde.velodrome.presentation.player.PlayerManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AlbumsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private val albumRepository: AlbumRepository = mockk()
    private val playerManager: PlayerManager = mockk(relaxed = true)
    private val trackUseCases: TrackUseCases = mockk(relaxed = true)

    private fun album(id: String, title: String, year: Int?) = Album(
        id = id,
        artistId = "a1",
        artistName = "Artist",
        title = title,
        year = year,
        genre = null,
        coverUrl = null
    )

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { albumRepository.getAlbumsPaged(any()) } returns
            mockk<PagingSource<Int, Album>>(relaxed = true)
        every { albumRepository.observeAlbumsChanged() } returns emptyFlow()
        coEvery { albumRepository.searchLocal(any()) } returns emptyList()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): AlbumsViewModel = AlbumsViewModel(
        albumRepository = albumRepository,
        playerManager = playerManager,
        trackUseCases = trackUseCases
    )

    /** El orden por defecto es título ascendente, el comportamiento actual (S2). */
    @Test
    fun `el orden por defecto es título ascendente`() = runTest(testDispatcher) {
        val viewModel = createViewModel()

        assertEquals(AlbumSortOrder.TITLE_ASC, viewModel.uiState.value.sortOrder)
    }

    @Test
    fun `onSortOrderChange actualiza el estado`() = runTest(testDispatcher) {
        val viewModel = createViewModel()

        viewModel.onSortOrderChange(AlbumSortOrder.YEAR_DESC)

        assertEquals(AlbumSortOrder.YEAR_DESC, viewModel.uiState.value.sortOrder)
    }

    /**
     * Los resultados de búsqueda llegan sin orden del repositorio: el
     * ViewModel los presenta ordenados con el orden vigente (S3).
     */
    @Test
    fun `los resultados de búsqueda se ordenan con el orden vigente`() = runTest(testDispatcher) {
        coEvery { albumRepository.searchLocal("a") } returns listOf(
            album("b", "Beta", 2020),
            album("g", "Gamma", null),
            album("a", "Alpha", 1990)
        )
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.onSearchQueryChange("a")
        advanceUntilIdle()

        // Título ascendente por defecto (S2/S3).
        assertEquals(listOf("a", "b", "g"), viewModel.uiState.value.searchResults.map { it.id })
    }

    /**
     * Cambiar el orden reordena al instante los resultados ya en pantalla,
     * sin esperar una nueva búsqueda ni el debounce (S3).
     */
    @Test
    fun `cambiar el orden reordena los resultados ya en pantalla sin nueva búsqueda`() =
        runTest(testDispatcher) {
            coEvery { albumRepository.searchLocal("a") } returns listOf(
                album("b", "Beta", 2020),
                album("g", "Gamma", null),
                album("a", "Alpha", 1990)
            )
            val viewModel = createViewModel()
            advanceUntilIdle()
            viewModel.onSearchQueryChange("a")
            advanceUntilIdle()
            assertEquals(listOf("a", "b", "g"), viewModel.uiState.value.searchResults.map { it.id })

            viewModel.onSortOrderChange(AlbumSortOrder.YEAR_DESC)

            // Año descendente, con el álbum sin año último, sin avanzar tiempo.
            assertEquals(listOf("b", "a", "g"), viewModel.uiState.value.searchResults.map { it.id })
            coVerify(exactly = 1) { albumRepository.searchLocal("a") }
        }

    /** Un orden elegido antes de buscar también se aplica a lo que llega (S3). */
    @Test
    fun `un orden elegido antes de buscar se aplica a los resultados`() = runTest(testDispatcher) {
        coEvery { albumRepository.searchLocal("a") } returns listOf(
            album("b", "Beta", 2020),
            album("g", "Gamma", null),
            album("a", "Alpha", 1990)
        )
        val viewModel = createViewModel()
        advanceUntilIdle()
        viewModel.onSortOrderChange(AlbumSortOrder.YEAR_ASC)

        viewModel.onSearchQueryChange("a")
        advanceUntilIdle()

        assertEquals(listOf("a", "b", "g"), viewModel.uiState.value.searchResults.map { it.id })
    }
}
