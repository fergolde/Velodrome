package com.fergolde.velodrome.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.fergolde.velodrome.util.CredentialsManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** Los géneros casi no cambian: una semana de TTL evita una red por visita. */
const val GENRES_CACHE_TTL_MS = 7L * 24 * 3_600_000L

/** Separador improbable en nombres de género para el join del DataStore. */
private const val GENRES_SEPARATOR = ''

/**
 * Decide si la caché de géneros sigue vigente.
 *
 * Función pura para poder probarla en JVM sin DataStore.
 */
fun isGenresCacheFresh(fetchedAtMs: Long, nowMs: Long, ttlMs: Long = GENRES_CACHE_TTL_MS): Boolean {
    if (fetchedAtMs <= 0L) return false
    if (nowMs < fetchedAtMs) return false
    return nowMs - fetchedAtMs < ttlMs
}

/** Serializa la lista para guardarla en una preferencia. */
fun encodeGenres(genres: List<String>): String =
    genres.filter { it.isNotBlank() }.joinToString(GENRES_SEPARATOR.toString())

/** Deserializa lo guardado; ante cualquier dato raro devuelve lista vacía. */
fun decodeGenres(raw: String?): List<String> {
    if (raw.isNullOrEmpty()) return emptyList()
    return raw.split(GENRES_SEPARATOR).map { it.trim() }.filter { it.isNotEmpty() }
}

/**
 * Caché de géneros por cuenta en DataStore, con TTL.
 *
 * Vive fuera del repositorio para poder probarla sin red ni Room.
 */
@Singleton
class GenreCache @Inject constructor(
    private val dataStore: DataStore<Preferences>,
    private val credentialsManager: CredentialsManager
) {
    private fun genresKey() =
        stringPreferencesKey("explore_genres_${credentialsManager.getAccountScope()}")

    private fun fetchedAtKey() =
        longPreferencesKey("explore_genres_at_${credentialsManager.getAccountScope()}")

    /** Lee lo guardado junto a su timestamp (0 si nunca se guardó). */
    suspend fun read(): Pair<List<String>, Long> {
        val prefs = dataStore.data.first()
        return decodeGenres(prefs[genresKey()]) to (prefs[fetchedAtKey()] ?: 0L)
    }

    /** Guarda la lista con el momento de escritura. */
    suspend fun save(genres: List<String>, nowMs: Long = System.currentTimeMillis()) {
        dataStore.edit { prefs ->
            prefs[genresKey()] = encodeGenres(genres)
            prefs[fetchedAtKey()] = nowMs
        }
    }

    /** Lo guardado solo si está fresco; vacío si expiró o nunca se guardó. */
    suspend fun readFresh(nowMs: Long = System.currentTimeMillis()): List<String> {
        val (genres, fetchedAt) = read()
        if (genres.isEmpty()) return emptyList()
        if (!isGenresCacheFresh(fetchedAt, nowMs)) return emptyList()
        return genres
    }

    /** Observa los géneros guardados (para depuración o UI optimista). */
    fun observeStored() = dataStore.data.map { prefs -> decodeGenres(prefs[genresKey()]) }
}
