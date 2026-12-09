package com.fergolde.velodrome.presentation

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deduplicación del error de paginación sin cambio de UI.
 *
 * `AlbumsScreen` y `ArtistsScreen` dibujaban cada una su propia copia privada
 * de `PagingErrorMessage`, idéntica a `VeloErrorWithRetry` de
 * `GlobalScaffold.kt` salvo el padding (20dp local frente a 24dp compartido).
 * Ambas pasan a usar el compartido: mismo texto, mismo botón de reintentar y
 * el retry sigue apuntando a los datos paginados de cada pantalla.
 *
 * No hay Robolectric en el módulo, así que no se puede componer la pantalla y
 * contar los nodos: el cableado se verifica sobre el fuente, con el mismo
 * enfoque que `A11yPolishTest` y `PlayerScreenDeprecatedApiTest`.
 */
class PagingErrorDedupTest {

    private val sourceRoot: File = listOf(File("src/main/java"), File("app/src/main/java"))
        .firstOrNull(File::isDirectory)
        ?: error("fuentes de main no encontradas (cwd=${File(".").absolutePath})")

    private fun source(relativePath: String): String =
        File(sourceRoot, relativePath).readText()

    private val albums by lazy {
        source("com/fergolde/velodrome/presentation/screen/albums/AlbumsScreen.kt")
    }
    private val artists by lazy {
        source("com/fergolde/velodrome/presentation/screen/artists/ArtistsScreen.kt")
    }
    private val globalScaffold by lazy {
        source("com/fergolde/velodrome/presentation/components/GlobalScaffold.kt")
    }

    // ─── Sin copias locales ─────────────────────────────────────────────────

    @Test
    fun `albums no declara su propia copia de PagingErrorMessage`() {
        assertFalse(
            "AlbumsScreen debe usar VeloErrorWithRetry, no una copia local",
            "fun PagingErrorMessage(" in albums,
        )
        assertFalse(
            "No debe quedar ninguna llamada al paging error privado en AlbumsScreen",
            "PagingErrorMessage(" in albums,
        )
    }

    @Test
    fun `artists no declara su propia copia de PagingErrorMessage`() {
        assertFalse(
            "ArtistsScreen debe usar VeloErrorWithRetry, no una copia local",
            "fun PagingErrorMessage(" in artists,
        )
        assertFalse(
            "No debe quedar ninguna llamada al paging error privado en ArtistsScreen",
            "PagingErrorMessage(" in artists,
        )
    }

    // ─── Uso del compartido, en refresh y en append ─────────────────────────

    @Test
    fun `ambas pantallas usan el VeloErrorWithRetry compartido en refresh y en append`() {
        listOf("AlbumsScreen" to albums, "ArtistsScreen" to artists).forEach { (name, src) ->
            assertTrue(
                "$name debe importar el error compartido",
                "import com.fergolde.velodrome.presentation.components.VeloErrorWithRetry" in src,
            )
            assertEquals(
                "$name debe dibujar el error compartido en refresh y en append",
                2,
                Regex("""\bVeloErrorWithRetry\(""").findAll(src).count(),
            )
        }
    }

    @Test
    fun `cada pantalla conserva su retry sobre los datos paginados`() {
        assertEquals(
            "El refresh y el append de álbumes reintentan el PagingData de álbumes",
            2,
            Regex("""onRetry = \{ pagedAlbums\.retry\(\) \}""").findAll(albums).count(),
        )
        assertEquals(
            "El refresh y el append de artistas reintentan el PagingData de artistas",
            2,
            Regex("""onRetry = \{ pagedArtists\.retry\(\) \}""").findAll(artists).count(),
        )
    }

    // ─── El compartido conserva el botón y el padding unificado ─────────────

    @Test
    fun `el error compartido conserva el boton reintentar y unifica el padding en 24 dp`() {
        val shared = globalScaffold
            .substringAfter("fun VeloErrorWithRetry(")
            .substringBefore("@Composable")
        assertTrue(
            "El compartido debe conservar el botón que llama a onRetry",
            "onClick = onRetry" in shared,
        )
        assertTrue(
            "El texto del botón sigue siendo el recurso retry",
            "stringResource(R.string.retry)" in shared,
        )
        assertTrue(
            "Las dos pantallas heredan el padding de 24 dp del compartido",
            "padding(24.dp)" in shared,
        )
    }
}
