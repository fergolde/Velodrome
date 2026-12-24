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
import org.junit.Assert.assertTrue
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

    private fun stubScenario(
        lastSyncTimestamp: Long,
        persistedOffset: Int = 0,
        syncIntervalHours: Int = 12,
        manualSync: Boolean = false,
        migrated: Boolean = false,
        pingThrows: Boolean = false
    ) {
        every { settingsRepository.lastSyncTimestamp } returns flowOf(lastSyncTimestamp)
        every { settingsRepository.lastSyncOffset } returns flowOf(persistedOffset)
        every { settingsRepository.syncIntervalHours } returns flowOf(syncIntervalHours)
        every { inputData.getBoolean(any(), any()) } returns manualSync
        if (pingThrows) {
            coEvery { api.ping() } throws IOException("offline")
        } else {
            coEvery { api.ping() } returns SubsonicResponse(
                SubsonicResponseDto(status = "ok", serverVersion = "0.64.0")
            )
            coEvery { serverMigrationRepository.checkAndMigrate("0.64.0") } returns migrated
        }
    }

    /** El sello de sondeo ya no participa en el routing ni se escribe (S7). */
    private fun assertNoServerCheckStamp() {
        verify(exactly = 0) { settingsRepository.lastServerCheckAt }
        coVerify(exactly = 0) { settingsRepository.setLastServerCheckAt(any()) }
    }

    @Test
    fun `probes server version before a due sync`() = runTest {
        // Corrida debida (primer sync): la migración se sondea antes de sincronizar.
        stubScenario(lastSyncTimestamp = 0L)

        coEvery { artistRepository.syncArtistsFromServer() } returns Result.success(3)
        coEvery {
            albumRepository.syncAlbumsFromServer(startOffset = 0, onPageProcessed = any())
        } returns Result.success(3)

        val result = createWorker().doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        coVerify { api.ping() }
        coVerify { serverMigrationRepository.checkAndMigrate("0.64.0") }
        assertNoServerCheckStamp()
    }

    @Test
    fun `runs full sync after a migration reset`() = runTest {
        stubScenario(lastSyncTimestamp = 0L, migrated = true)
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
        stubScenario(lastSyncTimestamp = 0L, pingThrows = true)
        coEvery { artistRepository.syncArtistsFromServer() } returns Result.success(0)
        coEvery {
            albumRepository.syncAlbumsFromServer(startOffset = 0, onPageProcessed = any())
        } returns Result.success(0)

        createWorker().doWork()

        coVerify { serverMigrationRepository.checkAndMigrate(null) }
    }

    @Test
    fun `first sync resumes at the persisted offset`() = runTest {
        // Sin sync previo (ts = 0): reanuda en el offset persistido, como siempre.
        stubScenario(lastSyncTimestamp = 0L, persistedOffset = 700)
        coEvery { artistRepository.syncArtistsFromServer() } returns Result.success(3)
        coEvery {
            albumRepository.syncAlbumsFromServer(startOffset = 700, onPageProcessed = any())
        } returns Result.success(701)

        val result = createWorker().doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        coVerify { albumRepository.syncAlbumsFromServer(startOffset = 700, onPageProcessed = any()) }
        coVerify(exactly = 0) {
            albumRepository.syncAlbumsFromServer(startOffset = 0, onPageProcessed = any())
        }
        coVerify { settingsRepository.setLastSyncOffset(0) }
        coVerify { settingsRepository.setLastSyncTimestamp(any()) }
        assertNoServerCheckStamp()
    }

    // --- S7: ventana configurable desde el último sync completo exitoso ---
    // Al abrir la app se encola el sync; si pasaron las horas configuradas se
    // reconcilia desde 0, y si no, la corrida no toca la red.

    @Test
    fun `due run reconciles from offset 0 even when change probe would say unchanged`() = runTest {
        val past = System.currentTimeMillis() - 13 * HOUR_MS
        stubScenario(lastSyncTimestamp = past, persistedOffset = 500)
        coEvery { albumRepository.hasServerChangedSince(any()) } returns false
        coEvery { artistRepository.syncArtistsFromServer() } returns Result.success(3)
        coEvery {
            albumRepository.syncAlbumsFromServer(startOffset = 0, onPageProcessed = any())
        } coAnswers {
            secondArg<suspend (Int) -> Unit>()(500)
            Result.success(501)
        }
        val before = System.currentTimeMillis()
        val timestampSlot = slot<Long>()

        val result = createWorker().doWork()
        val after = System.currentTimeMillis()

        assertEquals(ListenableWorker.Result.success(), result)
        coVerify(exactly = 0) { albumRepository.hasServerChangedSince(any()) }
        coVerify { artistRepository.syncArtistsFromServer() }
        coVerify { albumRepository.syncAlbumsFromServer(startOffset = 0, onPageProcessed = any()) }
        coVerify(exactly = 0) { albumRepository.getLatestAlbums(any()) }
        // Un barrido completo y exitoso deja el offset persistido a 0 (S3/T1)
        // y escribe el sello de tiempo de esta corrida.
        coVerify { settingsRepository.setLastSyncOffset(500) }
        coVerify { settingsRepository.setLastSyncOffset(0) }
        coVerify { settingsRepository.setLastSyncTimestamp(capture(timestampSlot)) }
        assertTrue(timestampSlot.captured in before..after)
        assertNoServerCheckStamp()
    }

    @Test
    fun `within the sync window nothing runs and the network is untouched`() = runTest {
        // Último sync completo hace 1 hora: dentro de la ventana de 12 h.
        val past = System.currentTimeMillis() - 1 * HOUR_MS
        stubScenario(lastSyncTimestamp = past, persistedOffset = 500)

        val result = createWorker().doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        coVerify(exactly = 0) { api.ping() }
        coVerify(exactly = 0) { albumRepository.hasServerChangedSince(any()) }
        coVerify(exactly = 0) { artistRepository.syncArtistsFromServer() }
        coVerify(exactly = 0) { albumRepository.syncAlbumsFromServer(any(), any()) }
        coVerify(exactly = 0) { albumRepository.getLatestAlbums(any()) }
        coVerify(exactly = 0) { settingsRepository.setLastSyncTimestamp(any()) }
        assertNoServerCheckStamp()
    }

    @Test
    fun `manual flag forces a full reconcile within the window`() = runTest {
        val past = System.currentTimeMillis() - 1 * HOUR_MS
        stubScenario(lastSyncTimestamp = past, persistedOffset = 500, manualSync = true)
        coEvery { artistRepository.syncArtistsFromServer() } returns Result.success(3)
        coEvery {
            albumRepository.syncAlbumsFromServer(startOffset = 0, onPageProcessed = any())
        } returns Result.success(501)

        val result = createWorker().doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        coVerify { artistRepository.syncArtistsFromServer() }
        coVerify { albumRepository.syncAlbumsFromServer(startOffset = 0, onPageProcessed = any()) }
        coVerify { settingsRepository.setLastSyncTimestamp(any()) }
        assertNoServerCheckStamp()
    }

    @Test
    fun `configured hours are honored`() = runTest {
        // Hace 13 horas: con ventana de 24 h aún no toca; con 12 h sí.
        val past = System.currentTimeMillis() - 13 * HOUR_MS
        stubScenario(lastSyncTimestamp = past, syncIntervalHours = 24)

        val skipped = createWorker().doWork()

        assertEquals(ListenableWorker.Result.success(), skipped)
        coVerify(exactly = 0) { api.ping() }
        coVerify(exactly = 0) { albumRepository.syncAlbumsFromServer(any(), any()) }

        every { settingsRepository.syncIntervalHours } returns flowOf(12)
        coEvery { artistRepository.syncArtistsFromServer() } returns Result.success(3)
        coEvery {
            albumRepository.syncAlbumsFromServer(startOffset = 0, onPageProcessed = any())
        } returns Result.success(3)

        val ran = createWorker().doWork()

        assertEquals(ListenableWorker.Result.success(), ran)
        coVerify { albumRepository.syncAlbumsFromServer(startOffset = 0, onPageProcessed = any()) }
    }

    @Test
    fun `failed reconcile does not write stamps and retries next run`() = runTest {
        val past = System.currentTimeMillis() - 13 * HOUR_MS
        stubScenario(lastSyncTimestamp = past, persistedOffset = 500)
        coEvery { artistRepository.syncArtistsFromServer() } returns Result.success(3)
        coEvery {
            albumRepository.syncAlbumsFromServer(startOffset = 0, onPageProcessed = any())
        } coAnswers {
            secondArg<suspend (Int) -> Unit>()(500)
            Result.failure(IOException("io"))
        }

        val result = createWorker().doWork()

        // IOException se reintenta (política existente) y el estado persistido no
        // finge éxito: sin sello nuevo ni reset a 0, la próxima apertura reintenta.
        assertEquals(ListenableWorker.Result.retry(), result)
        coVerify(exactly = 0) { albumRepository.hasServerChangedSince(any()) }
        coVerify { settingsRepository.setLastSyncOffset(500) }
        coVerify(exactly = 0) { settingsRepository.setLastSyncOffset(0) }
        coVerify(exactly = 0) { settingsRepository.setLastSyncTimestamp(any()) }
        assertNoServerCheckStamp()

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

    // --- Decisión de ruta, fijada sobre la función pura ---

    @Test
    fun `pure sync route decision table`() {
        val now = 100 * HOUR_MS
        // Sin sync previo: barrido completo reanudando en el offset persistido.
        assertEquals(
            SyncDecision(SyncRoute.FULL_SYNC, startOffset = 700),
            decideSyncRoute(lastSyncTimestamp = 0L, lastSyncOffset = 700, syncIntervalHours = 12, now = now)
        )
        assertEquals(
            SyncDecision(SyncRoute.FULL_SYNC, startOffset = 700),
            decideSyncRoute(lastSyncTimestamp = -1L, lastSyncOffset = 700, syncIntervalHours = 12, now = now)
        )
        // Dentro de la ventana (11 h con ventana de 12 h): nada que hacer.
        assertEquals(
            SyncDecision(SyncRoute.SKIP, startOffset = 700),
            decideSyncRoute(
                lastSyncTimestamp = now - 11 * HOUR_MS,
                lastSyncOffset = 700,
                syncIntervalHours = 12,
                now = now
            )
        )
        // Exactamente en el borde de la ventana ya toca reconciliar desde 0.
        assertEquals(
            SyncDecision(SyncRoute.RECONCILE_FULL, startOffset = 0),
            decideSyncRoute(
                lastSyncTimestamp = now - 12 * HOUR_MS,
                lastSyncOffset = 700,
                syncIntervalHours = 12,
                now = now
            )
        )
        // Las horas configuradas mandan: 13 h con ventana de 24 h aún no toca.
        assertEquals(
            SyncRoute.SKIP,
            decideSyncRoute(
                lastSyncTimestamp = now - 13 * HOUR_MS,
                lastSyncOffset = 700,
                syncIntervalHours = 24,
                now = now
            ).route
        )
        // Manual: reconcilia desde 0 incluso dentro de la ventana.
        assertEquals(
            SyncDecision(SyncRoute.RECONCILE_FULL, startOffset = 0),
            decideSyncRoute(
                lastSyncTimestamp = now - 1 * HOUR_MS,
                lastSyncOffset = 700,
                syncIntervalHours = 12,
                now = now,
                manualSync = true
            )
        )
        // Manual sin sync previo: también desde 0, no reanuda el offset.
        assertEquals(
            SyncDecision(SyncRoute.RECONCILE_FULL, startOffset = 0),
            decideSyncRoute(
                lastSyncTimestamp = 0L,
                lastSyncOffset = 700,
                syncIntervalHours = 12,
                now = now,
                manualSync = true
            )
        )
    }

    // --- Política de reintento, fijada sobre la función pura ---

    private fun httpError(code: Int): HttpException =
        HttpException(Response.error<Any>(code, "".toResponseBody()))

    @Test
    fun `pinned retry policy table`() {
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
        stubScenario(lastSyncTimestamp = 0L, pingThrows = true)
        coEvery { artistRepository.syncArtistsFromServer() } returns Result.failure(httpError(401))
        coEvery {
            albumRepository.syncAlbumsFromServer(startOffset = 0, onPageProcessed = any())
        } returns Result.success(0)

        val result = createWorker().doWork()

        assertEquals(ListenableWorker.Result.failure(), result)
    }

    private companion object {
        const val HOUR_MS = 60L * 60 * 1000
    }
}
