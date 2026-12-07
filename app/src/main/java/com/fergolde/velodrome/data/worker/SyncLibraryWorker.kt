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
import com.fergolde.velodrome.data.local.datasource.LocalMusicDataSource
import com.fergolde.velodrome.data.local.mapper.toEntity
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
    private val localMusicDataSource: LocalMusicDataSource,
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

            if (lastSyncTimestamp > 0) {
                // Throttle: the lightweight "has server changed?" probe runs at most
                // once per SYNC_CHECK_INTERVAL_MS. Within the window, an app open
                // costs zero network. A failed probe leaves the stamp untouched so
                // it retries on the next open.
                val now = System.currentTimeMillis()
                val lastCheckAt = settingsRepository.lastServerCheckAt.first()
                if (now - lastCheckAt < SYNC_CHECK_INTERVAL_MS) {
                    return@withContext Result.success()
                }

                val hasChanges = albumRepository.hasServerChangedSince(lastSyncTimestamp)
                if (!hasChanges) {
                    settingsRepository.setLastServerCheckAt(now)
                    return@withContext Result.success()
                }

                val latestResult = albumRepository.getLatestAlbums(50)
                if (latestResult.isFailure) {
                    return@withContext classifySyncError(latestResult.exceptionOrNull())
                }

                val latestAlbums = latestResult.getOrNull() ?: emptyList()
                if (latestAlbums.isNotEmpty()) {
                    localMusicDataSource.insertAlbums(latestAlbums.map { it.toEntity() })
                }

                settingsRepository.setLastSyncTimestamp(System.currentTimeMillis())
                settingsRepository.setLastServerCheckAt(now)
                return@withContext Result.success()
            }

            // Artists and albums are independent tables/endpoints: fetch both
            // streams concurrently so the initial sync costs the slower stream
            // instead of the sum of both. Final stamps only land if BOTH succeed;
            // otherwise lastSyncTimestamp stays 0 and the next open retries the
            // full sync (re-upserting already-inserted rows is idempotent).
            coroutineScope {
                val artistsDeferred = async { artistRepository.syncArtistsFromServer() }
                val albumsDeferred = async {
                    albumRepository.syncAlbumsFromServer(
                        startOffset = lastSyncOffset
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

                settingsRepository.setLastSyncOffset(0)
                settingsRepository.setLastSyncTimestamp(System.currentTimeMillis())
                settingsRepository.setLastServerCheckAt(System.currentTimeMillis())
                Result.success()
            }

        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            classifySyncError(e)
        }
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
        /** Minimum gap between lightweight server-change probes (3 hours). */
        private const val SYNC_CHECK_INTERVAL_MS = 3L * 60 * 60 * 1000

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