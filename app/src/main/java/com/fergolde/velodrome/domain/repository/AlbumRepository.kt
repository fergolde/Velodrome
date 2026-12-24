package com.fergolde.velodrome.domain.repository

import androidx.paging.PagingSource
import com.fergolde.velodrome.domain.model.Album
import com.fergolde.velodrome.domain.model.AlbumSortOrder
import kotlinx.coroutines.flow.Flow

/**
 * Repository interface for album operations.
 */
interface AlbumRepository {
    /**
     * Paging source for efficient loading of albums.
     *
     * [order] queda capturado en la instancia devuelta: un Pager nuevo con
     * otro orden crea un PagingSource nuevo. Por defecto es título
     * ascendente, el comportamiento actual (S2).
     */
    fun getAlbumsPaged(order: AlbumSortOrder = AlbumSortOrder.TITLE_ASC): PagingSource<Int, Album>

    /** Emits when the local albums table changes so paging can refresh. */
    fun observeAlbumsChanged(): Flow<Unit>

    suspend fun getAlbum(albumId: String): Result<Album>
    suspend fun getLatestAlbums(size: Int = 20): Result<List<Album>>
    suspend fun getTopAlbums(size: Int = 20): Result<List<Album>>
    suspend fun getRecentlyPlayedAlbums(size: Int = 20): Result<List<Album>>
    suspend fun getRandomAlbums(size: Int = 20): Result<List<Album>>

    /**
     * Muestra aleatoria de la BD local para pintar Explore al instante.
     * Nunca hace red; el frescor remoto lo da el pull-to-refresh.
     */
    suspend fun getRandomLocalAlbums(size: Int): List<Album>
    suspend fun getGenres(): Result<List<String>>

    /**
     * Fuerza la red para géneros y actualiza la caché (pull-to-refresh).
     */
    suspend fun refreshGenres(): Result<List<String>>

    /**
     * Busca albums en la base de datos local por título o nombre de artista.
     * Uso: búsqueda reactiva con flatMapLatest en el ViewModel.
     */
    suspend fun searchLocal(query: String): List<Album>

    /**
     * Sincroniza albums desde el servidor y los guarda en la base de datos local.
     * El repositorio decide si usar caché o red.
     *
     * Sync with pagination support for resume capability.
     */
    suspend fun syncAlbumsFromServer(
        startOffset: Int = 0,
        onPageProcessed: suspend (newOffset: Int) -> Unit
    ): Result<Int>

    /**
     * Check if server has changed since given timestamp.
     * Uses ifModifiedSince param in getIndexes API.
     */
    suspend fun hasServerChangedSince(timestamp: Long): Boolean

    /**
     * Cheap emptiness probe: COUNT(*) instead of materializing the table.
     */
    suspend fun albumCount(): Int

    /**
     * Local library albums snapshot (offline) for pool building.
     */
    suspend fun getLocalAlbums(): List<Album>

    /**
     * Get the minimum year from albums in the database.
     */
    suspend fun getMinYear(): Int
}