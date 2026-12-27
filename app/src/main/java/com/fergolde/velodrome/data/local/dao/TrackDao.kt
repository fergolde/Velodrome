package com.fergolde.velodrome.data.local.dao

import androidx.room.Dao
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.Query
import com.fergolde.velodrome.data.local.entity.TrackEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TrackDao {
    @Query("SELECT * FROM tracks ORDER BY title ASC")
    suspend fun getAllTracksOnce(): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE id = :id")
    suspend fun getTrackById(id: String): TrackEntity?

    /**
     * Tracks por ids con parámetros bound (punto 11): base de
     * `getOfflineTracks`, que parte de los ids cacheados en vez de cargar
     * toda la tabla. El llamante trocea la lista para no superar el límite
     * de parámetros de SQLite (S5); el orden del resultado no está garantizado.
     */
    @Query("SELECT * FROM tracks WHERE id IN (:ids)")
    suspend fun getTracksByIds(ids: List<String>): List<TrackEntity>

    @Query(
        "SELECT albums.genre FROM tracks " +
            "INNER JOIN albums ON tracks.albumId = albums.id " +
            "WHERE tracks.id = :trackId LIMIT 1"
    )
    suspend fun findGenreByTrackId(trackId: String): String?

    @Query("SELECT * FROM tracks WHERE albumId = :albumId ORDER BY trackNumber ASC")
    fun observeTracksByAlbum(albumId: String): Flow<List<TrackEntity>>

    /**
     * Sugerencias por prefijo sobre el título o el artista del track. Antes no
     * existía ninguna búsqueda de tracks sobre la biblioteca local. El prefijo
     * va como parámetro bound.
     */
    @Query(
        "SELECT * FROM tracks WHERE title LIKE :prefix || '%' OR artistName LIKE :prefix || '%' " +
            "ORDER BY title ASC LIMIT :limit"
    )
    suspend fun searchTracksByPrefix(prefix: String, limit: Int): List<TrackEntity>

    @Query("SELECT COUNT(*) FROM tracks")
    suspend fun getTrackCount(): Int

    @Query("SELECT * FROM tracks WHERE albumId IN (:albumIds) ORDER BY trackNumber ASC")
    suspend fun getTracksForAlbumIds(albumIds: List<String>): List<TrackEntity>

    @Upsert
    suspend fun insertTracks(tracks: List<TrackEntity>)

    /** Ids locales de los tracks de un álbum (S2): base del diff de reconciliación. */
    @Query("SELECT id FROM tracks WHERE albumId = :albumId")
    suspend fun getTrackIdsForAlbum(albumId: String): List<String>

    /**
     * Ids de los tracks de los álbumes dados (S4): se leen antes de podar
     * esos álbumes para evictar su audio cacheado. Parámetros bound; el
     * llamante trocea la lista para no superar el límite de SQLite (S5).
     */
    @Query("SELECT id FROM tracks WHERE albumId IN (:albumIds)")
    suspend fun getTrackIdsForAlbumIds(albumIds: List<String>): List<String>

    /**
     * Borra tracks por ids con parámetros bound (S5). El llamante trocea la
     * lista para no superar el límite de parámetros de SQLite.
     */
    @Query("DELETE FROM tracks WHERE id IN (:ids)")
    suspend fun deleteTracksByIds(ids: List<String>)

    /**
     * Reemplazo transaccional de los tracks de un álbum (S2): en una sola
     * transacción de Room borra los tracks obsoletos (ya troceados por el
     * llamante, S5) y upserta los actuales, o no hace nada. Solo debe
     * llamarse tras una respuesta exitosa y autoritativa del servidor (S6).
     */
    @Transaction
    suspend fun replaceTracksForAlbum(
        tracks: List<TrackEntity>,
        staleTrackIdChunks: List<List<String>>
    ) {
        staleTrackIdChunks.forEach { chunk ->
            if (chunk.isNotEmpty()) deleteTracksByIds(chunk)
        }
        if (tracks.isNotEmpty()) insertTracks(tracks)
    }

    /**
     * Borra los tracks de los álbumes dados con parámetros bound (S5). El
     * llamante trocea la lista para no superar el límite de parámetros.
     */
    @Query("DELETE FROM tracks WHERE albumId IN (:albumIds)")
    suspend fun deleteTracksByAlbumIds(albumIds: List<String>)

    @Query("DELETE FROM tracks")
    suspend fun deleteAll()
}