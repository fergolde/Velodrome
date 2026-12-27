package com.fergolde.velodrome.presentation.audio

import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.fergolde.velodrome.domain.model.Track
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Operaciones de cola de [AudioPlayerManager] extraídas como funciones puras
 * sobre un [MediaController] mockeado: duplicados en la cola, vaciado sin
 * temas fantasma y arranque desde IDLE.
 */
class AudioPlayerManagerOpsTest {

    // ─── resolveCurrentTrackIndex: canciones duplicadas ─────────────────────

    @Test
    fun `una cancion duplicada se resuelve por el indice del controller, no por el primero`() {
        val playlist = listOf(track("A"), track("B"), track("A"))

        assertEquals(2, resolveCurrentTrackIndex(playlist, 2, "A"))
        assertEquals(0, resolveCurrentTrackIndex(playlist, 0, "A"))
        assertEquals(1, resolveCurrentTrackIndex(playlist, 1, "B"))
    }

    @Test
    fun `resolveCurrentTrackIndex devuelve null fuera de rango o si el id no coincide`() {
        val playlist = listOf(track("A"), track("B"), track("A"))

        assertNull(resolveCurrentTrackIndex(playlist, 3, "A"))
        assertNull(resolveCurrentTrackIndex(playlist, -1, "A"))
        assertNull(resolveCurrentTrackIndex(playlist, 2, "B"))
        assertNull(resolveCurrentTrackIndex(emptyList(), 0, "A"))
    }

    // ─── clearControllerQueue: vaciar la cola sin fantasma ──────────────────

    @Test
    fun `vaciar la cola detiene y limpia los items del controller`() {
        val controller = mockk<MediaController>(relaxed = true)

        clearControllerQueue(controller)

        verifyOrder {
            controller.stop()
            controller.clearMediaItems()
        }
    }

    @Test
    fun `clearControllerQueue con controller nulo es un no-op`() {
        clearControllerQueue(null)
    }

    // ─── seekToQueueIndex: salto con prepare solo en IDLE ───────────────────

    @Test
    fun `seek en IDLE hace seek, prepare y play en ese orden`() {
        val controller = mockk<MediaController>(relaxed = true)
        every { controller.mediaItemCount } returns 3
        every { controller.playbackState } returns Player.STATE_IDLE

        assertTrue(seekToQueueIndex(controller, 1))

        verifyOrder {
            controller.seekTo(1, 0L)
            controller.prepare()
            controller.play()
        }
    }

    @Test
    fun `seek en READY no hace prepare pero si seek y play`() {
        val controller = mockk<MediaController>(relaxed = true)
        every { controller.mediaItemCount } returns 3
        every { controller.playbackState } returns Player.STATE_READY

        assertTrue(seekToQueueIndex(controller, 1))

        verify(exactly = 1) { controller.seekTo(1, 0L) }
        verify(exactly = 0) { controller.prepare() }
        verify(exactly = 1) { controller.play() }
    }

    @Test
    fun `seek fuera de rango no toca el controller`() {
        val controller = mockk<MediaController>(relaxed = true)
        every { controller.mediaItemCount } returns 3
        every { controller.playbackState } returns Player.STATE_IDLE

        assertFalse(seekToQueueIndex(controller, 3))
        assertFalse(seekToQueueIndex(controller, -1))

        verify(exactly = 0) { controller.seekTo(any(), any()) }
        verify(exactly = 0) { controller.prepare() }
        verify(exactly = 0) { controller.play() }
    }

    private fun track(id: String) = Track(
        id = id,
        albumId = "album-$id",
        title = "Title $id",
        durationSec = 180,
        sizeBytes = 1024L,
        trackNumber = 1
    )
}
