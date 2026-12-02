package com.fergolde.velodrome.presentation.screen.explore

import com.fergolde.velodrome.domain.model.Album
import com.fergolde.velodrome.domain.model.Artist
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Ventana en la que la vuelta a Explore reutiliza lo ya visto sin tocar nada.
 *
 * 30 minutos: el set mostrado se mantiene estable por proceso y las portadas
 * pegan en la caché de Coil; la novedad la trae el pull-to-refresh.
 */
const val EXPLORE_MEMORY_TTL_MS = 30 * 60_000L

/**
 * Decide si la caché en memoria sigue vigente.
 *
 * Función pura para poder probarla en JVM sin Android.
 */
fun isExploreCacheFresh(fetchedAtMs: Long, nowMs: Long, ttlMs: Long = EXPLORE_MEMORY_TTL_MS): Boolean {
    if (fetchedAtMs <= 0L) return false
    if (nowMs < fetchedAtMs) return false
    return nowMs - fetchedAtMs < ttlMs
}

/** Foto de lo último visto en Explore durante la sesión. */
data class ExploreSnapshot(
    val albums: List<Album> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val genres: List<String> = emptyList(),
    val fetchedAtMs: Long = 0L
)

/**
 * Retiene lo último visto en Explore durante la sesión.
 *
 * Evita recargar red y re-sortear al volver al tab: el ViewModel se recrea con
 * la navegación, pero este singleton sobrevive y pinta al instante.
 */
@Singleton
class ExploreMemoryCache @Inject constructor() {
    @Volatile var randomAlbums: List<Album> = emptyList()
        private set

    @Volatile var randomArtists: List<Artist> = emptyList()
        private set

    @Volatile var genres: List<String> = emptyList()
        private set

    @Volatile var fetchedAtMs: Long = 0L
        private set

    fun snapshot(): ExploreSnapshot =
        ExploreSnapshot(randomAlbums, randomArtists, genres, fetchedAtMs)

    fun storeAlbums(albums: List<Album>, nowMs: Long = System.currentTimeMillis()) {
        randomAlbums = albums
        fetchedAtMs = nowMs
    }

    fun storeArtists(artists: List<Artist>, nowMs: Long = System.currentTimeMillis()) {
        randomArtists = artists
        fetchedAtMs = nowMs
    }

    fun storeGenres(genres: List<String>, nowMs: Long = System.currentTimeMillis()) {
        this.genres = genres
        fetchedAtMs = nowMs
    }
}
