package com.fergolde.velodrome.presentation.audio

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import coil3.Image
import coil3.ImageLoader
import coil3.asImage
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.ImageResult
import coil3.request.SuccessResult
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

/**
 * Pruebas JVM del [NavidromeBitmapLoader] de Media3.
 *
 * El punto central: `loadBitmap` se invoca en el hilo principal del servicio,
 * así que debe devolver el future al instante y cargar la imagen en segundo
 * plano. Si una regresión vuelve a bloquear (p. ej. `executeBlocking`), el
 * timeout de JUnit y el `future.get` acotado hacen que el test falle en vez
 * de quedarse colgado.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NavidromeBitmapLoaderTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var imageLoader: ImageLoader
    private lateinit var uri: Uri
    private lateinit var bitmap: Bitmap
    private lateinit var request: ImageRequest
    private lateinit var loader: NavidromeBitmapLoader

    @Before
    fun setUp() {
        // Coil solo guarda el contexto en el Builder en este camino; el resto
        // de llamadas de un Context real no se ejercitan aquí.
        context = mockk(relaxed = true)
        every { context.applicationContext } returns context
        imageLoader = mockk()
        uri = mockk(relaxed = true)
        every { uri.toString() } returns COVER_URL
        bitmap = mockk(relaxed = true)
        request = ImageRequest.Builder(context).data(COVER_URL).build()
        loader = NavidromeBitmapLoader(context, imageLoader, testDispatcher)
    }

    @Test(timeout = TEST_TIMEOUT_MS)
    fun `loadBitmap returns immediately and completes with the bitmap when the load finishes`() {
        val gate = CompletableDeferred<ImageResult>()
        coEvery { imageLoader.execute(any()) } coAnswers { gate.await() }

        val future = loader.loadBitmap(uri)
        testDispatcher.scheduler.runCurrent()

        // La carga sigue suspendida en Coil: el future aún no está listo y
        // loadBitmap ya devolvió (no bloqueó al hilo llamante).
        assertFalse("future must not be done while the load is in flight", future.isDone)

        gate.complete(SuccessResult(image = bitmap.asImage(), request = request))
        testDispatcher.scheduler.advanceUntilIdle()

        assertSame(bitmap, future.get(2, TimeUnit.SECONDS))
    }

    @Test(timeout = TEST_TIMEOUT_MS)
    fun `loadBitmap completes exceptionally with the ErrorResult throwable`() {
        val failure = IllegalStateException("network is down")
        coEvery { imageLoader.execute(any()) } returns
            ErrorResult(image = null, request = request, throwable = failure)

        val future = loader.loadBitmap(uri)
        testDispatcher.scheduler.advanceUntilIdle()

        val thrown = assertThrows(ExecutionException::class.java) {
            future.get(2, TimeUnit.SECONDS)
        }
        assertSame(failure, thrown.cause)
    }

    @Test(timeout = TEST_TIMEOUT_MS)
    fun `loadBitmap fails with IllegalStateException when the loaded image is not a bitmap`() {
        val notABitmap = mockk<Image>(relaxed = true)
        coEvery { imageLoader.execute(any()) } returns
            SuccessResult(image = notABitmap, request = request)

        val future = loader.loadBitmap(uri)
        testDispatcher.scheduler.advanceUntilIdle()

        val thrown = assertThrows(ExecutionException::class.java) {
            future.get(2, TimeUnit.SECONDS)
        }
        assertTrue(thrown.cause is IllegalStateException)
        assertEquals("Loaded image is not a bitmap", thrown.cause?.message)
    }

    @Test(timeout = TEST_TIMEOUT_MS)
    fun `release cancels an in-flight load and completes its future as cancelled`() {
        val gate = CompletableDeferred<ImageResult>()
        coEvery { imageLoader.execute(any()) } coAnswers { gate.await() }

        val future = loader.loadBitmap(uri)
        testDispatcher.scheduler.runCurrent()
        assertFalse(future.isDone)

        loader.release()
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue("future must be cancelled after release()", future.isCancelled)
        assertThrows(CancellationException::class.java) {
            future.get(2, TimeUnit.SECONDS)
        }
    }

    @Test(timeout = TEST_TIMEOUT_MS)
    fun `supportsMimeType accepts image types only`() {
        assertTrue(loader.supportsMimeType("image/png"))
        assertTrue(loader.supportsMimeType("image/*"))
        assertFalse(loader.supportsMimeType("audio/mpeg"))
        assertFalse(loader.supportsMimeType("text/plain"))
        assertFalse(loader.supportsMimeType(""))
    }

    @Test(timeout = TEST_TIMEOUT_MS)
    fun `decodeBitmap fails immediately with UnsupportedOperationException`() {
        val future = loader.decodeBitmap(byteArrayOf(1, 2, 3))

        assertTrue(future.isDone)
        val thrown = assertThrows(ExecutionException::class.java) {
            future.get(2, TimeUnit.SECONDS)
        }
        assertTrue(thrown.cause is UnsupportedOperationException)
    }

    private companion object {
        const val COVER_URL = "https://example.test/cover-art.jpg"
        const val TEST_TIMEOUT_MS = 5_000L
    }
}
