package com.fergolde.velodrome.data.local.dao

import androidx.room.Dao
import androidx.room.Upsert
import androidx.room.Query
import com.fergolde.velodrome.data.local.entity.AlbumEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AlbumDao {
    @Query("SELECT * FROM albums ORDER BY title ASC")
    fun getAllAlbums(): Flow<List<AlbumEntity>>

    @Query("SELECT * FROM albums ORDER BY title ASC LIMIT :limit OFFSET :offset")
    suspend fun getAlbumsPage(offset: Int, limit: Int): List<AlbumEntity>

    @Query("SELECT * FROM albums WHERE title LIKE '%' || :query || '%' OR artistName LIKE '%' || :query || '%' ORDER BY title ASC")
    suspend fun searchAlbums(query: String): List<AlbumEntity>

    /**
     * Sugerencias por prefijo sobre título o artista del álbum. El prefijo va
     * como parámetro bound.
     */
    @Query(
        "SELECT * FROM albums WHERE title LIKE :prefix || '%' OR artistName LIKE :prefix || '%' " +
            "ORDER BY title ASC LIMIT :limit"
    )
    suspend fun searchAlbumsByPrefix(prefix: String, limit: Int): List<AlbumEntity>

    /**
     * Muestra aleatoria local para Explore: instantánea y offline.
     * El límite va como parámetro bound, nunca interpolado.
     */
    @Query("SELECT * FROM albums ORDER BY RANDOM() LIMIT :limit")
    suspend fun getRandomAlbums(limit: Int): List<AlbumEntity>

    @Upsert
    suspend fun insertAlbums(albums: List<AlbumEntity>)

    @Query("SELECT COUNT(*) FROM albums")
    suspend fun getAlbumCount(): Int

    /** Emits whenever the albums table changes, used to invalidate paging. */
    @Query("SELECT COUNT(*) FROM albums")
    fun observeAlbumCount(): Flow<Int>

    @Query("SELECT MIN(year) FROM albums WHERE year IS NOT NULL AND year > 1950")
    suspend fun getMinYear(): Int?

    @Query("DELETE FROM albums")
    suspend fun deleteAll()
}