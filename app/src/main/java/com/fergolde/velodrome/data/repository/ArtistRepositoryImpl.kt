package com.fergolde.velodrome.data.repository

import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.fergolde.velodrome.data.local.datasource.LocalMusicDataSource
import com.fergolde.velodrome.data.local.mapper.toDomain
import com.fergolde.velodrome.data.local.mapper.toEntity
import com.fergolde.velodrome.data.remote.NavidromeApi
import com.fergolde.velodrome.data.remote.requireOk
import com.fergolde.velodrome.data.remote.runCatchingWithCancellation
import com.fergolde.velodrome.data.remote.dto.AlbumDto
import com.fergolde.velodrome.data.remote.dto.ArtistDetailDto
import com.fergolde.velodrome.domain.model.Album
import com.fergolde.velodrome.domain.model.Artist
import com.fergolde.velodrome.domain.model.ArtistWithAlbums
import com.fergolde.velodrome.domain.repository.ArtistRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ArtistRepositoryImpl @Inject constructor(
    private val api: NavidromeApi,
    private val localMusicDataSource: LocalMusicDataSource
) : ArtistRepository {

    override fun observeAllArtists(): Flow<List<Artist>> {
        return localMusicDataSource.observeAllArtists().map { entities ->
            entities.map { it.toDomain() }
        }
    }

    override suspend fun getRandomLocalArtists(size: Int): List<Artist> {
        return localMusicDataSource.getRandomArtists(size.coerceAtLeast(1)).map { it.toDomain() }
    }

    override fun getArtistsPaged(): PagingSource<Int, Artist> {
        return ArtistPagingSource(localMusicDataSource)
    }

    override fun observeArtistsChanged(): Flow<Unit> =
        localMusicDataSource.observeArtistCount().map { }

    private suspend fun getArtists(offset: Int, size: Int): Result<List<Artist>> {
        return runCatchingWithCancellation {
            val response = api.getArtists(size, offset)
            response.requireOk()

            val indexes = response.response.artists?.indexes
            val flatArtists = response.response.artists?.artistList

            val artistsList = when {
                indexes != null -> indexes.flatMap { it.artists }
                flatArtists != null -> flatArtists
                else -> emptyList()
            }


            artistsList.map { artistDto ->
                Artist(
                    id = artistDto.id,
                    name = decodeHtmlEntities(artistDto.name),
                    albumCount = artistDto.albumCount ?: 0,
                    coverUrl = artistDto.coverArt
                )
            }
        }
    }

    override suspend fun getArtist(artistId: String): Result<ArtistWithAlbums> {
        return runCatchingWithCancellation {
            val response = api.getArtist(artistId)
            response.requireOk()
            val artistDto = response.response.artist

            val dto = artistDto ?: ArtistDetailDto(id = artistId, name = "Unknown")
            val albums = dto.albums?.map { mapAlbumDto(it) } ?: emptyList()

            val artist = Artist(
                id = dto.id,
                name = dto.name,
                albumCount = dto.albumCount ?: 0,
                coverUrl = dto.coverArt
            )

            ArtistWithAlbums(artist = artist, albums = albums)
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
            coverUrl = dto.coverArt
        )
    }

    private fun decodeHtmlEntities(text: String): String {
        return text
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
    }

    override suspend fun syncArtistsFromServer(): Result<Int> {
        return syncArtistsFromServer(startOffset = 0) { }
    }

    override suspend fun syncArtistsFromServer(
        startOffset: Int,
        onPageProcessed: suspend (newOffset: Int) -> Unit
    ): Result<Int> {
        return runCatchingWithCancellation {
            var offset = startOffset
            val pageSize = 500
            var totalSynced = 0

            while (true) {
                val result = getArtists(offset = offset, size = pageSize)
                val artists = result.getOrNull()
                    ?: throw result.exceptionOrNull() ?: Exception("Failed to fetch artists")

                if (artists.isEmpty() || artists.size < pageSize) {
                    // Guardar los últimos resultados si hay alguno
                    if (artists.isNotEmpty()) {
                        val entities = artists.map { it.toEntity() }
                        localMusicDataSource.insertArtists(entities)
                        totalSynced += artists.size
                        onPageProcessed(offset + artists.size)
                    }
                    break
                }

                val entities = artists.map { it.toEntity() }
                localMusicDataSource.insertArtists(entities)
                totalSynced += artists.size

                // Notify offset for resume capability
                onPageProcessed(offset + artists.size)

                offset += pageSize
            }
            totalSynced
        }
    }

    override suspend fun searchLocal(query: String): List<Artist> {
        return localMusicDataSource.searchArtists(query).map { it.toDomain() }
    }

}

class ArtistPagingSource(
    private val localDataSource: LocalMusicDataSource
) : PagingSource<Int, Artist>() {

    override fun getRefreshKey(state: PagingState<Int, Artist>): Int? {
        return state.anchorPosition?.let { anchorPosition ->
            val closest = state.closestPageToPosition(anchorPosition)
            closest?.prevKey?.let { it + closest.data.size }
                ?: closest?.nextKey?.let { (it - closest.data.size).coerceAtLeast(0) }
        }
    }

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, Artist> {
        return try {
            val pageSize = params.loadSize
            val offset = params.key ?: 0

            val artists = localDataSource.getArtistsPage(offset = offset, limit = pageSize)

            LoadResult.Page(
                data = artists.map { it.toDomain() },
                prevKey = if (offset == 0) null else (offset - pageSize).coerceAtLeast(0),
                nextKey = if (artists.isEmpty() || artists.size < pageSize) null else offset + artists.size
            )
        } catch (e: Exception) {
            LoadResult.Error(e)
        }
    }
}