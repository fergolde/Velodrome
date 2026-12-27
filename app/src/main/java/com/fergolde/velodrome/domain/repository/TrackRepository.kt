package com.fergolde.velodrome.domain.repository

import com.fergolde.velodrome.domain.model.Track
import kotlinx.coroutines.flow.Flow

/**
 * Tema local con el género de su álbum ya resuelto (nulo cuando el tema no
 * tiene álbum en local o el álbum no está etiquetado). Es el dato que
 * devuelve el muestreo acotado de la radio inteligente: presentación no
 * necesita saber de entidades ni de joins.
 */
data class TrackWithGenre(val track: Track, val genre: String?)

/**
 * Repository interface for track/song operations.
 */
interface TrackRepository {
    fun observeTracksByAlbum(albumId: String): Flow<List<Track>>
    suspend fun syncTracksForAlbum(albumId: String): Result<Unit>
    suspend fun getRandomSongs(size: Int = 50, genre: String? = null, fromYear: Int? = null, toYear: Int? = null): Result<List<Track>>
    suspend fun searchRemoteTracks(query: String): Result<List<Track>>
    /** Full local library snapshot for smart-radio pool building. */
    suspend fun getAllLocalTracks(): List<Track>

    suspend fun getOfflineTracks(): List<Track>
    suspend fun getTopGlobalTracks(size: Int = 100): Result<List<Track>>
    suspend fun getTracksForAlbumIds(albumIds: List<String>): List<Track>

    /** Cached size of a track in bytes, or 0 when unknown. */
    suspend fun getTrackSizeBytes(trackId: String): Long

    /** Album genre for a track, used to pick an equalizer preset. */
    suspend fun getGenreForTrack(trackId: String): String?

    /** Tema local por id, o nulo si no está en Room (semilla de radio sin sincronizar). */
    suspend fun getLocalTrackById(trackId: String): Track?

    /** Muestra acotada del núcleo de la radio por canción: mismo género o mismo artista que la semilla. */
    suspend fun sampleSongCore(seedTrackId: String, artistName: String, genre: String?, limit: Int): List<TrackWithGenre>

    /** Muestra acotada de exploración de la radio por canción: fuera semilla, artista y género de la semilla. */
    suspend fun sampleSongExplore(seedTrackId: String, artistName: String, genre: String?, limit: Int): List<TrackWithGenre>

    /** Muestra acotada del núcleo de la radio por artista. */
    suspend fun sampleArtistCore(artistName: String, limit: Int): List<TrackWithGenre>

    /** Muestra acotada de exploración de la radio por artista. */
    suspend fun sampleArtistExplore(artistName: String, limit: Int): List<TrackWithGenre>
}