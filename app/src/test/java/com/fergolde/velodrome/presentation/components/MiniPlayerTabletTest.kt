package com.fergolde.velodrome.presentation.components

import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * S4/T4: aritmética del seek interactivo del MiniPlayer.
 *
 * `seekTargetMs` traduce la fracción del ancho táctil a milisegundos del tema;
 * es una función pura para fijar el clamping y la duración nula sin Compose.
 */
class MiniPlayerTabletTest {

    @Test
    fun `la fraccion se convierte a milisegundos de la duracion`() {
        assertEquals(0L, seekTargetMs(fraction = 0f, durationSec = 200))
        assertEquals(100_000L, seekTargetMs(fraction = 0.5f, durationSec = 200))
        assertEquals(60_000L, seekTargetMs(fraction = 0.25f, durationSec = 240))
        assertEquals(200_000L, seekTargetMs(fraction = 1f, durationSec = 200))
    }

    @Test
    fun `sin duracion el destino es cero`() {
        assertEquals(0L, seekTargetMs(fraction = 0.5f, durationSec = 0))
        assertEquals(0L, seekTargetMs(fraction = 0.5f, durationSec = -10))
    }

    @Test
    fun `la fraccion se acota entre 0 y 1`() {
        assertEquals(0L, seekTargetMs(fraction = -0.5f, durationSec = 200))
        assertEquals(200_000L, seekTargetMs(fraction = 1.5f, durationSec = 200))
        // NaN no puede colarse como destino inválido.
        assertEquals(0L, seekTargetMs(fraction = Float.NaN, durationSec = 200))
    }

    @Test
    fun `cada clase de ancho elige su variante de layout`() {
        assertEquals(MiniPlayerLayout.Compact, miniPlayerLayoutFor(WindowWidthSizeClass.Compact))
        assertEquals(MiniPlayerLayout.Medium, miniPlayerLayoutFor(WindowWidthSizeClass.Medium))
        assertEquals(MiniPlayerLayout.Expanded, miniPlayerLayoutFor(WindowWidthSizeClass.Expanded))
    }
}
