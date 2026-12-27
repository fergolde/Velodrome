package com.fergolde.velodrome.data.local.queue

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pruebas del bucle de persistencia de la cola: el coordinador posee el bucle
 * completo (debounce + escrituras), así que estos casos reproducen en JVM los
 * fallos que un bucle de flags no puede probar: un cambio que llega durante
 * una escritura lenta se perdía, y un fallo al guardar la lista se tragaba y
 * dejaba guardar un índice nuevo sobre una lista vieja.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class QueuePersistCoordinatorTest {

    @Test
    fun `change arriving during a slow write is not lost`() = runTest {
        var latest = 1
        val writes = mutableListOf<Int>()
        val gate = CompletableDeferred<Unit>()
        var firstWrite = true
        val coordinator = QueuePersistCoordinator(
            writeTracks = { true },
            writeState = {
                val value = latest
                writes.add(value)
                if (firstWrite) {
                    firstWrite = false
                    // Escritura lenta: queda suspendida hasta que la prueba la libera.
                    gate.await()
                }
                true
            }
        )

        coordinator.markStateChanged()
        val job = launch { coordinator.run() }
        advanceTimeBy(300)
        runCurrent()
        assertEquals(listOf(1), writes)

        // Llega un cambio mientras la primera escritura sigue en curso: el
        // bucle anterior terminaba antes de escribir lo perdía hasta el
        // siguiente evento. Aquí debe provocar una segunda escritura.
        latest = 2
        coordinator.markStateChanged()
        gate.complete(Unit)
        advanceUntilIdle()
        job.join()

        assertEquals(listOf(1, 2), writes)
    }

    @Test
    fun `failed tracks write is retried and state is not written in the failed pass`() = runTest {
        val events = mutableListOf<String>()
        var tracksAttempts = 0
        val coordinator = QueuePersistCoordinator(
            writeTracks = {
                tracksAttempts++
                events.add("tracks#$tracksAttempts")
                tracksAttempts > 1
            },
            writeState = {
                events.add("state")
                true
            }
        )

        coordinator.markTracksChanged()
        val job = launch { coordinator.run() }
        advanceUntilIdle()
        job.join()

        assertEquals(listOf("tracks#1", "tracks#2", "state"), events)
        assertTrue(!coordinator.tracksDirty)
        assertTrue(!coordinator.stateDirty)
    }

    @Test
    fun `state-only marks coalesce and do not rewrite tracks`() = runTest {
        var tracksWrites = 0
        val stateWrites = mutableListOf<Int>()
        var latest = 0
        val coordinator = QueuePersistCoordinator(
            writeTracks = {
                tracksWrites++
                true
            },
            writeState = {
                stateWrites.add(latest)
                true
            }
        )

        coordinator.markStateChanged()
        latest = 1
        coordinator.markStateChanged()
        latest = 2
        coordinator.markStateChanged()
        val job = launch { coordinator.run() }
        advanceUntilIdle()
        job.join()

        assertEquals(0, tracksWrites)
        assertEquals(listOf(2), stateWrites)
    }

    @Test
    fun `marks during the debounce window postpone the write`() = runTest {
        val writes = mutableListOf<String>()
        val coordinator = QueuePersistCoordinator(
            writeTracks = { true },
            writeState = {
                writes.add("state")
                true
            }
        )

        coordinator.markStateChanged()
        val job = launch { coordinator.run() }
        runCurrent()
        advanceTimeBy(200)
        // Nuevo evento dentro de la ventana: el debounce es trailing, reinicia.
        coordinator.markStateChanged()
        advanceTimeBy(200)
        runCurrent()
        assertTrue(writes.isEmpty())

        advanceTimeBy(200)
        runCurrent()
        assertEquals(listOf("state"), writes)

        advanceUntilIdle()
        job.join()
    }
}
