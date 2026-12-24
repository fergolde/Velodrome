package com.fergolde.velodrome.data.local.datasource

import com.fergolde.velodrome.data.local.dao.AlbumDao
import com.fergolde.velodrome.data.local.dao.ArtistDao
import com.fergolde.velodrome.data.local.dao.TrackDao
import com.fergolde.velodrome.data.local.entity.AlbumEntity
import com.fergolde.velodrome.data.local.entity.ArtistEntity
import com.fergolde.velodrome.domain.model.AlbumSortOrder
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LocalMusicDataSource @Inject constructor(
    private val artistDao: ArtistDao,
    private val albumDao: AlbumDao,
    private val trackDao: TrackDao
) {
    // Artists
    fun observeAllArtists(): Flow<List<ArtistEntity>> = artistDao.getAllArtists()

    suspend fun getArtistsPage(offset: Int, limit: Int): List<ArtistEntity> = artistDao.getArtistsPage(offset, limit)

    suspend fun searchArtists(query: String): List<ArtistEntity> = artistDao.searchArtists(query)

    suspend fun getRandomArtists(limit: Int): List<ArtistEntity> = artistDao.getRandomArtists(limit)

    fun observeArtistCount(): Flow<Int> = artistDao.observeArtistCount()

    suspend fun insertArtists(artists: List<ArtistEntity>) = artistDao.insertArtists(artists)

    // Albums
    fun observeAllAlbums(): Flow<List<AlbumEntity>> = albumDao.getAllAlbums()

    /**
     * Página de álbumes según [order]. El valor por defecto es
     * [AlbumSortOrder.TITLE_ASC], el comportamiento que ya tenía la lista (S2).
     */
    suspend fun getAlbumsPage(
        offset: Int,
        limit: Int,
        order: AlbumSortOrder = AlbumSortOrder.TITLE_ASC
    ): List<AlbumEntity> = when (order) {
        AlbumSortOrder.TITLE_ASC -> albumDao.getAlbumsPageByTitleAsc(offset, limit)
        AlbumSortOrder.TITLE_DESC -> albumDao.getAlbumsPageByTitleDesc(offset, limit)
        AlbumSortOrder.YEAR_ASC -> albumDao.getAlbumsPageByYearAsc(offset, limit)
        AlbumSortOrder.YEAR_DESC -> albumDao.getAlbumsPageByYearDesc(offset, limit)
    }

    suspend fun searchAlbums(query: String): List<AlbumEntity> = albumDao.searchAlbums(query)

    suspend fun getRandomAlbums(limit: Int): List<AlbumEntity> = albumDao.getRandomAlbums(limit)

    suspend fun getAlbumCount(): Int = albumDao.getAlbumCount()

    fun observeAlbumCount(): Flow<Int> = albumDao.observeAlbumCount()

    suspend fun getMinYear(): Int? = albumDao.getMinYear()

    suspend fun insertAlbums(albums: List<AlbumEntity>) = albumDao.insertAlbums(albums)

    /** Ids de todos los álbumes locales (S1): base del diff de reconciliación. */
    suspend fun getAllAlbumIds(): List<String> = albumDao.getAllAlbumIds()

    /** Borra álbumes por ids bound; el llamante trocea la lista (S5). */
    suspend fun deleteAlbumsByIds(ids: List<String>) = albumDao.deleteAlbumsByIds(ids)

    /** Ids de los tracks de los álbumes dados (S4); mismo troceo por el llamante (S5). */
    suspend fun getTrackIdsForAlbumIds(albumIds: List<String>): List<String> =
        trackDao.getTrackIdsForAlbumIds(albumIds)

    // Tracks huérfanos de los álbumes podados (S1). Mismo troceo por el llamante.
    suspend fun deleteTracksByAlbumIds(albumIds: List<String>) =
        trackDao.deleteTracksByAlbumIds(albumIds)

    /** Poda los artistas que ya no tienen álbumes locales (S1). */
    suspend fun deleteArtistsWithoutAlbums() = artistDao.deleteArtistsWithoutAlbums()

}