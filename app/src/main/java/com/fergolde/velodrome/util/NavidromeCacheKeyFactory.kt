package com.fergolde.velodrome.util

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheKeyFactory

/**
 * Builds Media3 SimpleCache keys for streamed tracks.
 *
 * The key is scoped to the account AND the server. Without that scope, a second
 * account logging in on the same device would read the first account's cached
 * audio straight off disk, and two different servers issuing colliding track
 * IDs would overwrite each other's spans.
 */
@UnstableApi
class NavidromeCacheKeyFactory(
    private val accountScope: () -> String
) : CacheKeyFactory {
    override fun buildCacheKey(dataSpec: DataSpec): String {
        val uri = dataSpec.uri
        val trackId = uri.getQueryParameter("id")
        return if (!trackId.isNullOrBlank()) {
            trackCacheKey(accountScope(), trackId)
        } else {
            uri.buildUpon().clearQuery().build().toString()
        }
    }

    companion object {
        /**
         * Single source of truth for the audio cache key. [CacheManager] must
         * build its lookup keys through here too: it used to hardcode the same
         * string, so scoping one side without the other would make offline
         * detection silently wrong.
         */
        /**
         * Prefijo de las claves de audio de un [accountScope]: la parte del
         * formato que identifica la cuenta. [trackCacheKey] se construye
         * sobre él y la lectura de claves ([trackIdsFromCacheKeys]) filtra
         * por él, así que ambos lados no pueden desincronizarse.
         */
        fun trackScopePrefix(accountScope: String): String =
            "navidrome_${accountScope}_track_"

        fun trackCacheKey(accountScope: String, trackId: String): String =
            "${trackScopePrefix(accountScope)}$trackId"

        /**
         * Ids de track de [keys] que pertenecen a [accountScope] (punto 11):
         * la inversa pura de [trackCacheKey] para leer las claves que ya hay
         * en disco. Las claves de otro scope y las malformadas (sin el
         * prefijo del scope o con el id vacío) se ignoran. Función pura para
         * que el filtrado por cuenta sea testeable en JVM sin Media3.
         */
        fun trackIdsFromCacheKeys(keys: Collection<String>, accountScope: String): List<String> {
            val prefix = trackScopePrefix(accountScope)
            return keys.mapNotNull { key ->
                if (!key.startsWith(prefix)) {
                    null
                } else {
                    key.removePrefix(prefix).takeIf { it.isNotEmpty() }
                }
            }
        }

        /**
         * Claves de caché de varios tracks bajo un mismo [accountScope] (S4):
         * exactamente [trackCacheKey] aplicado a cada id, en el mismo orden.
         * Función pura para que la evicción sea testeable en JVM sin Media3.
         */
        fun trackCacheKeys(accountScope: String, trackIds: Collection<String>): List<String> =
            trackIds.map { trackCacheKey(accountScope, it) }
    }
}