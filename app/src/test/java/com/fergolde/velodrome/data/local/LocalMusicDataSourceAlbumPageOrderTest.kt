package com.fergolde.velodrome.data.local

import androidx.paging.PagingSource
import com.fergolde.velodrome.data.local.dao.AlbumDao
import com.fergolde.velodrome.data.local.dao.ArtistDao
import com.fergolde.velodrome.data.local.dao.TrackDao
import com.fergolde.velodrome.data.local.datasource.LocalMusicDataSource
import com.fergolde.velodrome.data.local.entity.AlbumEntity
import com.fergolde.velodrome.domain.model.AlbumSortOrder
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * El datasource despacha cada orden a su consulta DAO explícita (S1, S4) y
 * el orden por defecto conserva el comportamiento actual: título ascendente (S2).
 * Con room-paging el despacheo es la identidad de la fuente devuelta.
 */
class LocalMusicDataSourceAlbumPageOrderTest {

    private val albumDao: AlbumDao = mockk()
    private val dataSource = LocalMusicDataSource(mockk<ArtistDao>(), albumDao, mockk<TrackDao>())

    @Test
    fun `cada orden despacha a su consulta DAO y el defecto es título ascendente`() {
        val byTitleAsc: PagingSource<Int, AlbumEntity> = mockk()
        val byTitleDesc: PagingSource<Int, AlbumEntity> = mockk()
        val byYearAsc: PagingSource<Int, AlbumEntity> = mockk()
        val byYearDesc: PagingSource<Int, AlbumEntity> = mockk()
        every { albumDao.getAlbumsPageByTitleAsc() } returns byTitleAsc
        every { albumDao.getAlbumsPageByTitleDesc() } returns byTitleDesc
        every { albumDao.getAlbumsPageByYearAsc() } returns byYearAsc
        every { albumDao.getAlbumsPageByYearDesc() } returns byYearDesc

        assertSame(byTitleAsc, dataSource.getAlbumsPage(AlbumSortOrder.TITLE_ASC))
        assertSame(byTitleDesc, dataSource.getAlbumsPage(AlbumSortOrder.TITLE_DESC))
        assertSame(byYearAsc, dataSource.getAlbumsPage(AlbumSortOrder.YEAR_ASC))
        assertSame(byYearDesc, dataSource.getAlbumsPage(AlbumSortOrder.YEAR_DESC))
        assertSame(byTitleAsc, dataSource.getAlbumsPage())
    }
}
