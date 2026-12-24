package com.fergolde.velodrome.data.local.dao

import androidx.room.Dao
import androidx.room.Upsert
import androidx.room.Query
import com.fergolde.velodrome.data.local.entity.ArtistEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ArtistDao {
    @Query("SELECT * FROM artists ORDER BY name ASC")
    fun getAllArtists(): Flow<List<ArtistEntity>>

    @Query("SELECT * FROM artists ORDER BY name ASC LIMIT :limit OFFSET :offset")
    suspend fun getArtistsPage(offset: Int, limit: Int): List<ArtistEntity>

    @Query("SELECT * FROM artists WHERE name LIKE '%' || :query || '%' ORDER BY name ASC")
    suspend fun searchArtists(query: String): List<ArtistEntity>

    /**
     * Sugerencias por prefijo: `name` empieza por [prefix]. El prefijo va como
     * parámetro bound; el `%` se concatena en SQL, no en Kotlin.
     */
    @Query(
        "SELECT * FROM artists WHERE name LIKE :prefix || '%' " +
            "ORDER BY name ASC LIMIT :limit"
    )
    suspend fun searchArtistsByPrefix(prefix: String, limit: Int): List<ArtistEntity>

    /**
     * Muestra aleatoria para Explore: una sola vez, sin colectar la tabla
     * entera. El límite va como parámetro bound, nunca interpolado.
     */
    @Query("SELECT * FROM artists ORDER BY RANDOM() LIMIT :limit")
    suspend fun getRandomArtists(limit: Int): List<ArtistEntity>

    @Upsert
    suspend fun insertArtists(artists: List<ArtistEntity>)

    @Query("SELECT COUNT(*) FROM artists")
    suspend fun getArtistCount(): Int

    /** Emits whenever the artists table changes, used to invalidate paging. */
    @Query("SELECT COUNT(*) FROM artists")
    fun observeArtistCount(): Flow<Int>

    /**
     * Borra los artistas que ya no tienen ningún álbum local (S1). SQL
     * estático sin parámetros: no hay nada que interpolar.
     */
    @Query("DELETE FROM artists WHERE id NOT IN (SELECT DISTINCT artistId FROM albums)")
    suspend fun deleteArtistsWithoutAlbums()

    @Query("DELETE FROM artists")
    suspend fun deleteAll()
}