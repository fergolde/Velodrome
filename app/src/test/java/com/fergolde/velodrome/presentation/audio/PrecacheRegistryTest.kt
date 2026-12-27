package com.fergolde.velodrome.presentation.audio

import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pruebas JVM puras del objetivo de precache y del registry de jobs.
 *
 * El registry no conoce Media3 ni CacheWriter: el servicio conecta el
 * `cancel()` del writer de cada intento como hook de cancelación, así que
 * aquí los hooks son lambdas que registran invocaciones.
 *
 * Nota sobre REPEAT_MODE_ONE: Media3 trata repeat-one como repeat-off a
 * efectos de navegación, así que [Player.nextMediaItemIndex] no devuelve el
 * índice actual en ese modo. El caso `next == current` de abajo representa
 * una cola de un solo elemento con REPEAT_ALL, NO repeat-one.
 */
class PrecacheRegistryTest {

    // ---------- precacheTargetIndex ----------

    @Test(timeout = 10_000)
    fun `shuffle order returns the Media3 next index not current plus one`() {
        assertEquals(5, precacheTargetIndex(currentIndex = 2, nextIndex = 5, mediaItemCount = 10))
    }

    @Test(timeout = 10_000)
    fun `INDEX_UNSET next index returns null`() {
        // Player.INDEX_UNSET == -1 cuando no hay siguiente.
        assertNull(precacheTargetIndex(currentIndex = 0, nextIndex = -1, mediaItemCount = 3))
    }

    @Test(timeout = 10_000)
    fun `next index out of range returns null`() {
        assertNull(precacheTargetIndex(currentIndex = 0, nextIndex = 3, mediaItemCount = 3))
        assertNull(precacheTargetIndex(currentIndex = 0, nextIndex = 1, mediaItemCount = 0))
    }

    @Test(timeout = 10_000)
    fun `next equals current returns null for a single item queue`() {
        // Cola de un solo elemento con REPEAT_ALL: nextMediaItemIndex == current.
        // (Repeat-one no se representa así: Media3 navega repeat-one como repeat-off.)
        assertNull(precacheTargetIndex(currentIndex = 0, nextIndex = 0, mediaItemCount = 1))
    }

    @Test(timeout = 10_000)
    fun `normal sequential next returns current plus one`() {
        assertEquals(1, precacheTargetIndex(currentIndex = 0, nextIndex = 1, mediaItemCount = 3))
    }

    // ---------- PrecacheRegistry ----------

    @Test(timeout = 10_000)
    fun `retainOnly cancels the stale job and invokes its cancel hook`() {
        val registry = PrecacheRegistry()
        val staleJob = Job()
        val keptJob = Job()
        var staleHookCalls = 0
        var keptHookCalls = 0
        registry.register("stale", staleJob) { staleHookCalls++ }
        registry.register("kept", keptJob) { keptHookCalls++ }

        registry.retainOnly("kept")

        assertFalse(staleJob.isActive)
        assertEquals(1, staleHookCalls)
        assertTrue(keptJob.isActive)
        assertEquals(0, keptHookCalls)
        assertTrue(registry.isActive("kept"))
        assertFalse(registry.isActive("stale"))
    }

    @Test(timeout = 10_000)
    fun `retainOnly cancels the job before invoking the cancel hook`() {
        val registry = PrecacheRegistry()
        val events = mutableListOf<String>()
        val job = Job()
        job.invokeOnCompletion { events.add("job") }
        registry.register("stale", job) { events.add("hook") }

        registry.retainOnly("other")

        // Primero job.cancel() (el catch de la corrutina ya ve el job cancelado
        // y no reintenta) y después el hook que para el CacheWriter del intento.
        assertEquals(listOf("job", "hook"), events)
    }

    @Test(timeout = 10_000)
    fun `cancelAll cancels every entry and empties the registry`() {
        val registry = PrecacheRegistry()
        val jobA = Job()
        val jobB = Job()
        var hookCalls = 0
        registry.register("a", jobA) { hookCalls++ }
        registry.register("b", jobB) { hookCalls++ }

        registry.cancelAll()

        assertFalse(jobA.isActive)
        assertFalse(jobB.isActive)
        assertEquals(2, hookCalls)
        assertEquals(0, registry.size)
        assertFalse(registry.isActive("a"))
        assertFalse(registry.isActive("b"))
    }

    @Test(timeout = 10_000)
    fun `cancelling after a retry invokes the second attempt hook`() {
        val registry = PrecacheRegistry()
        val job = Job()
        var firstHookCalls = 0
        var secondHookCalls = 0
        val handle = registry.register("track", job) { firstHookCalls++ }

        // Simula el segundo intento: un CacheWriter nuevo por intento debe
        // reemplazar el hook, o cancelarlo no detendría el reintento en curso.
        registry.updateCancelLoad(handle) { secondHookCalls++ }
        registry.cancelAll()

        assertFalse(job.isActive)
        assertEquals(0, firstHookCalls)
        assertEquals(1, secondHookCalls)
    }

    @Test(timeout = 10_000)
    fun `an old finished job does not remove the newer entry for the same track`() {
        val registry = PrecacheRegistry()
        val oldJob = Job()
        val newJob = Job()
        val oldHandle = registry.register("track", oldJob) {}
        // Saltar adelante y atrás: entra un job nuevo de la misma canción antes
        // de que el antiguo ejecute su finally.
        val newHandle = registry.register("track", newJob) {}

        registry.removeIfSame(oldHandle)

        assertTrue(registry.isActive("track"))
        assertEquals(1, registry.size)

        registry.removeIfSame(newHandle)

        assertFalse(registry.isActive("track"))
        assertEquals(0, registry.size)
    }

    @Test(timeout = 10_000)
    fun `removeIfSame by job only removes when the job is the same instance`() {
        val registry = PrecacheRegistry()
        val job = Job()
        registry.register("track", job) {}

        registry.removeIfSame("track", Job())

        assertTrue(registry.isActive("track"))

        registry.removeIfSame("track", job)

        assertFalse(registry.isActive("track"))
        assertEquals(0, registry.size)
    }
}
