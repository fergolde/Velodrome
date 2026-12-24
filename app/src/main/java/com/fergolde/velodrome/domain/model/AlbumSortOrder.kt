package com.fergolde.velodrome.domain.model

/**
 * Orden configurable de la lista de álbumes de la biblioteca (S1).
 *
 * El orden por defecto es [TITLE_ASC], que es el comportamiento que ya tenía
 * la pantalla (S2).
 */
enum class AlbumSortOrder {
    TITLE_ASC,
    TITLE_DESC,
    YEAR_ASC,
    YEAR_DESC
}

/**
 * Comparador puro para [order], espejo de las consultas ordenadas del DAO:
 * esas consultas y este comparador deben dar el mismo orden (S4).
 *
 * - Título: comparación sin distinguir mayúsculas.
 * - Año: los álbumes sin año ([Album.year] `null`) van últimos en ambos
 *   sentidos.
 * - Empates: se desempatan por título sin distinguir mayúsculas (en sentido
 *   ascendente) y luego por [Album.id], para que la paginación sea
 *   determinista.
 *
 * Lo usa la capa de datos para ordenar páginas y lo puede reusar
 * presentación para ordenar resultados ya en memoria (p. ej. la búsqueda).
 */
fun albumComparator(order: AlbumSortOrder): Comparator<Album> = when (order) {
    AlbumSortOrder.TITLE_ASC -> Comparator { a, b ->
        compareTitles(a, b) ?: compareIds(a, b)
    }
    AlbumSortOrder.TITLE_DESC -> Comparator { a, b ->
        compareTitles(b, a) ?: compareIds(a, b)
    }
    AlbumSortOrder.YEAR_ASC -> Comparator { a, b ->
        compareYears(a, b, ascending = true) ?: compareTitles(a, b) ?: compareIds(a, b)
    }
    AlbumSortOrder.YEAR_DESC -> Comparator { a, b ->
        compareYears(a, b, ascending = false) ?: compareTitles(a, b) ?: compareIds(a, b)
    }
}

/** Compara los títulos sin distinguir mayúsculas; `null` si empatan. */
private fun compareTitles(a: Album, b: Album): Int? =
    a.title.compareTo(b.title, ignoreCase = true).takeIf { it != 0 }

/** Desempate final por id; nunca empata salvo que sea el mismo álbum. */
private fun compareIds(a: Album, b: Album): Int = a.id.compareTo(b.id)

/**
 * Compara los años dejando los `null` últimos en ambos sentidos; `null` si
 * empatan (mismo año o ambos sin año).
 */
private fun compareYears(a: Album, b: Album, ascending: Boolean): Int? {
    val yearA = a.year
    val yearB = b.year
    return when {
        yearA == null && yearB == null -> null
        yearA == null -> 1
        yearB == null -> -1
        yearA == yearB -> null
        ascending -> yearA.compareTo(yearB)
        else -> yearB.compareTo(yearA)
    }
}
