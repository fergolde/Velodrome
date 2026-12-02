package com.fergolde.velodrome.data.local.datasource

import com.fergolde.velodrome.data.local.dao.AlbumDao
import com.fergolde.velodrome.data.local.dao.ArtistDao
import com.fergolde.velodrome.data.local.entity.AlbumEntity
import com.fergolde.velodrome.data.local.entity.ArtistEntity
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LocalMusicDataSource @Inject constructor(
    private val artistDao: ArtistDao,
    private val albumDao: AlbumDao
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

    suspend fun getAlbumsPage(offset: Int, limit: Int): List<AlbumEntity> = albumDao.getAlbumsPage(offset, limit)

    suspend fun searchAlbums(query: String): List<AlbumEntity> = albumDao.searchAlbums(query)

    suspend fun getRandomAlbums(limit: Int): List<AlbumEntity> = albumDao.getRandomAlbums(limit)

    suspend fun getAlbumCount(): Int = albumDao.getAlbumCount()

    fun observeAlbumCount(): Flow<Int> = albumDao.observeAlbumCount()

    suspend fun getMinYear(): Int? = albumDao.getMinYear()

    suspend fun insertAlbums(albums: List<AlbumEntity>) = albumDao.insertAlbums(albums)

}