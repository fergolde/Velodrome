package com.fergolde.velodrome.data.repository

import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.fergolde.velodrome.data.local.dao.AlbumDao
import com.fergolde.velodrome.data.local.dao.ArtistDao
import com.fergolde.velodrome.data.local.dao.TrackDao
import com.fergolde.velodrome.data.local.datasource.LocalMusicDataSource
import com.fergolde.velodrome.data.local.entity.AlbumEntity
import com.fergolde.velodrome.data.local.entity.ArtistEntity
import com.fergolde.velodrome.data.remote.NavidromeApi
import com.fergolde.velodrome.domain.model.AlbumSortOrder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** Fuente de paginación falsa: devuelve siempre las mismas filas en la primera carga. */
private class FakePagingSource<T : Any>(private val items: List<T>) : PagingSource<Int, T>() {
    override fun getRefreshKey(state: PagingState<Int, T>): Int? = null

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, T> =
        LoadResult.Page(data = items, prevKey = null, nextKey = null)
}

/**
 * Con room-paging, el orden de álbumes/artistas se decide en la consulta DAO
 * que devuelve el [PagingSource]. Estos casos fijan ese despacheo: cada
 * orden pide su fuente DAO y el repositorio mapea sus filas a dominio.
 * La invalidación automática de Room ante cualquier escritura (incluido un
 * UPDATE) no es comprobable en JVM sin Room: queda para la prueba en dispositivo.
 */
class PagedOrderMappingTest {

    private val albumDao: AlbumDao = mockk()
    private val artistDao: ArtistDao = mockk()
    private val dataSource = LocalMusicDataSource(artistDao, albumDao, mockk<TrackDao>())
    private val albumRepository = AlbumRepositoryImpl(mockk<NavidromeApi>(), dataSource)
    private val artistRepository = ArtistRepositoryImpl(mockk<NavidromeApi>(), dataSource)

    private fun albumEntity(id: String) = AlbumEntity(
        id = id,
        artistId = "art1",
        artistName = "Artist",
        title = "Album $id",
        year = 1999,
        genre = "Rock",
        coverUrl = "cover/$id"
    )

    private fun artistEntity(id: String) = ArtistEntity(
        id = id,
        name = "Artist $id",
        albumCount = 3,
        coverUrl = "cover/$id"
    )

    private suspend fun loadAlbums(source: PagingSource<Int, com.fergolde.velodrome.domain.model.Album>) =
        (source.load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 20, placeholdersEnabled = false)
        ) as PagingSource.LoadResult.Page).data

    private suspend fun loadArtists(source: PagingSource<Int, com.fergolde.velodrome.domain.model.Artist>) =
        (source.load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 20, placeholdersEnabled = false)
        ) as PagingSource.LoadResult.Page).data

    @Test
    fun `cada orden de álbumes devuelve la fuente de su consulta DAO`() {
        val byTitleAsc = FakePagingSource(listOf(albumEntity("title-asc")))
        val byTitleDesc = FakePagingSource(listOf(albumEntity("title-desc")))
        val byYearAsc = FakePagingSource(listOf(albumEntity("year-asc")))
        val byYearDesc = FakePagingSource(listOf(albumEntity("year-desc")))
        every { albumDao.getAlbumsPageByTitleAsc() } returns byTitleAsc
        every { albumDao.getAlbumsPageByTitleDesc() } returns byTitleDesc
        every { albumDao.getAlbumsPageByYearAsc() } returns byYearAsc
        every { albumDao.getAlbumsPageByYearDesc() } returns byYearDesc

        assertSame(byTitleAsc, dataSource.getAlbumsPage(AlbumSortOrder.TITLE_ASC))
        assertSame(byTitleDesc, dataSource.getAlbumsPage(AlbumSortOrder.TITLE_DESC))
        assertSame(byYearAsc, dataSource.getAlbumsPage(AlbumSortOrder.YEAR_ASC))
        assertSame(byYearDesc, dataSource.getAlbumsPage(AlbumSortOrder.YEAR_DESC))
        // El orden por defecto sigue siendo título ascendente (S2).
        assertSame(byTitleAsc, dataSource.getAlbumsPage())
    }

    @Test
    fun `getAlbumsPaged carga las filas de la consulta de su orden y las mapea a dominio`() = runTest {
        every { albumDao.getAlbumsPageByTitleAsc() } returns FakePagingSource(listOf(albumEntity("t")))
        every { albumDao.getAlbumsPageByTitleDesc() } returns FakePagingSource(listOf(albumEntity("td")))
        every { albumDao.getAlbumsPageByYearAsc() } returns FakePagingSource(listOf(albumEntity("ya")))
        every { albumDao.getAlbumsPageByYearDesc() } returns FakePagingSource(listOf(albumEntity("yd")))

        assertEquals(listOf("t"), loadAlbums(albumRepository.getAlbumsPaged(AlbumSortOrder.TITLE_ASC)).map { it.id })
        assertEquals(listOf("td"), loadAlbums(albumRepository.getAlbumsPaged(AlbumSortOrder.TITLE_DESC)).map { it.id })
        assertEquals(listOf("ya"), loadAlbums(albumRepository.getAlbumsPaged(AlbumSortOrder.YEAR_ASC)).map { it.id })
        assertEquals(listOf("yd"), loadAlbums(albumRepository.getAlbumsPaged(AlbumSortOrder.YEAR_DESC)).map { it.id })
        assertEquals(listOf("t"), loadAlbums(albumRepository.getAlbumsPaged()).map { it.id })

        val album = loadAlbums(albumRepository.getAlbumsPaged(AlbumSortOrder.YEAR_DESC)).single()
        assertEquals("Album yd", album.title)
        assertEquals(1999, album.year)
        assertEquals("Rock", album.genre)
        assertEquals("cover/yd", album.coverUrl)
        assertEquals("art1", album.artistId)
        assertEquals("Artist", album.artistName)
    }

    @Test
    fun `getArtistsPaged usa la fuente DAO de artistas y la mapea a dominio`() = runTest {
        val daoSource = FakePagingSource(listOf(artistEntity("a1")))
        every { artistDao.getArtistsPage() } returns daoSource

        assertSame(daoSource, dataSource.getArtistsPage())

        val artist = loadArtists(artistRepository.getArtistsPaged()).single()
        assertEquals("a1", artist.id)
        assertEquals("Artist a1", artist.name)
        assertEquals(3, artist.albumCount)
        assertEquals("cover/a1", artist.coverUrl)
    }
}
