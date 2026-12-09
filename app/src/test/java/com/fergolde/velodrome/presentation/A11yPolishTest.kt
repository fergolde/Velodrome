package com.fergolde.velodrome.presentation

import androidx.compose.ui.unit.dp
import com.fergolde.velodrome.presentation.components.MinTouchTargetSize
import com.fergolde.velodrome.presentation.components.touchTargetSize
import com.fergolde.velodrome.presentation.player.PlaybackToggleIconSize
import com.fergolde.velodrome.presentation.player.QueueChipVisualHeight
import com.fergolde.velodrome.presentation.screen.settings.directionalIconRotation
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pulido de accesibilidad sin cambio de diseño.
 *
 * No hay Robolectric en el módulo: un test JVM no puede medir ni leer la
 * semántica que Compose genera en tiempo de composición. Lo que sí es
 * observable es el cableado concreto de cada pantalla, que es justo donde se
 * pierde la accesibilidad al refactorizar (mismo enfoque que
 * `PlayerScreenDeprecatedApiTest`). Los casos que además tienen una decisión
 * pura (tamaños táctiles) se prueban sobre la función, no sobre el texto.
 */
class A11yPolishTest {

    private val sourceRoot: File = listOf(File("src/main/java"), File("app/src/main/java"))
        .firstOrNull(File::isDirectory)
        ?: error("fuentes de main no encontradas (cwd=${File(".").absolutePath})")

    private fun source(relativePath: String): String =
        File(sourceRoot, relativePath).readText()

    private val searchBar by lazy { source("com/fergolde/velodrome/presentation/components/VeloSearchBar.kt") }
    private val login by lazy { source("com/fergolde/velodrome/presentation/screen/login/LoginScreen.kt") }
    private val player by lazy { source("com/fergolde/velodrome/presentation/player/PlayerScreen.kt") }
    private val settings by lazy { source("com/fergolde/velodrome/presentation/screen/settings/SettingsScreen.kt") }
    private val albums by lazy { source("com/fergolde/velodrome/presentation/screen/albums/AlbumsScreen.kt") }
    private val artists by lazy { source("com/fergolde/velodrome/presentation/screen/artists/ArtistsScreen.kt") }

    // ─── VeloSearchBar: botón limpiar ───────────────────────────────────────

    @Test
    fun `el boton limpiar de la barra de busqueda reserva al menos 48 dp de area tactil`() {
        val iconButton = searchBar
            .substringAfter("onClick = onClearClick")
            .substringBefore("{")
        assertTrue(
            "El área táctil del botón limpiar debe pasar por touchTargetSize, era: $iconButton",
            "touchTargetSize(" in iconButton,
        )
        assertFalse(
            "El botón limpiar no puede fijar el área táctil a 24 dp, era: $iconButton",
            "size(24.dp)" in iconButton,
        )
    }

    // ─── Login: teclado, fuente 200% ────────────────────────────────────────

    @Test
    fun `el formulario de login se puede desplazar y respeta el teclado`() {
        assertTrue(
            "Login necesita verticalScroll para fuente 200% y teclado abierto",
            "verticalScroll(" in login,
        )
        assertTrue(
            "Login necesita imePadding para que el teclado no tape el botón",
            "imePadding()" in login,
        )
    }

    @Test
    fun `el formulario de login conserva el centrado vertical al hacerse desplazable`() {
        assertTrue(
            "El contenido debe reservar la altura visible (heightIn(min = viewportHeight)) para seguir centrado",
            Regex("""heightIn\(\s*min = viewportHeight\s*\)""").containsMatchIn(login),
        )
        assertTrue(
            "El centrado vertical de siempre no cambia",
            "verticalArrangement = Arrangement.Center" in login,
        )
    }

    // ─── Player: chip de cola y toggles ─────────────────────────────────────

    @Test
    fun `el chip de cola reserva area tactil de 48 dp sobre la pildora de 32`() {
        val chip = player
            .substringAfter("fun QueueChip(")
            .substringBefore("// ─── Queue")
        assertTrue(
            "El chip de cola debe ampliar su área táctil con touchTargetSize, era: $chip",
            "touchTargetSize(" in chip,
        )
        assertTrue(
            "La píldora visible conserva sus 32 dp de altura (QueueChipVisualHeight)",
            "height(QueueChipVisualHeight)" in chip,
        )
    }

    @Test
    fun `aleatorio y repetir se anuncian como conmutadores con su estado`() {
        val controls = player
            .substringAfter("fun PlaybackControls(")
            .substringBefore("fun PlayPauseButton(")
        assertTrue(
            "Shuffle y repeat deben ser toggleable, no botones sin estado",
            "toggleable(" in controls,
        )
        assertTrue(
            "Un conmutador necesita rol para lectores de pantalla",
            "role = Role.Switch" in controls,
        )
    }

    // ─── Portadas redundantes ───────────────────────────────────────────────

    @Test
    fun `la portada de la rejilla de albumes no repite el titulo que ya esta en texto`() {
        val card = albums.substringAfter("fun AlbumGridCard(").substringBefore("fun ")
        assertFalse(
            "album.title ya se pinta como texto: la portada debe ir con contentDescription = null",
            "contentDescription = album.title" in albums,
        )
        assertTrue("La portada queda decorativa", "contentDescription = null" in card)
        assertTrue("El título visible se conserva", "text = album.title" in card)
    }

    @Test
    fun `el avatar de la rejilla de artistas no repite el nombre que ya esta en texto`() {
        val card = artists.substringAfter("fun ArtistGridCard(").substringBefore("fun ")
        assertFalse(
            "artist.name ya se pinta como texto: el avatar debe ir con contentDescription = null",
            "contentDescription = artist.name" in artists,
        )
        assertTrue("El avatar queda decorativo", "contentDescription = null" in card)
        assertTrue("El nombre visible se conserva", "text = artist.name" in card)
    }

    // ─── RTL ────────────────────────────────────────────────────────────────
    @Test
    fun `el chevron de las filas de ajustes se refleja en RTL`() {
        val row = settings
            .substringAfter("trailing: @Composable () -> Unit = {")
            .substringBefore("},")
        assertTrue(
            "El chevron apunta a la derecha: en RTL debe reflejarse",
            "directionalIconRotation(" in row,
        )
        assertTrue(
            "La rotación se aplica al dibujo del icono",
            ".rotate(rotation)" in row,
        )
    }

    @Test
    fun `la rotacion del icono direccional solo cambia en RTL`() {
        assertEquals(0f, directionalIconRotation(isRtl = false), 0f)
        assertEquals(180f, directionalIconRotation(isRtl = true), 0f)
    }

    // ─── Decisión pura: tamaños táctiles ────────────────────────────────────

    @Test
    fun `touchTargetSize eleva el area tactil sin tocar el dibujo`() {
        assertEquals(48.dp, MinTouchTargetSize)
        assertEquals(48.dp, touchTargetSize(24.dp))
        assertEquals(48.dp, touchTargetSize(16.dp))
        assertEquals(48.dp, touchTargetSize(48.dp))
        assertEquals(56.dp, touchTargetSize(56.dp))
        assertEquals(40.dp, touchTargetSize(16.dp, minimum = 40.dp))
    }

    @Test
    fun `los tamanos visibles que no deben cambiar se mantienen`() {
        assertEquals(32.dp, QueueChipVisualHeight)
        assertEquals(22.dp, PlaybackToggleIconSize)
        assertTrue(touchTargetSize(QueueChipVisualHeight) >= MinTouchTargetSize)
        assertTrue(touchTargetSize(PlaybackToggleIconSize) >= MinTouchTargetSize)
    }
}
