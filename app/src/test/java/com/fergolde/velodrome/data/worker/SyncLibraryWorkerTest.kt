package com.fergolde.velodrome.data.worker

import android.content.Context
import androidx.work.Data
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import com.fergolde.velodrome.data.remote.NavidromeApi
import com.fergolde.velodrome.data.remote.dto.SubsonicResponse
import com.fergolde.velodrome.data.remote.dto.SubsonicResponseDto
import com.fergolde.velodrome.domain.repository.AlbumRepository
import com.fergolde.velodrome.domain.repository.ArtistRepository
import com.fergolde.velodrome.domain.repository.ServerMigrationRepository
import com.fergolde.velodrome.domain.repository.SettingsRepository
import io.mockk.*
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class SyncLibraryWorkerTest {

    private val context: Context = mockk(relaxed = true)
    private val inputData: Data = mockk(relaxed = true)
    private val params: WorkerParameters = mockk(relaxed = true)
    private val settingsRepository: SettingsRepository = mockk(relaxed = true)
    private val artistRepository: ArtistRepository = mockk(relaxed = true)
    private val albumRepository: AlbumRepository = mockk(relaxed = true)
    private val api: NavidromeApi = mockk()
    private val serverMigrationRepository: ServerMigrationRepository = mockk(relaxed = true)

    init {
        every { params.inputData } returns inputData
        every { inputData.getBoolean(any(), any()) } returns false
    }

    private fun createWorker() = SyncLibraryWorker(
        context = context,
        params = params,
        settingsRepository = settingsRepository,
        artistRepository = artistRepository,
        albumRepository = albumRepository,
        api = api,
        serverMigrationRepository = serverMigrationRepository
    )

    @Test
    fun `probes server version before the incremental throttle`() = runTest {
        val now = System.currentTimeMillis()
        every { settingsRepository.lastSyncTimestamp } returns flowOf(now)
        every { settingsRepository.lastSyncOffset } returns flowOf(0)
        every { settingsRepository.lastServerCheckAt } returns flowOf(now)
        coEvery { api.ping() } returns SubsonicResponse(
            SubsonicResponseDto(status = "ok", serverVersion = "0.64.0")
        )
        coEvery { serverMigrationRepository.checkAndMigrate("0.64.0") } returns false

        val result = createWorker().doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        coVerify { api.ping() }
        coVerify { serverMigrationRepository.checkAndMigrate("0.64.0") }
    }

    @Test
    fun `runs full sync after a migration reset`() = runTest {
        every { settingsRepository.lastSyncTimestamp } returns flowOf(0L)
        every { settingsRepository.lastSyncOffset } returns flowOf(0)
        every { settingsRepository.lastServerCheckAt } returns flowOf(0L)
        coEvery { api.ping() } returns SubsonicResponse(
            SubsonicResponseDto(status = "ok", serverVersion = "0.64.0")
        )
        coEvery { serverMigrationRepository.checkAndMigrate("0.64.0") } returns true
        coEvery { artistRepository.syncArtistsFromServer() } returns Result.success(3)
        coEvery {
            albumRepository.syncAlbumsFromServer(startOffset = 0, onPageProcessed = any())
        } returns Result.success(4)

        val result = createWorker().doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        coVerify { artistRepository.syncArtistsFromServer() }
        coVerify { albumRepository.syncAlbumsFromServer(startOffset = 0, onPageProcessed = any()) }
    }

    @Test
    fun `ping failure never wipes local data`() = runTest {
        every { settingsRepository.lastSyncTimestamp } returns flowOf(0L)
        every { settingsRepository.lastSyncOffset } returns flowOf(0)
        every { settingsRepository.lastServerCheckAt } returns flowOf(0L)
        coEvery { api.ping() } throws IOException("offline")
        coEvery { artistRepository.syncArtistsFromServer() } returns Result.success(0)
        coEvery {
            albumRepository.syncAlbumsFromServer(startOffset = 0, onPageProcessed = any())
        } returns Result.success(0)

        createWorker().doWork()

        coVerify { serverMigrationRepository.checkAndMigrate(null) }
    }

    // --- S3: el sync debido reconcilia la biblioteca completa sin probe ---
    // El probe getIndexes(ifModifiedSince) no refleja el reemplazo de archivos
    // dentro de un álbum existente, así que ya no decide nada: en cada ejecución
    // debida (throttle vencido) toca reconciliar desde 0, aunque el probe dijera
    // «sin cambios».

    private fun stubIncrementalScenario(
        persistedOffset: Int = 500,
        lastServerCheckAt: Long = 0L
    ) {
        val past = System.currentTimeMillis() - 60_000
        every { settingsRepository.lastSyncTimestamp } returns flowOf(past)
        every { settingsRepository.lastSyncOffset } returns flowOf(persistedOffset)
        every { settingsRepository.lastServerCheckAt } returns flowOf(lastServerCheckAt)
        coEvery { api.ping() } returns SubsonicResponse(
            SubsonicResponseDto(status = "ok", serverVersion = "0.64.0")
        )
        coEvery { serverMigrationRepository.checkAndMigrate("0.64.0") } returns false
    }

    @Test
    fun `due run reconciles from offset 0 even when change probe would say unchanged`() = runTest {
        stubIncrementalScenario()
        // Aunque el probe dijera «sin cambios», el worker ya no lo consulta.
        coEvery { albumRepository.hasServerChangedSince(any()) } returns false
        coEvery { artistRepository.syncArtistsFromServer() } returns Result.success(3)
        coEvery {
            albumRepository.syncAlbumsFromServer(startOffset = 0, onPageProcessed = any())
        } coAnswers {
            secondArg<suspend (Int) -> Unit>()(500)
            Result.success(501)
        }

        val result = createWorker().doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        coVerify(exactly = 0) { albumRepository.hasServerChangedSince(any()) }
        coVerify { artistRepository.syncArtistsFromServer() }
        coVerify { albumRepository.syncAlbumsFromServer(startOffset = 0, onPageProcessed = any()) }
        coVerify(exactly = 0) { albumRepository.getLatestAlbums(any()) }
        // Un barrido completo y exitoso deja el offset persistido a 0 (S3/T1).
        coVerify { settingsRepository.setLastSyncOffset(500) }
        coVerify { settingsRepository.setLastSyncOffset(0) }
        coVerify { settingsRepository.setLastSyncTimestamp(any()) }
        coVerify { settingsRepository.setLastServerCheckAt(any()) }
    }

    @Test
    fun `within the throttle nothing runs`() = runTest {
        // Última comprobación hace 5 minutos: dentro del throttle de 15 minutos.
        stubIncrementalScenario(lastServerCheckAt = System.currentTimeMillis() - 5 * 60_000L)

        val result = createWorker().doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        coVerify(exactly = 0) { albumRepository.hasServerChangedSince(any()) }
        coVerify(exactly = 0) { artistRepository.syncArtistsFromServer() }
        coVerify(exactly = 0) { albumRepository.syncAlbumsFromServer(any(), any()) }
        coVerify(exactly = 0) { albumRepository.getLatestAlbums(any()) }
        // Saltar no adelanta el sello: el throttle no se prorroga en cada apertura.
        coVerify(exactly = 0) { settingsRepository.setLastServerCheckAt(any()) }
    }

    @Test
    fun `just past the throttle reconciles from offset 0`() = runTest {
        // Un instante más allá de los 15 minutos: ya toca reconciliar.
        stubIncrementalScenario(
            lastServerCheckAt = System.currentTimeMillis() - SYNC_CHECK_INTERVAL_MS - 1_000L
        )
        coEvery { artistRepository.syncArtistsFromServer() } returns Result.success(3)
        coEvery {
            albumRepository.syncAlbumsFromServer(startOffset = 0, onPageProcessed = any())
        } returns Result.success(3)

        val result = createWorker().doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        coVerify(exactly = 0) { albumRepository.hasServerChangedSince(any()) }
        coVerify { albumRepository.syncAlbumsFromServer(startOffset = 0, onPageProcessed = any()) }
    }

    @Test
    fun `failed reconcile does not reset offset or stamps and retries next run`() = runTest {
        stubIncrementalScenario()
        coEvery { artistRepository.syncArtistsFromServer() } returns Result.success(3)
        coEvery {
            albumRepository.syncAlbumsFromServer(startOffset = 0, onPageProcessed = any())
        } coAnswers {
            secondArg<suspend (Int) -> Unit>()(500)
            Result.failure(IOException("io"))
        }

        val result = createWorker().doWork()

        // IOException se reintenta (política existente) y el estado persistido no
        // finge éxito: sin reset a 0 ni sellos nuevos, la próxima ejecución debida
        // vuelve a reconciliar desde 0.
        assertEquals(ListenableWorker.Result.retry(), result)
        coVerify(exactly = 0) { albumRepository.hasServerChangedSince(any()) }
        coVerify { settingsRepository.setLastSyncOffset(500) }
        coVerify(exactly = 0) { settingsRepository.setLastSyncOffset(0) }
        coVerify(exactly = 0) { settingsRepository.setLastSyncTimestamp(any()) }
        coVerify(exactly = 0) { settingsRepository.setLastServerCheckAt(any()) }

        // La siguiente ejecución reintenta la reconciliación completa desde 0.
        coEvery {
            albumRepository.syncAlbumsFromServer(startOffset = 0, onPageProcessed = any())
        } returns Result.success(501)

        val retryResult = createWorker().doWork()

        assertEquals(ListenableWorker.Result.success(), retryResult)
        coVerify(exactly = 2) {
            albumRepository.syncAlbumsFromServer(startOffset = 0, onPageProcessed = any())
        }
    }

    @Test
    fun `periodic forced full sync still forces a full sweep`() = runTest {
        // Forzado periódico (24 h): aunque el throttle no haya vencido, hay barrido.
        every { inputData.getBoolean(any(), any()) } returns true
        stubIncrementalScenario(
            persistedOffset = 0,
            lastServerCheckAt = System.currentTimeMillis()
        )
        coEvery { artistRepository.syncArtistsFromServer() } returns Result.success(3)
        coEvery {
            albumRepository.syncAlbumsFromServer(startOffset = 0, onPageProcessed = any())
        } returns Result.success(3)

        val result = createWorker().doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        coVerify(exactly = 0) { albumRepository.hasServerChangedSince(any()) }
        coVerify { artistRepository.syncArtistsFromServer() }
        coVerify { albumRepository.syncAlbumsFromServer(startOffset = 0, onPageProcessed = any()) }
    }

    // --- Decisión de ruta, fijada sobre la función pura ---

    @Test
    fun `pure sync route decision table`() {
        val interval = 100L
        // Sin sync previo: barrido completo reanudando en el offset persistido.
        assertEquals(
            SyncDecision(SyncRoute.FULL_SYNC, startOffset = 700),
            decideSyncRoute(0L, 700, 0L, now = 1_000L, syncCheckIntervalMs = interval)
        )
        // Dentro de la ventana de throttle: nada que hacer.
        assertEquals(
            SyncRoute.SKIP,
            decideSyncRoute(10L, 700, 950L, now = 1_000L, syncCheckIntervalMs = interval).route
        )
        // Sin comprobación previa (sello a 0): ejecución debida, a reconciliar.
        assertEquals(
            SyncRoute.RECONCILE_FULL,
            decideSyncRoute(10L, 700, 0L, now = 1_000L, syncCheckIntervalMs = interval).route
        )
        // Exactamente en el borde de la ventana ya no hay throttle.
        assertEquals(
            SyncRoute.RECONCILE_FULL,
            decideSyncRoute(10L, 700, 900L, now = 1_000L, syncCheckIntervalMs = interval).route
        )
        // Ejecución debida: reconciliación completa desde 0, ignorando el offset
        // persistido, para que la poda de T1 (startOffset == 0) pueda correr.
        // No hay resultado de probe que pueda desactivarla (S3).
        assertEquals(
            SyncDecision(SyncRoute.RECONCILE_FULL, startOffset = 0),
            decideSyncRoute(10L, 700, 0L, now = 1_000L, syncCheckIntervalMs = interval)
        )
        // El throttle por defecto es de 15 minutos (S3).
        assertEquals(15L * 60 * 1000, SYNC_CHECK_INTERVAL_MS)
    }

    // --- Política de reintento, fijada sobre la función pura ---

    private fun httpError(code: Int): HttpException =
        HttpException(Response.error<Any>(code, "".toResponseBody()))

    @Test
    fun `pinned retry policy table`() {
        // Tabla de casos: cada entrada fija el mapeo error -> resultado de WorkManager.
        // 401/403 (credenciales) y el resto de errores HTTP no deben reintentarse;
        // los fallos de transporte y los desconocidos sí. null = fallo sin excepción.
        val cases = listOf(
            "HTTP 401" to (httpError(401) to ListenableWorker.Result.failure()),
            "HTTP 403" to (httpError(403) to ListenableWorker.Result.failure()),
            "HTTP 500" to (httpError(500) to ListenableWorker.Result.failure()),
            "HTTP 404" to (httpError(404) to ListenableWorker.Result.failure()),
            "SocketTimeoutException" to (SocketTimeoutException("timeout") to ListenableWorker.Result.retry()),
            "UnknownHostException" to (UnknownHostException("sin dns") to ListenableWorker.Result.retry()),
            "IOException" to (IOException("io") to ListenableWorker.Result.retry()),
            "RuntimeException" to (RuntimeException("desconocido") to ListenableWorker.Result.retry()),
            "null" to (null to ListenableWorker.Result.retry())
        )

        cases.forEach { (label, case) ->
            val (error, expected) = case
            assertEquals("política de reintento para $label", expected, classifySyncError(error))
        }
    }

    @Test
    fun `sync failure maps through the pure policy`() = runTest {
        every { settingsRepository.lastSyncTimestamp } returns flowOf(0L)
        every { settingsRepository.lastSyncOffset } returns flowOf(0)
        every { settingsRepository.lastServerCheckAt } returns flowOf(0L)
        coEvery { api.ping() } throws IOException("offline")
        coEvery { artistRepository.syncArtistsFromServer() } returns Result.failure(httpError(401))
        coEvery {
            albumRepository.syncAlbumsFromServer(startOffset = 0, onPageProcessed = any())
        } returns Result.success(0)

        val result = createWorker().doWork()

        assertEquals(ListenableWorker.Result.failure(), result)
    }
}
