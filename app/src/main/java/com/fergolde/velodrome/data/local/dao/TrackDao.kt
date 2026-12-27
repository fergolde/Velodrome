package com.fergolde.velodrome.data.local.dao

import androidx.room.Dao
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.Query
import com.fergolde.velodrome.data.local.entity.TrackEntity
import com.fergolde.velodrome.data.local.entity.TrackWithGenreEntity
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

    /**
     * Muestra acotada del núcleo de la radio por canción (punto 12): mismo
     * género que la semilla o mismo artista, sin la propia semilla. LEFT
     * JOIN para no perder temas sin fila de álbum; el género viaja en la
     * misma consulta. Todos los parámetros van bound, incluido el límite.
     */
    @Query(
        "SELECT tracks.*, albums.genre AS genre " +
            "FROM tracks LEFT JOIN albums ON albums.id = tracks.albumId " +
            "WHERE tracks.id != :seedId " +
            "AND ((:genre IS NOT NULL AND albums.genre = :genre) OR tracks.artistName = :artistName) " +
            "ORDER BY RANDOM() LIMIT :limit"
    )
    suspend fun sampleSongCore(seedId: String, artistName: String, genre: String?, limit: Int): List<TrackWithGenreEntity>

    /**
     * Muestra acotada de exploración de la radio por canción (punto 12):
     * fuera la semilla, fuera el artista de la semilla y fuera su género.
     * `:genre IS NULL OR albums.genre IS NOT :genre` conserva las filas con
     * género NULL, que un `!= :genre` habría eliminado en silencio.
     */
    @Query(
        "SELECT tracks.*, albums.genre AS genre " +
            "FROM tracks LEFT JOIN albums ON albums.id = tracks.albumId " +
            "WHERE tracks.id != :seedId " +
            "AND tracks.artistName != :artistName " +
            "AND (:genre IS NULL OR albums.genre IS NOT :genre) " +
            "ORDER BY RANDOM() LIMIT :limit"
    )
    suspend fun sampleSongExplore(seedId: String, artistName: String, genre: String?, limit: Int): List<TrackWithGenreEntity>

    /** Muestra acotada del núcleo de la radio por artista (punto 12). */
    @Query(
        "SELECT tracks.*, albums.genre AS genre " +
            "FROM tracks LEFT JOIN albums ON albums.id = tracks.albumId " +
            "WHERE tracks.artistName = :artistName " +
            "ORDER BY RANDOM() LIMIT :limit"
    )
    suspend fun sampleArtistCore(artistName: String, limit: Int): List<TrackWithGenreEntity>

    /** Muestra acotada de exploración de la radio por artista (punto 12). */
    @Query(
        "SELECT tracks.*, albums.genre AS genre " +
            "FROM tracks LEFT JOIN albums ON albums.id = tracks.albumId " +
            "WHERE tracks.artistName != :artistName " +
            "ORDER BY RANDOM() LIMIT :limit"
    )
    suspend fun sampleArtistExplore(artistName: String, limit: Int): List<TrackWithGenreEntity>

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