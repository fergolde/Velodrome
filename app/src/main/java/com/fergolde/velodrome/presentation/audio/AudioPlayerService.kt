package com.fergolde.velodrome.presentation.audio

import android.app.PendingIntent
import android.content.Intent
import android.util.Log
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.fergolde.velodrome.MainActivity
import com.fergolde.velodrome.data.local.queue.QueueSnapshot
import com.fergolde.velodrome.data.local.queue.QueueSnapshotStore
import com.fergolde.velodrome.data.local.queue.toDomain
import com.fergolde.velodrome.domain.model.Track
import com.fergolde.velodrome.domain.repository.SettingsRepository
import com.fergolde.velodrome.domain.repository.TrackRepository
import com.fergolde.velodrome.util.CacheManager
import com.fergolde.velodrome.util.CredentialsManager
import com.fergolde.velodrome.util.LogSanitizer
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InterruptedIOException
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

/**
 * Servicio en primer plano para la reproducción de audio.
 * Se han ELIMINADO todas las llamadas estáticas a AudioPlayerManager para evitar fugas de memoria.
 */
@UnstableApi
@AndroidEntryPoint
class AudioPlayerService : MediaSessionService() {

    @Inject
    lateinit var cacheDataSourceFactory: CacheDataSource.Factory

    @Inject
    lateinit var scrobbleManager: ScrobbleManager

    @Inject
    lateinit var trackRepository: TrackRepository

    @Inject
    lateinit var settingsRepository: SettingsRepository

    @Inject
    lateinit var cacheManager: CacheManager

    @Inject
    lateinit var queueSnapshotStore: QueueSnapshotStore

    @Inject
    lateinit var credentialsManager: CredentialsManager

    private var equalizerEngine: EqualizerEngine? = null

    @Volatile
    private var eqEnabled = false

    private val serviceJob = SupervisorJob()

    /**
     * Red de seguridad del scope: pese a que la E/S de la cola ya pasa por
     * [runQueueIoGuarded], una corrutina que escape con excepción no debe
     * derribar el proceso (el servicio vive más que la UI).
     */
    private val serviceScope = CoroutineScope(
        serviceJob + Dispatchers.IO + CoroutineExceptionHandler { _, error ->
            Log.e(TAG, "serviceScope uncaught: ${LogSanitizer.sanitizeForLog(error)}")
        }
    )

    private var mediaSession: MediaSession? = null
    private var exoPlayer: ExoPlayer? = null
    private var bitmapLoader: NavidromeBitmapLoader? = null
    private val precacheRegistry = PrecacheRegistry()

    // Track currently being played (used to scrobble the previous track on transition)
    private var currentTrackId: String? = null
    private var currentDuration: Long = 0L


    override fun onCreate() {
        super.onCreate()

        val audioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()

        exoPlayer = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setMediaSourceFactory(
                androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(cacheDataSourceFactory)
            )
            .build()

        exoPlayer?.addAnalyticsListener(analyticsListener)
        exoPlayer?.addListener(playerListener)

        // EQ will be wired once the audio session id is reported by the player.
        observeEqualizerSettings()

        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val loader = NavidromeBitmapLoader(this)
        bitmapLoader = loader
        mediaSession = MediaSession.Builder(this, exoPlayer!!)
            .setSessionActivity(pendingIntent)
            .setId(SESSION_ID)
            .setCallback(sessionCallback)
            .setBitmapLoader(loader)
            .build()

        restoreQueueForExternalControl()
    }

    /**
     * Wires settings changes to the current [equalizerEngine]. Runs once in
     * onCreate; the engine instance itself is recreated on audio session changes.
     */
    private fun observeEqualizerSettings() {
        lifecycleScope.launch {
            settingsRepository.eqEnabled.collect { enabled ->
                eqEnabled = enabled
                equalizerEngine?.setEnabled(enabled)
                if (enabled) {
                    applyPresetForCurrentTrack()
                }
            }
        }
        lifecycleScope.launch {
            settingsRepository.bassBoostEnabled.collect { enabled ->
                equalizerEngine?.setBassBoostEnabled(enabled)
            }
        }
    }

    /**
     * Attaches the session audio effects (genre auto-preset EQ + optional bass
     * boost) to ExoPlayer's audio session and keeps them in sync with settings.
     * Best-effort: devices without effect support just stay silent.
     *
     * Called from [AnalyticsListener.onAudioSessionIdChanged] so the effects are recreated
     * whenever ExoPlayer acquires a new audio session (including after release).
     * A session id of 0 means the track has no audio output yet.
     */
    private fun setupEqualizer(audioSessionId: Int) {
        equalizerEngine?.release()
        equalizerEngine = null

        if (audioSessionId == 0) return

        val engine = EqualizerEngine(audioSessionId)
        equalizerEngine = engine
        engine.setEnabled(eqEnabled)
        // Read the persisted preference off the main thread: the first DataStore
        // read can touch disk and this callback runs on the playback looper.
        serviceScope.launch {
            val bassBoostEnabled = settingsRepository.bassBoostEnabled.first()
            if (equalizerEngine === engine) {
                engine.setBassBoostEnabled(bassBoostEnabled)
            }
        }
        if (eqEnabled) {
            applyPresetForCurrentTrack()
        }
    }

    private fun applyPresetForCurrentTrack() {
        // Main thread: capture the current item id before hopping to the IO
        // scope for the Room genre lookup.
        val trackId = exoPlayer?.currentMediaItem?.mediaId ?: return
        serviceScope.launch {
            equalizerEngine?.applyGenrePreset(genreForTrack(trackId))
        }
    }

    private suspend fun genreForTrack(trackId: String): String? =
        trackRepository.getGenreForTrack(trackId)

    // El sistema llama a este método cuando un MediaController (como el de AudioPlayerManager) intenta conectarse
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    /**
     * Callback explícito con split por confianza del controller.
     *
     * Los relojes/companions como Garmin Connect se conectan como controllers
     * NO confiables (no son el sistema, no tienen MEDIA_CONTENT_CONTROL). Darles
     * la sesión completa sin más habilita a CUALQUIER app instalada a leer la
     * cola y a empujar sus propios MediaItems al player, así que se les limita
     * a leer + controlar el transporte.
     *
     * El set de comandos se define explícitamente en vez de delegar al default
     * de Media3 porque el default es READ-ONLY: sin pause/next/prev el reloj
     * queda mudo, que es el bug que este callback vino a arreglar.
     */
    private val sessionCallback = object : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val trusted = controller.isTrusted
            Log.i(
                TAG,
                "Controller connect package=${controller.packageName} " +
                    "trusted=$trusted playerCommands=${exoPlayer?.availableCommands?.size()}"
            )
            // El set final se intersecta con lo que ExoPlayer expone, así que
            // sólo amplía; nunca otorga un comando que el player no soporta.
            val commands = if (trusted) {
                Player.Commands.Builder().addAllCommands().build()
            } else {
                Player.Commands.Builder().addAllReadOnlyCommands()
                    .apply { untrustedTransportCommands().forEach { add(it) } }
                    .build()
            }
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                .setAvailablePlayerCommands(commands)
                .build()
        }

        /**
         * Resumption en frío: el sistema (o un reloj) pide reproducir cuando el
         * proceso nació sin cola. Restaura el snapshot antes de responder para
         * que play/next/prev tengan sobre qué actuar.
         */
        override fun onPlaybackResumption(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            isPreload: Boolean
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            Log.i(TAG, "Playback resumption from=${controller.packageName}")
            val future = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            serviceScope.launch {
                try {
                    val items = withContext(Dispatchers.Main) {
                        val player = exoPlayer
                        if (player != null && player.mediaItemCount > 0) {
                            (0 until player.mediaItemCount).map { player.getMediaItemAt(it) } to
                                (player.currentMediaItemIndex to player.currentPosition)
                        } else {
                            null
                        }
                    }
                    if (items != null) {
                        val (mediaItems, indexToPos) = items
                        future.set(
                            MediaSession.MediaItemsWithStartPosition(
                                mediaItems, indexToPos.first, indexToPos.second
                            )
                        )
                        return@launch
                    }
                    val restored = loadResumptionMediaItems()
                    if (restored != null) {
                        withContext(Dispatchers.Main) {
                            val player = exoPlayer
                            if (player != null && player.mediaItemCount == 0) {
                                player.setMediaItems(
                                    restored.items, restored.startIndex, restored.startPositionMs
                                )
                                player.prepare()
                            }
                        }
                        future.set(
                            MediaSession.MediaItemsWithStartPosition(
                                restored.items, restored.startIndex, restored.startPositionMs
                            )
                        )
                    } else {
                        future.set(MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0))
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    // La causa puede traer la URL con u/t/s: se registra el mensaje saneado.
                    Log.w(TAG, "Resumption failed: ${LogSanitizer.sanitizeForLog(error)}")
                    future.setException(error)
                }
            }
            return future
        }
    }

    /**
     * Materializa la cola persistida al nacer el servicio (preparada, en pausa)
     * para que controles externos funcionen sin abrir antes la UI. El manager
     * reusa el mismo snapshot al primer toque, sin cambios visibles.
     */
    private fun restoreQueueForExternalControl() {
        lifecycleScope.launch {
            val player = exoPlayer ?: return@launch
            if (player.mediaItemCount > 0) return@launch
            val restored = withContext(Dispatchers.IO) { loadResumptionMediaItems() } ?: return@launch
            if (player.mediaItemCount == 0) {
                player.setMediaItems(restored.items, restored.startIndex, restored.startPositionMs)
                player.prepare()
            }
        }
    }

    private suspend fun loadResumptionMediaItems(): ResumptionMediaItems? {
        // Único punto de lectura del snapshot: un disco caído se traga aquí y
        // ambas rutas (arranque del servicio y resumption) siguen sin cola.
        val snapshot = runQueueIoGuarded("load") { queueSnapshotStore.load() } ?: return null
        val plan = computeResumptionPlan(snapshot, playerHasItems = false) ?: return null
        val items = plan.tracks.map { buildMediaItem(it) }
        if (items.isEmpty()) return null
        return ResumptionMediaItems(items, plan.startIndex, plan.startPositionMs)
    }

    private fun buildMediaItem(track: Track): MediaItem {
        val streamUrl = credentialsManager.getStreamUrl(track.id)
        val coverUrl = track.coverArtId?.let { credentialsManager.getCoverArtBaseUrl(it, 400) }
        return MediaItem.Builder().setMediaId(track.id).setUri(streamUrl)
            .setMediaMetadata(
                MediaMetadata.Builder().setTitle(track.title).setArtist(track.artistName)
                    .setAlbumTitle(track.albumName)
                    .apply { coverUrl?.let { setArtworkUri(it.toUri()) } }.build()
            ).build()
    }

    override fun onDestroy() {
        mediaSession?.run {
            player.removeListener(playerListener)
            player.release()
            release()
            mediaSession = null
        }
        exoPlayer = null
        precacheRegistry.cancelAll()
        bitmapLoader?.release()
        serviceJob.cancel()
        equalizerEngine?.release()
        equalizerEngine = null
        super.onDestroy()
    }

    /**
     * Listener interno del reproductor.
     * NOTA: Se han eliminado las llamadas a AudioPlayerManager.onXXX.
     * El AudioPlayerManager recibirá estas actualizaciones automáticamente a través de su MediaController.
     */
    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val previousTrackId = currentTrackId
            val previousDuration = currentDuration

            mediaItem?.let {
                currentTrackId = it.mediaId
                currentDuration = exoPlayer?.duration?.takeIf { d -> d > 0 } ?: 0L
                if (eqEnabled) applyPresetForCurrentTrack()
            }

            // Fin natural de pista (auto-avance o repeat-one): marcar la anterior
            // como reproducida. Un salto manual (SEEK) no acredita la anterior.
            if ((reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) &&
                previousTrackId != null && previousDuration > 0
            ) {
                scrobbleManager.markTrackPlayed(previousTrackId)
            }

            precacheNextTrack()
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            precacheNextTrack()
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            precacheNextTrack()
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            precacheNextTrack()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_READY -> {
                    // Duración real disponible solo al estar listo para reproducir.
                    exoPlayer?.duration?.takeIf { it > 0 }?.let { currentDuration = it }
                }
                Player.STATE_ENDED -> {
                    // Playlist terminada sin transición posterior: marcar la última.
                    val trackId = currentTrackId
                    if (trackId != null && currentDuration > 0) {
                        scrobbleManager.markTrackPlayed(trackId)
                    }
                }
                else -> Unit
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val trackId = exoPlayer?.currentMediaItem?.mediaId ?: "unknown"
            // La causa del fallo (fuente HTTP) trae la URL con u/t/s: mensaje saneado.
            Log.e(
                TAG,
                "Playback failed track=$trackId code=${error.errorCodeName}: " +
                    LogSanitizer.sanitizeForLog(error)
            )
        }
    }

    private fun precacheNextTrack() {
        val player = exoPlayer ?: return
        // Con shuffle el siguiente tema no es currentIndex + 1: manda
        // nextMediaItemIndex de Media3. Sin siguiente (INDEX_UNSET o fuera de
        // rango) no queda nada que precachear: se cancela todo lo en curso.
        val nextIndex = precacheTargetIndex(
            player.currentMediaItemIndex,
            player.nextMediaItemIndex,
            player.mediaItemCount
        )
        if (nextIndex == null) {
            precacheRegistry.cancelAll()
            return
        }

        val mediaItem = player.getMediaItemAt(nextIndex)
        val uri = mediaItem.localConfiguration?.uri ?: return
        val trackId = mediaItem.mediaId

        // Cancel any precache that is no longer for the upcoming track.
        precacheRegistry.retainOnly(trackId)

        if (precacheRegistry.isActive(trackId)) return

        // Registro síncrono: el job nace LAZY y se registra antes de arrancar,
        // para que el dedupe por isActive sea fiable y un job rapidísimo no
        // ejecute su finally antes de estar registrado.
        lateinit var handle: PrecacheRegistry.Handle
        val job = serviceScope.launch(start = CoroutineStart.LAZY) {
            try {
                // Skip tracks that are already fully cached: CacheWriter would
                // resolve spans and download nothing, pure churn per event.
                val expectedSize = trackRepository.getTrackSizeBytes(trackId)
                if (cacheManager.isTrackFullyCached(trackId, expectedSize)) return@launch
                // Near the quota a new download would only evict other tracks'
                // LRU spans for marginal benefit.
                if (cacheManager.isAtOrAboveQuota(PRECACHE_QUOTA_FRACTION)) return@launch
                repeat(PRECACHE_ATTEMPTS) { attempt ->
                    try {
                        val dataSource = cacheDataSourceFactory.createDataSourceForDownloading()
                        val writer = CacheWriter(
                            dataSource,
                            DataSpec.Builder().setUri(uri).build(),
                            null,
                            null
                        )
                        // Un writer por intento: el hook apunta al writer de
                        // ESTE intento, así cancelarlo sí detiene su cache().
                        // writer.cancel() no cierra el data source: activa una
                        // bandera que cache() revisa entre lecturas y entonces
                        // lanza InterruptedIOException (una lectura de red ya
                        // bloqueada puede tardar en volver).
                        precacheRegistry.updateCancelLoad(handle) { writer.cancel() }
                        currentCoroutineContext().ensureActive()
                        writer.cache()
                        return@launch
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: InterruptedIOException) {
                        // Salida normal de un precache cancelado: job.cancel()
                        // ya corrió antes que writer.cancel(), así que
                        // ensureActive() lo convierte en CancellationException
                        // y nunca llega al Log.w de abajo ni reintenta.
                        currentCoroutineContext().ensureActive()
                        if (attempt == PRECACHE_ATTEMPTS - 1) {
                            throw error
                        }
                        delay((PRECACHE_RETRY_DELAY_MS * (attempt + 1)).milliseconds)
                    } catch (error: Exception) {
                        // Si el job se canceló mientras tanto, no reintentar.
                        currentCoroutineContext().ensureActive()
                        if (attempt == PRECACHE_ATTEMPTS - 1) {
                            throw error
                        }
                        delay((PRECACHE_RETRY_DELAY_MS * (attempt + 1)).milliseconds)
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(
                    TAG,
                    "Precache failed track=$trackId: ${LogSanitizer.sanitizeForLog(error)}"
                )
            } finally {
                precacheRegistry.removeIfSame(handle)
            }
        }
        handle = precacheRegistry.register(trackId, job)
        job.start()
    }

    /**
     * AnalyticsListener para notificar "now playing" al scrobbler.
     * Room is intentionally NOT written here: synced library tracks already
     * live in the tracks table with real album/genre data, and server-only
     * tracks (radio top-ups, search) stream fine without a row — a metadata
     * placeholder here used to pollute the table with albumId="" rows and
     * full-URL coverArtIds that broke the EQ genre lookup and artwork.
     */
    private val analyticsListener = object : AnalyticsListener {
        override fun onMediaItemTransition(
            eventTime: AnalyticsListener.EventTime,
            mediaItem: MediaItem?,
            reason: Int
        ) {
            mediaItem?.let {
                val trackId = it.mediaId
                scrobbleManager.onTrackChanged()
                scrobbleManager.sendNowPlaying(trackId)
            }
        }

        override fun onAudioSessionIdChanged(
            eventTime: AnalyticsListener.EventTime,
            audioSessionId: Int
        ) {
            setupEqualizer(audioSessionId)
        }
    }

    companion object {
        private const val TAG = "AudioPlayerService"
        private const val SESSION_ID = "velodrome-playback"
        private const val PRECACHE_ATTEMPTS = 3
        private const val PRECACHE_RETRY_DELAY_MS = 500L
        private const val PRECACHE_QUOTA_FRACTION = 0.9
    }
}

/** Plan puro de resumption: sin tipos Media3 para seguir testeable en JVM. */
internal data class ResumptionPlan(
    val tracks: List<Track>,
    val startIndex: Int,
    val startPositionMs: Long
)

internal data class ResumptionMediaItems(
    val items: List<MediaItem>,
    val startIndex: Int,
    val startPositionMs: Long
)

/**
 * Decide desde qué snapshot retomar. Null = nada que restaurar (el player ya
 * tiene cola o no hay snapshot útil); el llamador deja todo como está.
 */
internal fun computeResumptionPlan(snapshot: QueueSnapshot?, playerHasItems: Boolean): ResumptionPlan? {
    if (playerHasItems) return null
    if (snapshot == null || snapshot.tracks.isEmpty()) return null
    val tracks = snapshot.tracks.map { it.toDomain() }
    val index = snapshot.currentIndex.coerceIn(0, tracks.lastIndex)
    return ResumptionPlan(tracks, index, snapshot.positionMs.coerceAtLeast(0L))
}

/**
 * Comandos que un controller NO confiable (reloj/companion app) puede emitir
 * sobre la sesión.
 *
 * Función pura aparte del service para poder testearla en JVM sin levantar
 * Media3. Read-only + transporte: el reloj reproduce y salta, pero no puede
 * inyectar ni reemplazar MediaItems.
 *
 * `COMMAND_SET_MEDIA_ITEM` y `COMMAND_CHANGE_MEDIA_ITEMS` quedan fuera a
 * propósito: permiten a cualquier app instalada empujar una URI arbitraria al
 * player, que saldría por el OkHttp compartido.
 */
internal fun untrustedTransportCommands(): IntArray = intArrayOf(
    Player.COMMAND_PLAY_PAUSE,
    Player.COMMAND_PREPARE,
    Player.COMMAND_STOP,
    Player.COMMAND_SEEK_TO_DEFAULT_POSITION,
    Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
    Player.COMMAND_SEEK_TO_PREVIOUS,
    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
    Player.COMMAND_SEEK_TO_NEXT
)
