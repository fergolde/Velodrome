package com.fergolde.velodrome.data.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.fergolde.velodrome.data.remote.NavidromeApi
import com.fergolde.velodrome.data.remote.requireOk
import com.fergolde.velodrome.data.remote.runCatchingWithCancellation
import com.fergolde.velodrome.domain.repository.AlbumRepository
import com.fergolde.velodrome.domain.repository.ArtistRepository
import com.fergolde.velodrome.domain.repository.ServerMigrationRepository
import com.fergolde.velodrome.domain.repository.SettingsRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

@HiltWorker
class SyncLibraryWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val settingsRepository: SettingsRepository,
    private val artistRepository: ArtistRepository,
    private val albumRepository: AlbumRepository,
    private val api: NavidromeApi,
    private val serverMigrationRepository: ServerMigrationRepository
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            val manualSync = inputData.getBoolean(KEY_MANUAL_SYNC, false)
            var lastSyncTimestamp = settingsRepository.lastSyncTimestamp.first()
            var lastSyncOffset = settingsRepository.lastSyncOffset.first()
            val syncIntervalHours = settingsRepository.syncIntervalHours.first()

            // La decisión de ruta es pura ([decideSyncRoute]); aquí solo se
            // ejecuta lo que dicta. Dentro de la ventana configurada desde el
            // último sync completo exitoso la corrida no toca la red (S7):
            // ni siquiera el sondeo de migración, que solo corre cuando hay
            // barrido debido, manual o primer sync.
            var decision = decideSyncRoute(
                lastSyncTimestamp = lastSyncTimestamp,
                lastSyncOffset = lastSyncOffset,
                syncIntervalHours = syncIntervalHours,
                now = System.currentTimeMillis(),
                manualSync = manualSync
            )
            if (decision.route == SyncRoute.SKIP) {
                return@withContext Result.success()
            }

            // Must run before the sweep: a server-side ID migration wipes
            // local data and zeroes the sync stamps, so the stamps are
            // re-read below and this same run picks the reset up.
            checkServerMigration()

            lastSyncTimestamp = settingsRepository.lastSyncTimestamp.first()
            lastSyncOffset = settingsRepository.lastSyncOffset.first()
            decision = decideSyncRoute(
                lastSyncTimestamp = lastSyncTimestamp,
                lastSyncOffset = lastSyncOffset,
                syncIntervalHours = syncIntervalHours,
                now = System.currentTimeMillis(),
                manualSync = manualSync
            )
            when (decision.route) {
                SyncRoute.SKIP -> Result.success()

                SyncRoute.FULL_SYNC, SyncRoute.RECONCILE_FULL ->
                    runFullSync(decision.startOffset)
            }

        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            classifySyncError(e)
        }
    }

    /**
     * Barrido completo de artistas y álbumes. El offset de cada página se
     * persiste según llega (reanudación tras un corte) y los sellos finales
     * solo aterrizan si AMBOS flujos tienen éxito: si algo falla, el offset
     * queda en la última página procesada, sin reset a 0 ni sello de tiempo
     * nuevo, y la próxima ejecución reintenta — reanuda si nunca hubo sync, o
     * reconcilia desde 0 si la ejecución era debida (S3, S7).
     * Artistas y álbumes son tablas/endpoints independientes: se lanzan en
     * concurrencia para pagar el flujo lento, no la suma de ambos.
     */
    private suspend fun runFullSync(startOffset: Int): Result = coroutineScope {
        val artistsDeferred = async { artistRepository.syncArtistsFromServer() }
        val albumsDeferred = async {
            albumRepository.syncAlbumsFromServer(
                startOffset = startOffset
            ) { newOffset ->
                settingsRepository.setLastSyncOffset(newOffset)
            }
        }

        val artistsResult = artistsDeferred.await()
        val albumsResult = albumsDeferred.await()

        if (artistsResult.isFailure) {
            return@coroutineScope classifySyncError(artistsResult.exceptionOrNull())
        }
        if (albumsResult.isFailure) {
            return@coroutineScope classifySyncError(albumsResult.exceptionOrNull())
        }

        // Barrido completo y exitoso: el offset vuelve a 0 y recién ahora se
        // escribe el sello de tiempo; un fallo deja ambos intactos para que
        // la próxima apertura reintente (S7).
        settingsRepository.setLastSyncOffset(0)
        settingsRepository.setLastSyncTimestamp(System.currentTimeMillis())
        Result.success()
    }

    /**
     * Probes the server version and resets local data when the server crossed
     * into the canonical ID format (Navidrome 0.64.0). Probe failures are
     * swallowed on purpose: the regular sync flow below already surfaces
     * connectivity and auth errors with its own retry policy, and a missing
     * version must never wipe local data.
     */
    private suspend fun checkServerMigration() {
        val serverVersion = runCatchingWithCancellation {
            val response = api.ping()
            response.requireOk()
            response.response.serverVersion
        }.getOrNull()

        serverMigrationRepository.checkAndMigrate(serverVersion)
    }

    companion object {
        private const val KEY_MANUAL_SYNC = "manual_sync"

        const val WORK_NAME_IMMEDIATE = "sync_library_immediate"

        // Nombre del trabajo periódico eliminado (S8): se conserva solo para
        // cancelarlo en instalaciones que ya lo tienen registrado.
        const val WORK_NAME_PERIODIC = "sync_library_periodic"

        private fun networkConstraints() = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        fun enqueueImmediate(context: Context) {
            val request = OneTimeWorkRequestBuilder<SyncLibraryWorker>()
                .setConstraints(networkConstraints())
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(WORK_NAME_IMMEDIATE, ExistingWorkPolicy.KEEP, request)
        }

        /** Sync manual (S9): fuerza la reconciliación completa ignorando la ventana. */
        fun enqueueManual(context: Context) {
            val request = OneTimeWorkRequestBuilder<SyncLibraryWorker>()
                .setInputData(workDataOf(KEY_MANUAL_SYNC to true))
                .setConstraints(networkConstraints())
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(WORK_NAME_IMMEDIATE, ExistingWorkPolicy.REPLACE, request)
        }
    }
}

/** Ruta que toma una ejecución del worker (ver [decideSyncRoute]). */
internal enum class SyncRoute {
    /** Nada que hacer: aún dentro de la ventana de sincronización. */
    SKIP,

    /** Nunca hubo sync completo: barrido reanudando en el offset persistido. */
    FULL_SYNC,

    /** Ejecución debida o manual: barrido completo desde el offset 0 para reconciliar (S3). */
    RECONCILE_FULL
}

/** Ruta elegida y offset por el que debe empezar el barrido de álbumes. */
internal data class SyncDecision(val route: SyncRoute, val startOffset: Int)

/**
 * Decide la ruta de una ejecución del sync a partir de los sellos persistidos
 * y la ventana configurada en horas.
 *
 * Es una función pura de nivel superior, sin estado ni dependencias de
 * Android, para fijar la política con tests JVM sin levantar el worker:
 *
 *  - Sin sync previo (`lastSyncTimestamp <= 0`) y sin forzado manual:
 *    [SyncRoute.FULL_SYNC] reanudando en el offset persistido.
 *  - Con el flag manual: [SyncRoute.RECONCILE_FULL] desde 0, ignorando la
 *    ventana y el offset persistido.
 *  - Con sync previo y dentro de la ventana (`now - lastSyncTimestamp`
 *    menor que las horas configuradas): [SyncRoute.SKIP] — abrir la app
 *    no cuesta red.
 *  - Con sync previo y ventana vencida: [SyncRoute.RECONCILE_FULL]
 *    forzando `startOffset = 0` e ignorando el persistido, sin sondear al
 *    servidor: el `getIndexes(ifModifiedSince)` de Navidrome no refleja el
 *    reemplazo de archivos dentro de un álbum existente, así que ese probe
 *    no puede decidir si hace falta reconciliar. Empezar en 0 cumple la
 *    puerta de poda de T1 (`startOffset == 0` en `AlbumRepositoryImpl`) y
 *    el barrido ve la biblioteca entera antes de podar (S1, S3, S6, S7).
 */
internal fun decideSyncRoute(
    lastSyncTimestamp: Long,
    lastSyncOffset: Int,
    syncIntervalHours: Int,
    now: Long,
    manualSync: Boolean = false
): SyncDecision {
    if (manualSync) {
        return SyncDecision(SyncRoute.RECONCILE_FULL, startOffset = 0)
    }
    if (lastSyncTimestamp <= 0L) {
        return SyncDecision(SyncRoute.FULL_SYNC, startOffset = lastSyncOffset)
    }
    val syncIntervalMs =
        syncIntervalHours.coerceIn(1, 168).toLong() * 60L * 60L * 1000L
    if (now - lastSyncTimestamp < syncIntervalMs) {
        return SyncDecision(SyncRoute.SKIP, startOffset = lastSyncOffset)
    }
    return SyncDecision(SyncRoute.RECONCILE_FULL, startOffset = 0)
}

/**
 * Traduce un error de sincronización al resultado que WorkManager debe aplicar.
 *
 * Es una función pura de nivel superior, sin estado ni dependencias de Android, para
 * poder fijar la política de reintento con tests JVM: las credenciales rechazadas
 * (401/403) y el resto de errores HTTP no se reintentan; los fallos de transporte
 * (timeout, DNS, IO) y los desconocidos sí. Un fallo sin excepción también se
 * reintenta.
 */
internal fun classifySyncError(e: Throwable?): ListenableWorker.Result = when (e) {
    is HttpException if e.code() == 401 -> ListenableWorker.Result.failure()
    is HttpException if e.code() == 403 -> ListenableWorker.Result.failure()
    is SocketTimeoutException -> ListenableWorker.Result.retry()
    is UnknownHostException -> ListenableWorker.Result.retry()
    is HttpException -> ListenableWorker.Result.failure()
    else -> ListenableWorker.Result.retry()
}
