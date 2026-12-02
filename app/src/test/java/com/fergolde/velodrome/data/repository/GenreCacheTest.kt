package com.fergolde.velodrome.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenreCacheTest {

    @Test
    fun freshness_respectsTtl() {
        assertFalse(isGenresCacheFresh(0L, 1_000L))
        assertTrue(isGenresCacheFresh(1_000L, 1_000L + 1_000L))
        assertFalse(isGenresCacheFresh(1_000L, 1_000L + GENRES_CACHE_TTL_MS + 1))
        assertFalse(isGenresCacheFresh(2_000L, 1_000L))
    }

    @Test
    fun roundTrip_preservesGenres() {
        val genres = listOf("Rock", "Pop", "Hip-Hop")
        assertEquals(genres, decodeGenres(encodeGenres(genres)))
    }

    @Test
    fun decode_handlesEmptyAndBlank() {
        assertTrue(decodeGenres(null).isEmpty())
        assertTrue(decodeGenres("").isEmpty())
        assertTrue(decodeGenres("   ").isEmpty())
    }
}
