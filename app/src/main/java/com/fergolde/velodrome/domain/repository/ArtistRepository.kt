package com.fergolde.velodrome.domain.repository

import androidx.paging.PagingSource
import com.fergolde.velodrome.domain.model.Artist
import com.fergolde.velodrome.domain.model.ArtistWithAlbums
import kotlinx.coroutines.flow.Flow

/**
 * Repository interface for artist operations.
 */
interface ArtistRepository {
    /**
     * Muestra aleatoria de la BD local para pintar Explore al instante.
     * Un solo disparo: no colecta la tabla entera ni re-mezcla en cada sync.
     */
    suspend fun getRandomLocalArtists(size: Int): List<Artist>

    /**
     * Observa todos los artistas desde la base de datos local (offline-first).
     * Devuelve un Flow reactivo que emite actualizaciones.
     */
    fun observeAllArtists(): Flow<List<Artist>>

    /**
     * Paging source for efficient loading of artists.
     */
    fun getArtistsPaged(): PagingSource<Int, Artist>

    /** Emits when the local artists table changes so paging can refresh. */
    fun observeArtistsChanged(): Flow<Unit>

    suspend fun getArtist(artistId: String): Result<ArtistWithAlbums>

    /**
     * Sincroniza artists desde el servidor y los guarda en la base de datos local.
     * El repositorio decide si usar caché o red.
     */
    suspend fun syncArtistsFromServer(): Result<Int>

    /**
     * Sync with pagination support for resume capability.
     */
    suspend fun syncArtistsFromServer(
        startOffset: Int = 0,
        onPageProcessed: suspend (newOffset: Int) -> Unit
    ): Result<Int>

    /**
     * Busca artists en la base de datos local por nombre.
     * Uso: búsqueda reactiva con flatMapLatest en el ViewModel.
     */
    suspend fun searchLocal(query: String): List<Artist>
}