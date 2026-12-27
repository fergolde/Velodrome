package com.fergolde.velodrome.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Claves de caché de audio (punto 11): la factoría es la única fuente de
 * verdad del formato. El test fija el string exacto en disco para que un
 * refactor no cambie las claves ya escritas, y comprueba que al leer las
 * claves de vuelta solo cuentan las del scope de la cuenta activa.
 */
class NavidromeCacheKeyFactoryTest {

    @Test
    fun `el formato de la clave en disco no cambia`() {
        assertEquals(
            "navidrome_acct-1_track_track-1",
            NavidromeCacheKeyFactory.trackCacheKey("acct-1", "track-1")
        )
        assertEquals(
            "navidrome_acct-1_track_",
            NavidromeCacheKeyFactory.trackScopePrefix("acct-1")
        )
        assertEquals(
            listOf("navidrome_acct-1_track_t1", "navidrome_acct-1_track_t2"),
            NavidromeCacheKeyFactory.trackCacheKeys("acct-1", listOf("t1", "t2"))
        )
    }

    @Test
    fun `ida y vuelta trackCacheKey a trackIdsFromCacheKeys devuelve el id`() {
        val keys = listOf(
            NavidromeCacheKeyFactory.trackCacheKey("acct-1", "t1"),
            NavidromeCacheKeyFactory.trackCacheKey("acct-1", "t2")
        )

        val ids = NavidromeCacheKeyFactory.trackIdsFromCacheKeys(keys, "acct-1")

        // Sin garantizar orden: se compara como conjunto (punto 11).
        assertEquals(setOf("t1", "t2"), ids.toSet())
    }

    @Test
    fun `las claves de otro scope de cuenta se ignoran`() {
        val keys = listOf(
            NavidromeCacheKeyFactory.trackCacheKey("acct-1", "t1"),
            NavidromeCacheKeyFactory.trackCacheKey("acct-2", "t1"),
            NavidromeCacheKeyFactory.trackCacheKey("acct-2", "t2")
        )

        val ids = NavidromeCacheKeyFactory.trackIdsFromCacheKeys(keys, "acct-1")

        assertEquals(setOf("t1"), ids.toSet())
    }

    @Test
    fun `un scope prefijo de otro no se confunde`() {
        // "acct-1" es prefijo de "acct-10", pero el separador «_track_» evita
        // que una clave de acct-10 se lea como de acct-1.
        val keys = listOf(NavidromeCacheKeyFactory.trackCacheKey("acct-10", "t9"))

        val ids = NavidromeCacheKeyFactory.trackIdsFromCacheKeys(keys, "acct-1")

        assertTrue(ids.isEmpty())
    }

    @Test
    fun `las claves malformadas se ignoran`() {
        val keys = listOf(
            "",
            "t1",
            "navidrome_acct-1_song_t1",
            "acct-1_track_t1",
            "navidrome_acct-1_track_",
            "navidrome__track_t1",
            NavidromeCacheKeyFactory.trackCacheKey("acct-1", "t-ok")
        )

        val ids = NavidromeCacheKeyFactory.trackIdsFromCacheKeys(keys, "acct-1")

        assertEquals(setOf("t-ok"), ids.toSet())
    }

    @Test
    fun `sin claves del scope devuelve vacío`() {
        assertTrue(
            NavidromeCacheKeyFactory.trackIdsFromCacheKeys(emptyList(), "acct-1").isEmpty()
        )
        assertTrue(
            NavidromeCacheKeyFactory.trackIdsFromCacheKeys(listOf("otra-clave"), "acct-1").isEmpty()
        )
    }
}
