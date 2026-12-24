package com.fergolde.velodrome.util

import android.content.Context
import android.content.SharedPreferences
import androidx.media3.datasource.cache.SimpleCache
import com.fergolde.velodrome.domain.repository.SettingsRepository
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Evicción en [CacheManager] (S4): las claves se construyen con el scope de
 * la cuenta activa vía [NavidromeCacheKeyFactory], nunca con otra cuenta ni
 * con una cadena escrita a mano.
 */
class CacheManagerEvictionTest {

    private val simpleCache: SimpleCache = mockk(relaxed = true)
    private val credentialsManager: CredentialsManager = mockk {
        every { getAccountScope() } returns "acct-scope-1"
    }
    private val settingsRepository: SettingsRepository = mockk {
        every { musicCacheSizeGb } returns flowOf(2)
    }
    private val cacheManager = CacheManager(
        context = mockk<Context>(relaxed = true),
        simpleCache = simpleCache,
        musicCacheEvictor = mockk(relaxed = true),
        credentialsManager = credentialsManager,
        settingsRepository = settingsRepository,
        appScope = CoroutineScope(Dispatchers.Unconfined),
        cachePrefs = mockk<SharedPreferences>(relaxed = true)
    )

    @Test
    fun `evictar usa las claves account-scoped de la factoría`() = runTest {
        cacheManager.evictCachedAudioForTracks(listOf("t2", "t3"))

        val expected = NavidromeCacheKeyFactory.trackCacheKeys("acct-scope-1", listOf("t2", "t3"))
        assertEquals(
            listOf(
                NavidromeCacheKeyFactory.trackCacheKey("acct-scope-1", "t2"),
                NavidromeCacheKeyFactory.trackCacheKey("acct-scope-1", "t3")
            ),
            expected
        )
        expected.forEach { key ->
            assertTrue(key.startsWith("navidrome_acct-scope-1_track_"))
            verify(exactly = 1) { simpleCache.removeResource(key) }
        }
        // Nunca la clave de otra cuenta para el mismo track.
        verify(exactly = 0) {
            simpleCache.removeResource(NavidromeCacheKeyFactory.trackCacheKey("otra-cuenta", "t2"))
        }
    }

    @Test
    fun `evictar una lista vacía no toca la caché`() = runTest {
        cacheManager.evictCachedAudioForTracks(emptyList())

        verify(exactly = 0) { simpleCache.removeResource(any()) }
    }

    @Test
    fun `las claves a evictar son exactamente las de los ids pedidos`() {
        val keys = NavidromeCacheKeyFactory.trackCacheKeys("scope", listOf("a", "b"))

        assertEquals(
            listOf(
                NavidromeCacheKeyFactory.trackCacheKey("scope", "a"),
                NavidromeCacheKeyFactory.trackCacheKey("scope", "b")
            ),
            keys
        )
        assertEquals(emptyList<String>(), NavidromeCacheKeyFactory.trackCacheKeys("scope", emptyList()))
    }
}
