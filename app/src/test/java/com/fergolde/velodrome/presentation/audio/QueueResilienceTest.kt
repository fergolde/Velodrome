package com.fergolde.velodrome.presentation.audio

import com.fergolde.velodrome.data.local.queue.QueueSnapshot
import com.fergolde.velodrome.data.local.queue.TrackDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

/**
 * La cola persistida vive en DataStore. Con el almacenamiento caído (o el
 * fichero corrupto) DataStore lanza IOException; si esa excepción escapa de la
 * corrutina que persiste la cola, el scope del manager/servicio la propaga como
 * excepción no capturada y tumba el proceso en mitad de la reproducción.
 *
 * Estas pruebas simulan ese almacén roto sobre [runQueueIoGuarded], la función
 * que aísla la E/S de la cola: sin Media3 ni framework Android, seguras en JVM.
 */
class QueueResilienceTest {

    private val snapshot = QueueSnapshot(
        tracks = listOf(
            TrackDto(
                id = "t1", title = "Track 1", artistName = "artist", albumName = "album",
                albumId = "al1", durationSec = 200, trackNumber = 1, coverArtId = null
            )
        ),
        currentIndex = 0,
        positionMs = 1_000
    )

    /**
     * Doble de QueueSnapshotStore con el mismo API suspend, pero todos los
     * accesos fallan como un DataStore cuyo disco no responde.
     */
    private class BrokenQueueStore {
        var saveAttempts = 0
        var loadAttempts = 0
        var clearAttempts = 0
        var stored: QueueSnapshot? = null

        suspend fun save(snapshot: QueueSnapshot) {
            saveAttempts++
            throw IOException("disk I/O error")
        }

        suspend fun load(): QueueSnapshot? {
            loadAttempts++
            throw IOException("disk I/O error")
        }

        suspend fun clear() {
            clearAttempts++
            throw IOException("disk I/O error")
        }
    }

    @Test
    fun `a failed save returns null instead of propagating the IOException`() = runTest {
        val store = BrokenQueueStore()

        val result = runQueueIoGuarded("save") { store.save(snapshot) }

        assertNull(result)
        assertEquals(1, store.saveAttempts)
        // El guardado falló: no queda un snapshot a medias en el almacén.
        assertNull(store.stored)
    }

    @Test
    fun `a failed load returns null instead of propagating the IOException`() = runTest {
        val store = BrokenQueueStore()

        val result = runQueueIoGuarded<QueueSnapshot?>("load") { store.load() }

        assertNull(result)
        assertEquals(1, store.loadAttempts)
        assertNull(store.stored)
    }

    @Test
    fun `a failed clear returns null instead of propagating the IOException`() = runTest {
        val store = BrokenQueueStore()

        val result = runQueueIoGuarded("clear") { store.clear() }

        assertNull(result)
        assertEquals(1, store.clearAttempts)
        assertNull(store.stored)
    }

    @Test
    fun `cancellation is rethrown never swallowed`() {
        assertThrows(CancellationException::class.java) {
            runBlocking {
                runQueueIoGuarded("save") { throw CancellationException("queue write cancelled") }
            }
        }
    }

    @Test
    fun `a healthy store keeps the happy path untouched`() = runTest {
        var storedSnapshot: QueueSnapshot? = null

        val result = runQueueIoGuarded("save") {
            storedSnapshot = snapshot
            "saved"
        }

        assertEquals("saved", result)
        assertEquals(snapshot, storedSnapshot)
    }
}
