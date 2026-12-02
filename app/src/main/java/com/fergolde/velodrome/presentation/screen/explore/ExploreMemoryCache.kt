package com.fergolde.velodrome.presentation.screen.explore

import com.fergolde.velodrome.domain.model.Album
import javax.inject.Inject
import javax.inject.Singleton

/** Ventana en la que la vuelta a Explore reutiliza lo ya visto sin red. */
const val EXPLORE_MEMORY_TTL_MS = 60_000L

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

/**
 * Retiene lo último visto en Explore durante la sesión.
 *
 * Evita recargar red al volver al tab: el ViewModel se recrea con la
 * navegación, pero este singleton sobrevive y pinta al instante.
 */
@Singleton
class ExploreMemoryCache @Inject constructor() {
    @Volatile var randomAlbums: List<Album> = emptyList()
        private set

    @Volatile var genres: List<String> = emptyList()
        private set

    @Volatile var fetchedAtMs: Long = 0L
        private set

    fun snapshot(): Triple<List<Album>, List<String>, Long> =
        Triple(randomAlbums, genres, fetchedAtMs)

    fun storeAlbums(albums: List<Album>, nowMs: Long = System.currentTimeMillis()) {
        randomAlbums = albums
        fetchedAtMs = nowMs
    }

    fun storeGenres(genres: List<String>, nowMs: Long = System.currentTimeMillis()) {
        this.genres = genres
        fetchedAtMs = nowMs
    }
}
