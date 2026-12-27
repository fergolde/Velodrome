package com.fergolde.velodrome.data.repository

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.fergolde.velodrome.data.local.datasource.LocalMusicDataSource
import com.fergolde.velodrome.data.local.mapper.toDomain
import com.fergolde.velodrome.data.local.mapper.toEntity
import com.fergolde.velodrome.data.remote.NavidromeApi
import com.fergolde.velodrome.data.remote.requireOk
import com.fergolde.velodrome.data.remote.runCatchingWithCancellation
import com.fergolde.velodrome.data.remote.dto.AlbumDetailDto
import com.fergolde.velodrome.data.remote.dto.AlbumDto
import com.fergolde.velodrome.domain.model.Album
import com.fergolde.velodrome.domain.model.AlbumSortOrder
import com.fergolde.velodrome.domain.repository.AlbumRepository
import com.fergolde.velodrome.util.CacheManager
import com.fergolde.velodrome.util.evictCachedAudioBestEffort
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
@OptIn(UnstableApi::class)
class AlbumRepositoryImpl @Inject constructor(
    private val api: NavidromeApi,
    private val localMusicDataSource: LocalMusicDataSource,
    private val genreCache: GenreCache? = null,
    private val cacheManager: CacheManager? = null
) : AlbumRepository {

    // room-paging: la fuente de Room se invalida sola ante cualquier
    // escritura en la tabla (también un UPDATE), sin conteos ni debounce.
    // Cada lote de la sincronización puede recargar la lista en pantalla.
    override fun getAlbumsPaged(order: AlbumSortOrder): PagingSource<Int, Album> {
        return MappedPagingSource(localMusicDataSource.getAlbumsPage(order)) { it.toDomain() }
    }

    override suspend fun getAlbum(albumId: String): Result<Album> {
        return runCatchingWithCancellation {
            val response = api.getAlbum(albumId)
            response.requireOk()
            val albumDto = response.response.album
            val dto = albumDto ?: AlbumDetailDto(id = albumId)
            Album(
                id = dto.id,
                artistId = dto.artistId ?: "",
                artistName = dto.artist ?: "",
                title = dto.title ?: dto.name ?: "",
                year = dto.year,
                genre = dto.genre,
                coverUrl = dto.coverArt
            )
        }
    }

    private fun mapAlbumDto(dto: AlbumDto): Album {
        return Album(
            id = dto.id,
            artistId = dto.artistId ?: "",
            artistName = dto.artist ?: "",
            title = dto.title ?: dto.name ?: "",
            year = dto.year,
            genre = dto.genre,
            coverUrl = dto.coverArt,
            songCount = dto.songCount
        )
    }

    override suspend fun getLatestAlbums(size: Int): Result<List<Album>> {
        return runCatchingWithCancellation {
            val response = api.getAlbumList2(type = "newest", size = size)
            response.requireOk()
            val albums = response.response.albumList2?.albums ?: emptyList()
            albums.map { mapAlbumDto(it) }
        }
    }

    override suspend fun getTopAlbums(size: Int): Result<List<Album>> {
        return runCatchingWithCancellation {
            val response = api.getAlbumList2(type = "frequent", size = size)
            response.requireOk()
            val albums = response.response.albumList2?.albums ?: emptyList()
            albums.map { mapAlbumDto(it) }
        }
    }

    override suspend fun getRecentlyPlayedAlbums(size: Int): Result<List<Album>> {
        return runCatchingWithCancellation {
            val response = api.getAlbumList2(type = "recent", size = size)
            response.requireOk()
            val albums = response.response.albumList2?.albums ?: emptyList()
            albums.map { mapAlbumDto(it) }
        }
    }

    override suspend fun getRandomAlbums(size: Int): Result<List<Album>> {
        return runCatchingWithCancellation {
            val response = api.getAlbumList2(type = "random", size = size)
            response.requireOk()
            val albums = response.response.albumList2?.albums ?: emptyList()
            albums.map { mapAlbumDto(it) }
        }
    }

    override suspend fun getRandomLocalAlbums(size: Int): List<Album> {
        return localMusicDataSource.getRandomAlbums(size.coerceAtLeast(1)).map { it.toDomain() }
    }

    private suspend fun getAllAlbumsFromServer(offset: Int, size: Int): Result<List<Album>> {
        return runCatchingWithCancellation {
            val response = api.getAlbumList2(type = "alphabeticalByName", size = size, offset = offset)
            response.requireOk()
            val albums = response.response.albumList2?.albums ?: emptyList()
            albums.map { mapAlbumDto(it) }
        }
    }

    override suspend fun getGenres(): Result<List<String>> {
        genreCache?.readFresh()?.takeUnless { it.isEmpty() }?.let { return Result.success(it) }
        return fetchAndStoreGenres()
    }

    override suspend fun refreshGenres(): Result<List<String>> {
        return fetchAndStoreGenres()
    }

    /** Trae géneros de red y los deja guardados para la próxima visita. */
    private suspend fun fetchAndStoreGenres(): Result<List<String>> {
        return runCatchingWithCancellation {
            val response = api.getGenres()
            response.requireOk()
            val genres = response.response.genres?.genres ?: emptyList()
            genres.mapNotNull { it.value ?: it.name }
        }.onSuccess { genres ->
            try {
                genreCache?.save(genres)
            } catch (_: Exception) {
                // La caché es oportunista: si falla el guardado, igual se devuelve la red.
            }
        }
    }

    override suspend fun syncAlbumsFromServer(
        startOffset: Int,
        onPageProcessed: suspend (newOffset: Int) -> Unit
    ): Result<Int> {
        return runCatchingWithCancellation {
            var offset = startOffset
            val pageSize = 500
            var totalSynced = 0
            // Ids que el servidor devolvió en ESTA ejecución; la poda se decide contra este conjunto (S1, S6).
            val seenAlbumIds = mutableSetOf<String>()

            while (true) {
                val result = getAllAlbumsFromServer(offset = offset, size = pageSize)
                val albums = result.getOrNull()
                    ?: throw result.exceptionOrNull() ?: Exception("Failed to fetch albums")
                seenAlbumIds += albums.map { it.id }

                if (albums.isEmpty() || albums.size < pageSize) {
                    // Guardar los últimos resultados si hay alguno
                    if (albums.isNotEmpty()) {
                        val entities = albums.map { it.toEntity() }
                        localMusicDataSource.insertAlbums(entities)
                        totalSynced += albums.size
                        onPageProcessed(offset + albums.size)
                    }
                    break
                }

                val entities = albums.map { it.toEntity() }
                localMusicDataSource.insertAlbums(entities)
                totalSynced += albums.size

                // Notify offset for resume capability
                onPageProcessed(offset + albums.size)

                offset += pageSize
            }

            // La poda (S6) solo es segura tras un barrido completo y exitoso:
            //  - Si startOffset > 0 el sync es una reanudación (el worker guarda el offset por página);
            //    las páginas anteriores no se vieron en esta ejecución y sus ids parecerían huérfanos.
            //  - Si el servidor no devolvió ningún álbum, un listado vacío no puede leerse como
            //    «la biblioteca desapareció»: se conserva todo lo local.
            //  - Si una página falló, la excepción sale antes de llegar aquí y no se borra nada.
            // Una página vacía o corta a mitad de camino tampoco llega a podar de más: el bucle
            // solo termina tras procesar esa página, y los ids vistos en páginas previas ya están en el conjunto.
            if (startOffset == 0 && seenAlbumIds.isNotEmpty()) {
                pruneAlbumsMissingFromServer(seenAlbumIds)
            }
            totalSynced
        }
    }

    /**
     * Borra los álbumes locales que el servidor ya no devuelve (S1), junto con
     * sus tracks y los artistas que quedan sin álbumes. Los borrados van en
     * chunks de como máximo [ALBUM_PRUNE_CHUNK_SIZE] ids con parámetros bound
     * (S5), muy por debajo del límite de parámetros de SQLite, y nunca tocan
     * otras cuentas porque la biblioteca local es de la cuenta activa.
     *
     * Antes de borrar cada chunk se leen los ids de sus tracks (S4) para
     * evictar su audio cacheado justo después de borrar las filas; la
     * evicción es best-effort y nunca revierte ni tumba la poda.
     */
    private suspend fun pruneAlbumsMissingFromServer(seenAlbumIds: Set<String>) {
        val orphanIds = computeOrphanAlbumIds(
            localAlbumIds = localMusicDataSource.getAllAlbumIds(),
            seenAlbumIds = seenAlbumIds
        )
        if (orphanIds.isEmpty()) return
        orphanIds.chunked(ALBUM_PRUNE_CHUNK_SIZE).forEach { chunk ->
            // Ids de los tracks del chunk antes de borrarlos: base de la evicción (S4).
            val removedTrackIds = localMusicDataSource.getTrackIdsForAlbumIds(chunk)
            // Primero los tracks: no dejar hijos huérfanos si el borrado del álbum falla a medias.
            localMusicDataSource.deleteTracksByAlbumIds(chunk)
            localMusicDataSource.deleteAlbumsByIds(chunk)
            evictCachedAudioBestEffort(cacheManager, removedTrackIds)
        }
        localMusicDataSource.deleteArtistsWithoutAlbums()
    }

    override suspend fun hasServerChangedSince(timestamp: Long): Boolean {
        return runCatchingWithCancellation {
            val response = api.getIndexes(ifModifiedSince = timestamp)
            response.requireOk()
            val artistsDto = response.response.artists
            val hasChanges = artistsDto?.indexes?.isNotEmpty() == true
                || artistsDto?.artistList?.isNotEmpty() == true
            hasChanges
        }.getOrDefault(true) // Default to true on error to trigger full sync
    }

    override suspend fun searchLocal(query: String): List<Album> {
        return localMusicDataSource.searchAlbums(query).map { it.toDomain() }
    }

    override suspend fun getMinYear(): Int {
        val min = localMusicDataSource.getMinYear()
        return if (min != null && min > 0) min else 1950
    }

    override suspend fun getLocalAlbums(): List<Album> {
        return localMusicDataSource.observeAllAlbums().first().map { it.toDomain() }
    }

    override suspend fun albumCount(): Int {
        return localMusicDataSource.getAlbumCount()
    }
}

/** Tamaño máximo de chunk al podar álbumes: bound y muy por debajo del límite de parámetros de SQLite (S5). */
internal const val ALBUM_PRUNE_CHUNK_SIZE = 500

/**
 * Álbumes locales que no aparecieron en el barrido del servidor (S1): la
 * diferencia pura entre los ids locales y los vistos. Función pura para que
 * la regla sea testeable en JVM sin Room ni red.
 */
internal fun computeOrphanAlbumIds(
    localAlbumIds: List<String>,
    seenAlbumIds: Set<String>
): List<String> = localAlbumIds.filter { it !in seenAlbumIds }

/**
 * Envuelve la fuente de Room reenviando cada carga y mapeando sus filas a
 * dominio. Paging 3.5.3 no trae `PagingSource.map`, así que el mapeo vive
 * aquí: la invalidación de la fuente de Room (ante cualquier escritura en
 * la tabla) se reenvía a esta instancia, y las claves son offsets enteros
 * en ambos lados. La lógica de refresco solo depende de la posición de
 * anclaje, el tamaño de las páginas ya cargadas y sus claves.
 */
internal class MappedPagingSource<From : Any, To : Any>(
    private val source: PagingSource<Int, From>,
    private val mapper: (From) -> To
) : PagingSource<Int, To>() {

    init {
        source.registerInvalidatedCallback { invalidate() }
    }

    override val jumpingSupported: Boolean get() = source.jumpingSupported

    override val keyReuseSupported: Boolean get() = source.keyReuseSupported

    override fun getRefreshKey(state: PagingState<Int, To>): Int? {
        return state.anchorPosition?.let { anchorPosition ->
            val closest = state.closestPageToPosition(anchorPosition)
            closest?.prevKey?.let { it + closest.data.size }
                ?: closest?.nextKey?.let { (it - closest.data.size).coerceAtLeast(0) }
        }
    }

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, To> {
        return when (val result = source.load(params)) {
            is LoadResult.Page -> LoadResult.Page(
                data = result.data.map(mapper),
                prevKey = result.prevKey,
                nextKey = result.nextKey,
                itemsBefore = result.itemsBefore,
                itemsAfter = result.itemsAfter
            )
            is LoadResult.Error -> LoadResult.Error(result.throwable)
            is LoadResult.Invalid -> LoadResult.Invalid()
        }
    }
}

