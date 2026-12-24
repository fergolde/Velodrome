package com.fergolde.velodrome.data.repository

import androidx.paging.PagingSource
import com.fergolde.velodrome.data.local.datasource.LocalMusicDataSource
import com.fergolde.velodrome.data.local.entity.AlbumEntity
import com.fergolde.velodrome.data.remote.NavidromeApi
import com.fergolde.velodrome.domain.model.AlbumSortOrder
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * El orden queda capturado en cada instancia de [AlbumPagingSource] (S1, S2):
 * el repositorio lo pasa al construirla y cada carga lo reenvía al datasource.
 */
class AlbumPagingSourceOrderTest {

    private val localDataSource: LocalMusicDataSource = mockk()
    private val repository = AlbumRepositoryImpl(mockk<NavidromeApi>(), localDataSource)

    private fun entity(id: String) = AlbumEntity(
        id = id,
        artistId = "art1",
        artistName = "Artist",
        title = "Album $id",
        year = 2020,
        genre = null,
        coverUrl = null
    )

    private suspend fun loadFirstPage(source: PagingSource<Int, com.fergolde.velodrome.domain.model.Album>): List<String> {
        val result = source.load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 20, placeholdersEnabled = false)
        )
        return (result as PagingSource.LoadResult.Page).data.map { it.id }
    }

    @Test
    fun `la instancia conserva el orden con el que fue creada`() = runTest {
        coEvery { localDataSource.getAlbumsPage(offset = 0, limit = 20, order = AlbumSortOrder.YEAR_DESC) } returns listOf(entity("y"))
        coEvery { localDataSource.getAlbumsPage(offset = 0, limit = 20, order = AlbumSortOrder.TITLE_ASC) } returns listOf(entity("t"))

        val byYear = AlbumPagingSource(localDataSource, AlbumSortOrder.YEAR_DESC)
        val byTitle = AlbumPagingSource(localDataSource, AlbumSortOrder.TITLE_ASC)

        assertEquals(listOf("y"), loadFirstPage(byYear))
        assertEquals(listOf("t"), loadFirstPage(byTitle))
    }

    @Test
    fun `getAlbumsPaged reenvía el orden y por defecto es título ascendente`() = runTest {
        coEvery { localDataSource.getAlbumsPage(offset = 0, limit = 20, order = AlbumSortOrder.YEAR_ASC) } returns listOf(entity("y"))
        coEvery { localDataSource.getAlbumsPage(offset = 0, limit = 20, order = AlbumSortOrder.TITLE_ASC) } returns listOf(entity("t"))

        assertEquals(listOf("y"), loadFirstPage(repository.getAlbumsPaged(AlbumSortOrder.YEAR_ASC)))
        assertEquals(listOf("t"), loadFirstPage(repository.getAlbumsPaged()))
    }
}
