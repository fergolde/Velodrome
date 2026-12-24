package com.fergolde.velodrome.data.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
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
import java.util.concurrent.TimeUnit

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
            // Must run before any incremental decision: a server-side ID
            // migration wipes local data and zeroes the sync stamps, so the
            // full-sync path below picks the reset up in this same run.
            checkServerMigration()

            val forceFullSync = inputData.getBoolean(KEY_FORCE_FULL_SYNC, false)
            val lastSyncTimestamp = if (forceFullSync) {
                settingsRepository.setLastSyncTimestamp(0)
                settingsRepository.setLastSyncOffset(0)
                0L
            } else {
                settingsRepository.lastSyncTimestamp.first()
            }
            val lastSyncOffset = settingsRepository.lastSyncOffset.first()
            val now = System.currentTimeMillis()
            val lastServerCheckAt = if (lastSyncTimestamp > 0) {
                settingsRepository.lastServerCheckAt.first()
            } else {
                0L
            }

            // La decisión de ruta es pura ([decideSyncRoute]); aquí solo se
            // ejecuta lo que dicta. Con sync previo (ts > 0) y ventana vencida
            // toca sondear si el servidor cambió: sin cambios no hay trabajo
            // (vía rápida, solo se adelanta el sello del sondeo), y con cambios
            // se reconcilia la biblioteca completa desde el offset 0 en vez de
            // quedarse ciego a borrados y renombrados insertando los últimos 50
            // álbumes (S3). Empezar en 0 es lo que habilita la poda de T1.
            val initialDecision = decideSyncRoute(
                lastSyncTimestamp = lastSyncTimestamp,
                lastSyncOffset = lastSyncOffset,
                lastServerCheckAt = lastServerCheckAt,
                now = now,
                hasServerChanged = null
            )
            when (initialDecision.route) {
                SyncRoute.SKIP -> Result.success()

                SyncRoute.FULL_SYNC, SyncRoute.RECONCILE_FULL ->
                    runFullSync(initialDecision.startOffset)

                SyncRoute.PROBE_NEEDED -> {
                    // Un sondeo fallido se lee como «cambió» (la impl. ya devuelve
                    // true ante error; el worker no se fía de que siempre sea así):
                    // reconciliar de más es seguro, perderse un cambio no.
                    val hasChanges = runCatchingWithCancellation {
                        albumRepository.hasServerChangedSince(lastSyncTimestamp)
                    }.getOrDefault(true)

                    val decision = decideSyncRoute(
                        lastSyncTimestamp = lastSyncTimestamp,
                        lastSyncOffset = lastSyncOffset,
                        lastServerCheckAt = lastServerCheckAt,
                        now = now,
                        hasServerChanged = hasChanges
                    )
                    when (decision.route) {
                        SyncRoute.SKIP -> {
                            settingsRepository.setLastServerCheckAt(now)
                            Result.success()
                        }
                        SyncRoute.RECONCILE_FULL -> runFullSync(decision.startOffset)
                        // Inalcanzables tras el sondeo; se deja éxito sin trabajo
                        // antes que inventar una ruta.
                        SyncRoute.FULL_SYNC, SyncRoute.PROBE_NEEDED -> Result.success()
                    }
                }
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
     * queda en la última página procesada, sin reset a 0 ni sellos nuevos,
     * y la próxima ejecución reintenta — reanuda si nunca hubo sync, o
     * reconcilia desde 0 si el servidor había avisado de cambios (S3).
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

        // Barrido completo y exitoso: el offset vuelve a 0. Un reinicio desde
        // el offset persistido necesitaría la poda de T1, que exige empezar
        // en 0, y reconciliar desde ahí siempre es seguro.
        settingsRepository.setLastSyncOffset(0)
        settingsRepository.setLastSyncTimestamp(System.currentTimeMillis())
        settingsRepository.setLastServerCheckAt(System.currentTimeMillis())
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
        private const val KEY_FORCE_FULL_SYNC = "force_full_sync"

        const val WORK_NAME_IMMEDIATE = "sync_library_immediate"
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

        fun enqueuePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<SyncLibraryWorker>(24, TimeUnit.HOURS)
                .setInputData(workDataOf(KEY_FORCE_FULL_SYNC to true))
                .setConstraints(networkConstraints())
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(
                    WORK_NAME_PERIODIC,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request
                )
        }
    }
}

/** Hueco mínimo entre sondeos de «¿cambió el servidor?» (3 horas). */
internal const val SYNC_CHECK_INTERVAL_MS = 3L * 60 * 60 * 1000

/** Ruta que toma una ejecución del worker (ver [decideSyncRoute]). */
internal enum class SyncRoute {
    /** Nada que hacer: sin cambios, o aún dentro de la ventana de throttle. */
    SKIP,

    /** Nunca hubo sync completo: barrido reanudando en el offset persistido. */
    FULL_SYNC,

    /** Hay sync previo y toca sondear si el servidor cambió antes de decidir. */
    PROBE_NEEDED,

    /** El servidor cambió: barrido completo desde el offset 0 para reconciliar (S3). */
    RECONCILE_FULL
}

/** Ruta elegida y offset por el que debe empezar el barrido de álbumes. */
internal data class SyncDecision(val route: SyncRoute, val startOffset: Int)

/**
 * Decide la ruta de una ejecución del sync a partir de los sellos persistidos.
 *
 * Es una función pura de nivel superior, sin estado ni dependencias de
 * Android, para fijar la política con tests JVM sin levantar el worker:
 *
 *  - Sin sync previo (`lastSyncTimestamp <= 0`): [SyncRoute.FULL_SYNC]
 *    reanudando en el offset persistido (0 si la migración o el forzado lo
 *    resetearon). El worker no lee el sello de sondeo en este caso.
 *  - Con sync previo y dentro de la ventana de throttle: [SyncRoute.SKIP]
 *    sin sondear — abrir la app no cuesta red.
 *  - `hasServerChanged == null` significa «sondeo aún sin hacer»:
 *    [SyncRoute.PROBE_NEEDED]. El worker sondea y vuelve a llamar con el
 *    resultado (un fallo del sondeo llega como `true`).
 *  - Servidor sin cambios: [SyncRoute.SKIP] (vía rápida intacta).
 *  - Servidor con cambios: [SyncRoute.RECONCILE_FULL] forzando
 *    `startOffset = 0` e ignorando el persistido, para que la puerta de
 *    poda de T1 (`startOffset == 0` en `AlbumRepositoryImpl`) se cumpla y
 *    el barrido vea la biblioteca entera antes de podar (S1, S3, S6).
 */
internal fun decideSyncRoute(
    lastSyncTimestamp: Long,
    lastSyncOffset: Int,
    lastServerCheckAt: Long,
    now: Long,
    hasServerChanged: Boolean?,
    syncCheckIntervalMs: Long = SYNC_CHECK_INTERVAL_MS
): SyncDecision {
    if (lastSyncTimestamp <= 0L) {
        return SyncDecision(SyncRoute.FULL_SYNC, startOffset = lastSyncOffset)
    }
    if (now - lastServerCheckAt < syncCheckIntervalMs) {
        return SyncDecision(SyncRoute.SKIP, startOffset = lastSyncOffset)
    }
    return when (hasServerChanged) {
        null -> SyncDecision(SyncRoute.PROBE_NEEDED, startOffset = lastSyncOffset)
        false -> SyncDecision(SyncRoute.SKIP, startOffset = lastSyncOffset)
        true -> SyncDecision(SyncRoute.RECONCILE_FULL, startOffset = 0)
    }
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