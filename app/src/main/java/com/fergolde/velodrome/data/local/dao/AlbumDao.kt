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

    /**
     * Páginas ordenadas de la biblioteca (S1, S4). Una consulta explícita por
     * orden: nada de interpolar la columna de ordenación en el SQL, solo
     * parámetros bound. Los empates se desempatan por título sin distinguir
     * mayúsculas y luego por id, y en el orden por año los álbumes sin año
     * van últimos en ambos sentidos (`year IS NULL` primero).
     */
    @Query(
        "SELECT * FROM albums ORDER BY title COLLATE NOCASE ASC, id ASC " +
            "LIMIT :limit OFFSET :offset"
    )
    suspend fun getAlbumsPageByTitleAsc(offset: Int, limit: Int): List<AlbumEntity>

    @Query(
        "SELECT * FROM albums ORDER BY title COLLATE NOCASE DESC, id ASC " +
            "LIMIT :limit OFFSET :offset"
    )
    suspend fun getAlbumsPageByTitleDesc(offset: Int, limit: Int): List<AlbumEntity>

    @Query(
        "SELECT * FROM albums ORDER BY year IS NULL ASC, year ASC, " +
            "title COLLATE NOCASE ASC, id ASC LIMIT :limit OFFSET :offset"
    )
    suspend fun getAlbumsPageByYearAsc(offset: Int, limit: Int): List<AlbumEntity>

    @Query(
        "SELECT * FROM albums ORDER BY year IS NULL ASC, year DESC, " +
            "title COLLATE NOCASE ASC, id ASC LIMIT :limit OFFSET :offset"
    )
    suspend fun getAlbumsPageByYearDesc(offset: Int, limit: Int): List<AlbumEntity>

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

    /** Ids de todos los álbumes locales, para diffs de reconciliación (S1). */
    @Query("SELECT id FROM albums")
    suspend fun getAllAlbumIds(): List<String>

    /**
     * Borra álbumes por ids con parámetros bound (S5): Room expande la lista
     * `IN (:ids)` sin interpolar nada en el SQL. El llamante trocea la lista.
     */
    @Query("DELETE FROM albums WHERE id IN (:ids)")
    suspend fun deleteAlbumsByIds(ids: List<String>)

    @Query("DELETE FROM albums")
    suspend fun deleteAll()
}