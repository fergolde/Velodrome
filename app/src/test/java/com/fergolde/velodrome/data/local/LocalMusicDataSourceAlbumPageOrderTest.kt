package com.fergolde.velodrome.data.local

import com.fergolde.velodrome.data.local.dao.AlbumDao
import com.fergolde.velodrome.data.local.dao.ArtistDao
import com.fergolde.velodrome.data.local.dao.TrackDao
import com.fergolde.velodrome.data.local.datasource.LocalMusicDataSource
import com.fergolde.velodrome.data.local.entity.AlbumEntity
import com.fergolde.velodrome.domain.model.AlbumSortOrder
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * El datasource despacha cada orden a su consulta DAO explícita (S1, S4) y
 * el orden por defecto conserva el comportamiento actual: título ascendente (S2).
 */
class LocalMusicDataSourceAlbumPageOrderTest {

    private val albumDao: AlbumDao = mockk()
    private val dataSource = LocalMusicDataSource(mockk<ArtistDao>(), albumDao, mockk<TrackDao>())

    private fun entity(id: String) = AlbumEntity(
        id = id,
        artistId = "art1",
        artistName = "Artist",
        title = "Album $id",
        year = 2020,
        genre = null,
        coverUrl = null
    )

    @Test
    fun `sin orden explícito usa título ascendente`() = runTest {
        coEvery { albumDao.getAlbumsPageByTitleAsc(offset = 0, limit = 20) } returns listOf(entity("t"))

        val result = dataSource.getAlbumsPage(offset = 0, limit = 20)

        assertEquals(listOf("t"), result.map { it.id })
        coVerify(exactly = 1) { albumDao.getAlbumsPageByTitleAsc(offset = 0, limit = 20) }
    }

    @Test
    fun `cada orden despacha a su consulta DAO`() = runTest {
        coEvery { albumDao.getAlbumsPageByTitleAsc(any(), any()) } returns listOf(entity("title-asc"))
        coEvery { albumDao.getAlbumsPageByTitleDesc(any(), any()) } returns listOf(entity("title-desc"))
        coEvery { albumDao.getAlbumsPageByYearAsc(any(), any()) } returns listOf(entity("year-asc"))
        coEvery { albumDao.getAlbumsPageByYearDesc(any(), any()) } returns listOf(entity("year-desc"))

        assertEquals("title-asc", dataSource.getAlbumsPage(0, 20, AlbumSortOrder.TITLE_ASC).single().id)
        assertEquals("title-desc", dataSource.getAlbumsPage(0, 20, AlbumSortOrder.TITLE_DESC).single().id)
        assertEquals("year-asc", dataSource.getAlbumsPage(0, 20, AlbumSortOrder.YEAR_ASC).single().id)
        assertEquals("year-desc", dataSource.getAlbumsPage(0, 20, AlbumSortOrder.YEAR_DESC).single().id)
    }
}
