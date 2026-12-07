package com.fergolde.velodrome.presentation

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.fergolde.velodrome.domain.model.Album
import com.fergolde.velodrome.domain.model.Playlist
import com.fergolde.velodrome.presentation.components.progressFraction
import com.fergolde.velodrome.presentation.components.windowWidthSizeClassFor
import com.fergolde.velodrome.presentation.screen.explore.ExploreSection
import com.fergolde.velodrome.presentation.screen.explore.ExploreUiState
import com.fergolde.velodrome.presentation.screen.explore.exploreContentIsEmpty
import com.fergolde.velodrome.presentation.screen.explore.exploreSectionContentType
import com.fergolde.velodrome.presentation.screen.explore.exploreSectionKey
import com.fergolde.velodrome.presentation.screen.explore.yearSliderPosition
import com.fergolde.velodrome.presentation.screen.home.HomeSection
import com.fergolde.velodrome.presentation.screen.home.HomeUiState
import com.fergolde.velodrome.presentation.screen.home.VeloListItemTypes
import com.fergolde.velodrome.presentation.screen.home.homeContentIsEmpty
import com.fergolde.velodrome.presentation.screen.home.homeContentIsEmptyState
import com.fergolde.velodrome.presentation.screen.home.homeSectionContentType
import com.fergolde.velodrome.presentation.screen.home.homeSectionKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Estabilidad de las listas perezosas (keys y content types), estado derivado
 * del Home y los helpers puros que respaldan cada optimización.
 *
 * Todo lo que se prueba aquí es lógica JVM: la decisión vive en funciones puras
 * y la composición solo las conecta. El conteo de recomposiciones reales no es
 * observable en un test de JVM, pero sí lo es la clave de la optimización: que
 * el estado derivado calcule una sola vez por lectura y que las listas
 * heterogéneas declaren key y contentType estables y no nulos.
 */
class ComposeStabilityTest {

    private fun album(id: String) = Album(
        id = id,
        artistId = "ar-$id",
        artistName = "Artista",
        title = "Album $id",
        year = 1999,
        genre = "Rock",
        coverUrl = null,
    )

    private val homeWithContent = HomeUiState(
        isLoading = false,
        latestAlbums = listOf(album("a1")),
    )

    // ─── derivedStateOf: isContentEmpty del Home ────────────────────────────

    @Test
    fun `el home esta vacio solo cuando todas las secciones estan vacias`() {
        assertTrue(homeContentIsEmpty(HomeUiState(isLoading = false)))
    }

    @Test
    fun `cualquier seccion con contenido evita el estado vacio`() {
        val empty = HomeUiState(isLoading = false)
        val conContenido = listOf(
            empty.copy(latestAlbums = listOf(album("a1"))),
            empty.copy(randomAlbums = listOf(album("a1"))),
            empty.copy(topAlbums = listOf(album("a1"))),
            empty.copy(recentlyPlayedAlbums = listOf(album("a1"))),
            empty.copy(playlists = listOf(Playlist(id = "p1", name = "Favoritas"))),
        )

        conContenido.forEach { state ->
            assertFalse(
                "una sección con contenido no puede reportar el Home vacío",
                homeContentIsEmpty(state),
            )
        }
    }

    @Test
    fun `el estado derivado del home calcula una sola vez por lectura`() {
        val source = CountingState(HomeUiState(isLoading = false))
        val derived = homeContentIsEmptyState(source)

        // Tres lecturas seguidas: derivedStateOf debe reutilizar el resultado.
        // Si alguien cambia el derivado por un `val` calculado en composición,
        // el origen se lee tres veces y este assert falla.
        assertTrue(derived.value)
        assertTrue(derived.value)
        assertTrue(derived.value)

        assertEquals(1, source.reads)
    }

    @Test
    fun `el estado derivado del home sigue al contenido`() {
        val source = mutableStateOf(HomeUiState(isLoading = false))
        val derived = homeContentIsEmptyState(source)

        assertTrue(derived.value)

        source.value = homeWithContent.copy()

        assertFalse(derived.value)
    }

    // ─── Keys y content types del Home ──────────────────────────────────────

    @Test
    fun `cada seccion del home tiene key unica y no vacia`() {
        val keys = HomeSection.entries.map(::homeSectionKey)

        assertEquals("cada sección necesita su propia key", HomeSection.entries.size, keys.toSet().size)
        keys.forEach { key ->
            assertTrue("una key vacía rompe la reutilización de la lista", key.isNotBlank())
        }
    }

    @Test
    fun `cada seccion del home declara contentType no vacio`() {
        HomeSection.entries.forEach { section ->
            assertTrue(
                "la sección $section necesita contentType para reutilizar su composición",
                homeSectionContentType(section).isNotBlank(),
            )
        }
    }

    @Test
    fun `los carruseles de album del home comparten contentType`() {
        // Misma forma de item: Compose puede reutilizar la composición entre
        // los tres carruseles solo si comparten el content type.
        val tipoAlbumes = homeSectionContentType(HomeSection.NewArrivals)

        assertEquals(tipoAlbumes, homeSectionContentType(HomeSection.RecentlyPlayed))
        assertEquals(tipoAlbumes, homeSectionContentType(HomeSection.MostPlayed))
        assertNotEquals(tipoAlbumes, homeSectionContentType(HomeSection.Playlists))
    }

    // ─── Keys y content types de Explore ────────────────────────────────────

    @Test
    fun `cada seccion de explore tiene key unica y contentType no vacio`() {
        val keys = ExploreSection.entries.map(::exploreSectionKey)

        assertEquals(ExploreSection.entries.size, keys.toSet().size)
        keys.forEach { key ->
            assertTrue("una key vacía rompe la reutilización de la lista", key.isNotBlank())
        }
        ExploreSection.entries.forEach { section ->
            assertTrue(
                "la sección $section necesita contentType para reutilizar su composición",
                exploreSectionContentType(section).isNotBlank(),
            )
        }
    }

    @Test
    fun `el explore esta vacio solo cuando todas las secciones estan vacias`() {
        val vacio = ExploreUiState(isLoading = false)
        assertTrue(exploreContentIsEmpty(vacio))

        assertFalse(exploreContentIsEmpty(vacio.copy(randomArtists = listOf(artist()))))
        assertFalse(exploreContentIsEmpty(vacio.copy(randomAlbums = listOf(album("a1")))))
        assertFalse(exploreContentIsEmpty(vacio.copy(genres = listOf("Rock"))))
    }

    // ─── Content types de los items de listas heterogéneas ──────────────────

    @Test
    fun `los content types de item son unicos y no vacios`() {
        val types = listOf(
            VeloListItemTypes.Album,
            VeloListItemTypes.Playlist,
            VeloListItemTypes.Artist,
            VeloListItemTypes.Track,
            VeloListItemTypes.Placeholder,
            VeloListItemTypes.Feedback,
        )

        types.forEach { type ->
            assertTrue("un contentType vacío no reutiliza nada", type.isNotBlank())
        }
        assertEquals("dos tipos iguales mezclan composiciones distintas", types.size, types.toSet().size)
    }

    // ─── Clase de ancho de ventana recordada ────────────────────────────────

    @Test
    fun `la clase de ancho respeta los cortes de material`() {
        assertEquals(WindowWidthSizeClass.Compact, windowWidthSizeClassFor(DpSize(599.dp, 900.dp)))
        assertEquals(WindowWidthSizeClass.Medium, windowWidthSizeClassFor(DpSize(600.dp, 900.dp)))
        assertEquals(WindowWidthSizeClass.Medium, windowWidthSizeClassFor(DpSize(839.dp, 900.dp)))
        assertEquals(WindowWidthSizeClass.Expanded, windowWidthSizeClassFor(DpSize(840.dp, 900.dp)))
    }

    // ─── Filtro de años: claves completas del LaunchedEffect ────────────────

    @Test
    fun `sin años reales el slider no se mueve`() {
        assertNull(yearSliderPosition(minYear = 0, currentYear = 2025, selectedRange = null))
    }

    @Test
    fun `sin rango elegido el slider cubre todos los años disponibles`() {
        assertEquals(
            1960f..2025f,
            yearSliderPosition(minYear = 1960, currentYear = 2025, selectedRange = null),
        )
    }

    @Test
    fun `con rango elegido el slider lo refleja`() {
        assertEquals(
            1975f..1990f,
            yearSliderPosition(minYear = 1960, currentYear = 2025, selectedRange = 1975..1990),
        )
    }

    @Test
    fun `el rango elegido manda aunque cambie el año actual`() {
        // Las claves del efecto incluyen currentYear: al cargar los límites
        // reales el slider se resincroniza con el rango ya elegido.
        assertEquals(
            1975f..1990f,
            yearSliderPosition(minYear = 1960, currentYear = 2026, selectedRange = 1975..1990),
        )
    }

    // ─── Progreso del MiniPlayer ────────────────────────────────────────────

    @Test
    fun `sin duracion conocida el progreso es cero`() {
        assertEquals(0f, progressFraction(positionMs = 30_000, durationSec = 0), 0.0001f)
    }

    @Test
    fun `el progreso es la fraccion de la posicion sobre la duracion`() {
        assertEquals(0.25f, progressFraction(positionMs = 30_000, durationSec = 120), 0.0001f)
        assertEquals(0.5f, progressFraction(positionMs = 60_000, durationSec = 120), 0.0001f)
        assertEquals(0f, progressFraction(positionMs = 0, durationSec = 120), 0.0001f)
    }

    @Test
    fun `el progreso se acota entre 0 y 1`() {
        // Una posición que supera la duración no puede pedirle a fillMaxWidth
        // una fracción mayor que 1.
        assertEquals(1f, progressFraction(positionMs = 240_000, durationSec = 120), 0.0001f)
        // Una posición negativa tampoco puede producir una fracción negativa.
        assertEquals(0f, progressFraction(positionMs = -5_000, durationSec = 120), 0.0001f)
    }

    private fun artist() = com.fergolde.velodrome.domain.model.Artist(
        id = "ar1",
        name = "Artista",
        albumCount = 1,
        coverUrl = null,
    )

    /**
     * State de origen que cuenta cuántas veces se lee, para medir si el estado
     * derivado reutiliza el cálculo o vuelve a leer el origen en cada lectura.
     */
    private class CountingState<T>(initial: T) : State<T> {
        private val backing = mutableStateOf(initial)
        var reads = 0
            private set

        override val value: T
            get() {
                reads++
                return backing.value
            }
    }
}
