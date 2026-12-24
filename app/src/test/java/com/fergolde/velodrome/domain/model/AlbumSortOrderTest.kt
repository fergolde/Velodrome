package com.fergolde.velodrome.domain.model

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Contrato del orden de álbumes de la biblioteca (S1, S2, S4) sobre el
 * comparador puro, para que coincida con las consultas DAO ordenadas y lo
 * pueda reusar la búsqueda en presentación (T2).
 */
class AlbumSortOrderTest {

    private fun album(id: String, title: String, year: Int?) = Album(
        id = id,
        artistId = "a1",
        artistName = "Artist",
        title = title,
        year = year,
        genre = null,
        coverUrl = null
    )

    private fun sortedIds(albums: List<Album>, order: AlbumSortOrder): List<String> =
        albums.sortedWith(albumComparator(order)).map { it.id }

    @Test
    fun `el enum expone exactamente los cuatro órdenes de S1`() {
        assertEquals(
            setOf(
                AlbumSortOrder.TITLE_ASC,
                AlbumSortOrder.TITLE_DESC,
                AlbumSortOrder.YEAR_ASC,
                AlbumSortOrder.YEAR_DESC
            ),
            AlbumSortOrder.entries.toSet()
        )
    }

    // --- Título ---

    @Test
    fun `título ascendente ordena sin distinguir mayúsculas`() {
        val albums = listOf(
            album("b", "beta", 1990),
            album("a", "Alpha", 2020),
            album("c", "gamma", 2000)
        )

        assertEquals(listOf("a", "b", "c"), sortedIds(albums, AlbumSortOrder.TITLE_ASC))
    }

    @Test
    fun `título descendente invierte el orden por título`() {
        val albums = listOf(
            album("b", "beta", 1990),
            album("a", "Alpha", 2020),
            album("c", "gamma", 2000)
        )

        assertEquals(listOf("c", "b", "a"), sortedIds(albums, AlbumSortOrder.TITLE_DESC))
    }

    @Test
    fun `empate de título sin distinguir mayúsculas se desempata por id en ambos sentidos`() {
        val albums = listOf(
            album("2", "Mismo", 2020),
            album("1", "mismo", 1990),
            album("3", "Otro", 2000)
        )

        assertEquals(listOf("1", "2", "3"), sortedIds(albums, AlbumSortOrder.TITLE_ASC))
        // En descendente el grupo "mismo" va tras "Otro" y conserva id ascendente.
        assertEquals(listOf("3", "1", "2"), sortedIds(albums, AlbumSortOrder.TITLE_DESC))
    }

    // --- Año ---

    @Test
    fun `año ascendente ordena de más viejo a más nuevo y deja los sin año últimos`() {
        val unknown = album("u", "Unknown", null)
        val old = album("old", "Old", 1990)
        val modern = album("mod", "Modern", 2020)

        assertEquals(
            listOf("old", "mod", "u"),
            sortedIds(listOf(modern, unknown, old), AlbumSortOrder.YEAR_ASC)
        )
    }

    @Test
    fun `año descendente ordena de más nuevo a más viejo y deja los sin año últimos`() {
        val unknown = album("u", "Unknown", null)
        val old = album("old", "Old", 1990)
        val modern = album("mod", "Modern", 2020)

        assertEquals(
            listOf("mod", "old", "u"),
            sortedIds(listOf(unknown, old, modern), AlbumSortOrder.YEAR_DESC)
        )
    }

    @Test
    fun `empate de año se desempata por título sin distinguir mayúsculas y luego por id`() {
        val albums = listOf(
            album("2", "beta", 2000),
            album("1", "Alpha", 2000),
            album("3", "alpha", 2000),
            album("4", "Zeta", 1999)
        )

        // 1999 primero; en 2000 manda el título (Alpha/alpha empatan y gana id) y luego beta.
        assertEquals(listOf("4", "1", "3", "2"), sortedIds(albums, AlbumSortOrder.YEAR_ASC))
        // En descendente el desempate por título sigue siendo ascendente.
        assertEquals(listOf("1", "3", "2", "4"), sortedIds(albums, AlbumSortOrder.YEAR_DESC))
    }

    @Test
    fun `los sin año empatan entre sí por título y luego por id en ambos sentidos`() {
        val albums = listOf(
            album("2", "beta", null),
            album("1", "Alpha", null),
            album("3", "Gamma", 2000)
        )

        assertEquals(listOf("3", "1", "2"), sortedIds(albums, AlbumSortOrder.YEAR_ASC))
        assertEquals(listOf("3", "1", "2"), sortedIds(albums, AlbumSortOrder.YEAR_DESC))
    }
}
