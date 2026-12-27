package com.fergolde.velodrome.presentation.audio

import android.util.Log
import com.fergolde.velodrome.data.remote.runCatchingWithCancellation
import com.fergolde.velodrome.di.IoDispatcher
import com.fergolde.velodrome.domain.model.Track
import com.fergolde.velodrome.domain.repository.TrackWithGenre
import com.fergolde.velodrome.domain.usecase.AlbumUseCases
import com.fergolde.velodrome.domain.usecase.TrackUseCases
import com.fergolde.velodrome.presentation.player.PlayerManager
import com.fergolde.velodrome.util.LogSanitizer
import com.fergolde.velodrome.util.ServerDataResetNotifier
import kotlinx.coroutines.*
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds

sealed class RadioContext {
    object Random : RadioContext()
    data class GenreAndYear(val genres: List<String>, val fromYear: Int?, val toYear: Int?) : RadioContext()

    /** Instant mix seeded by a track's features (genre/artist). */
    data class Song(val seedTrackId: String) : RadioContext()

    /** Artist radio: dense start on the artist, opens toward taste affinities. */
    data class Artist(val artistName: String) : RadioContext()
}

/** Local candidate with its resolved album genre (null when untagged). */
internal data class SmartItem(val track: Track, val genre: String?)

/**
 * Weighted random pick using the taste profile's genre weights as multipliers.
 * Pure so selection math stays unit-testable.
 */
internal fun weightedPickByGenre(
    items: List<SmartItem>,
    genreWeights: Map<String, Int>,
    roll: Double = Random.nextDouble()
): SmartItem? {
    if (items.isEmpty()) return null
    val weights = items.map { item ->
        1.0 + ((genreWeights[item.genre]?.toDouble() ?: 0.0) * GENRE_WEIGHT_MULTIPLIER)
    }
    val total = weights.sum()
    var target = roll * total
    weights.forEachIndexed { i, w ->
        target -= w
        if (target <= 0) return items[i]
    }
    return items.last()
}

private const val GENRE_WEIGHT_MULTIPLIER = 2.0

@Singleton
class SmartRadioEngine @Inject constructor(
    private val trackUseCases: TrackUseCases,
    private val playerManager: PlayerManager,
    private val albumUseCases: AlbumUseCases,
    private val serverDataResetNotifier: ServerDataResetNotifier,
    @IoDispatcher ioDispatcher: CoroutineDispatcher
) {
    private val engineScope = CoroutineScope(SupervisorJob() + ioDispatcher)

    /**
     * All engine state is confined to this serial dispatcher: mutations can no
     * longer race with stopRadio() (which used to run inline on Main) and the
     * check-then-act in refillPool is safe because a limitedParallelism(1)
     * dispatcher never runs two statements in parallel.
     */
    private val radioDispatcher = ioDispatcher.limitedParallelism(1)

    /** Active session job; cancelled whenever a new radio supersedes or stops it. */
    private var engineJob: Job? = null

    /** Bumped on every start/stop so stale load-more callbacks become no-ops. */
    @Volatile
    private var sessionGen = 0L

    private var currentContext: RadioContext? = null
    private val pool = mutableListOf<Track>()
    private val sessionPlayedIds = mutableSetOf<String>()
    private var isRefilling = false
    @Volatile
    private var isLoadingMore = false
    private val recentArtists = ArrayDeque<String>(2)

    // ── Smart contexts (Song / Artist) ──────────────────────────────────────
    private var corePool = mutableListOf<SmartItem>()
    private var explorePool = mutableListOf<SmartItem>()
    private var explorationBias = ARTIST_EXPLORE_START

    // Copias de solo lectura de los pools para las pruebas del motor: el
    // estado interno sigue siendo privado y confinado al dispatcher serial.
    internal val corePoolSnapshot: List<SmartItem> get() = corePool.toList()
    internal val explorePoolSnapshot: List<SmartItem> get() = explorePool.toList()
    internal val sessionPlayedIdsSnapshot: Set<String> get() = sessionPlayedIds.toSet()

    /** Set for Song seeds: the seed itself always opens the mix. */
    private var smartSeedTrack: Track? = null

    init {
        engineScope.launch(radioDispatcher) {
            serverDataResetNotifier.epoch.collect { epoch ->
                if (epoch > 0) invalidateAfterServerReset()
            }
        }
    }

    /**
     * A server-side ID migration invalidates any running session, keyed by
     * server IDs. Runs on the confined radio dispatcher so it cannot race
     * with a pool build.
     */
    private fun invalidateAfterServerReset() {
        sessionGen++
        engineJob?.cancel()
        playerManager.setLoadMoreCallback { }
        clearRadioState(context = null)
    }

    /** Removes and returns a random element, or null when empty. */
    private fun <T> MutableList<T>.removeRandomOrNull(): T? =
        if (isEmpty()) null else removeAt(Random.nextInt(size))

    /**
     * Records a played track id. The set is insertion-ordered and capped so a
     * marathon session cannot grow it without bound; past the cap the oldest
     * ids are forgotten (re-picks become possible again, which beats unbounded
     * memory).
     */
    internal fun rememberPlayedTrack(id: String) {
        sessionPlayedIds.add(id)
        while (sessionPlayedIds.size > MAX_SESSION_PLAYED_IDS) {
            sessionPlayedIds.remove(sessionPlayedIds.first())
        }
    }

    @Volatile
    private var tasteProfile: TasteProfile? = null
    private var tasteProfileAt = 0L

    /**
     * Detiene cualquier radio activa: limpia estado y desactiva el auto-extendido
     * para que una reproducción normal (álbum, etc.) no se "contamine".
     * El perfil de gusto se conserva entre radios (cache de 24 h).
     *
     * The load-more callback is detached immediately (Main-safe); the state
     * clear runs on the confined dispatcher, cancelling any in-flight session.
     */
    fun stopRadio() {
        sessionGen++
        engineJob?.cancel()
        playerManager.setLoadMoreCallback { }
        engineScope.launch(radioDispatcher) {
            clearRadioState(context = null)
        }
    }

    fun startRadio(context: RadioContext) {
        sessionGen++
        engineJob?.cancel()
        engineJob = engineScope.launch(radioDispatcher) {
            clearRadioState(context)

            refillPool()

            val currentPlaylist = playerManager.playlist.value
            if (currentPlaylist.isNotEmpty()) {
                val lastTwo = currentPlaylist.takeLast(2)
                lastTwo.forEach { recentArtists.addLast(it.artistName) }
            }

            // Product rule: the seed always opens the mix.
            // - Song seed: that exact track plays first.
            // - Artist seed: a random track by the artist plays first.
            val initialTracks = mutableListOf<Track>()
            when (val ctx = currentContext) {
                is RadioContext.Song -> smartSeedTrack?.let { seed ->
                    smartSeedTrack = null
                    initialTracks.add(seed)
                    rememberPlayedTrack(seed.id)
                    recentArtists.addLast(seed.artistName)
                    if (recentArtists.size > 2) recentArtists.removeFirst()
                }
                is RadioContext.Artist -> (corePool.removeRandomOrNull()
                    ?: explorePool.removeRandomOrNull())?.let { item ->
                    initialTracks.add(item.track)
                    rememberPlayedTrack(item.track.id)
                    recentArtists.addLast(item.track.artistName)
                    if (recentArtists.size > 2) recentArtists.removeFirst()
                }
                else -> {}
            }
            initialTracks.addAll(pickNext(count = 10 - initialTracks.size))
            if (initialTracks.isNotEmpty()) {
                withContext(Dispatchers.Main) {
                    playerManager.setPlaylist(initialTracks, startPlaying = true)
                    playerManager.setLoadMoreCallback { onLoadMoreRequested() }
                }
            }
        }
    }

    private fun clearRadioState(context: RadioContext?) {
        currentContext = context
        pool.clear()
        corePool.clear()
        explorePool.clear()
        explorationBias = ARTIST_EXPLORE_START
        smartSeedTrack = null
        sessionPlayedIds.clear()
        recentArtists.clear()
        isRefilling = false
    }

    private fun onLoadMoreRequested() {
        val gen = sessionGen
        if (isLoadingMore) return
        isLoadingMore = true
        engineScope.launch(radioDispatcher) {
            try {
                // A callback from a superseded or stopped session must not append
                // tracks over a newer playlist.
                if (gen != sessionGen || currentContext == null) return@launch
                refillPool()
                val nextTracks = pickNext(10)
                if (nextTracks.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        playerManager.appendToPlaylist(nextTracks)
                    }
                }
            } finally {
                isLoadingMore = false
            }
        }
    }

    private suspend fun refillPool() {
        if (isRefilling) return
        isRefilling = true

        try {
            val ctx = currentContext ?: return

            when (ctx) {
                is RadioContext.Random -> refillLegacy { trackUseCases.getRandomSongs(size = 50) }
                is RadioContext.GenreAndYear -> refillGenreAndYear(ctx)
                is RadioContext.Song -> buildSongPools(ctx.seedTrackId)
                is RadioContext.Artist -> buildArtistPools(ctx.artistName)
            }
        } finally {
            isRefilling = false
        }
    }

    // ── Legacy contexts (unchanged behavior) ─────────────────────────────────

    private suspend fun refillLegacy(request: suspend () -> Result<List<Track>>) {
        val newSongs = fetchWithRetry(request)
        appendLegacy(newSongs)
    }

    private suspend fun refillGenreAndYear(ctx: RadioContext.GenreAndYear) {
        val songs = mutableListOf<Track>()
        if (ctx.genres.isEmpty()) {
            songs.addAll(fetchWithRetry { trackUseCases.getRandomSongs(size = 50, fromYear = ctx.fromYear, toYear = ctx.toYear) })
        } else if (ctx.genres.size == 1) {
            songs.addAll(fetchWithRetry { trackUseCases.getRandomSongs(size = 50, genre = ctx.genres.first(), fromYear = ctx.fromYear, toYear = ctx.toYear) })
        } else {
            val limitPerGenre = 50 / ctx.genres.size
            coroutineScope {
                val deferreds = ctx.genres.map { genre ->
                    async {
                        fetchWithRetry {
                            trackUseCases.getRandomSongs(size = limitPerGenre, genre = genre, fromYear = ctx.fromYear, toYear = ctx.toYear)
                        }
                    }
                }
                deferreds.awaitAll().forEach { songs.addAll(it) }
            }
        }
        appendLegacy(songs.shuffled())
    }

    private fun appendLegacy(newSongs: List<Track>) {
        val existingPoolIds = pool.map { it.id }.toSet()
        val newFiltered = newSongs
            .filter { it.id !in existingPoolIds && it.id !in sessionPlayedIds }

        if (newFiltered.isNotEmpty()) {
            pool.addAll(newFiltered)
        } else if (newSongs.isNotEmpty()) {
            pool.addAll(newSongs)
        }
    }

    // ── Smart contexts ────────────────────────────────────────────────────────

    /**
     * Pools de la radio por canción desde muestras SQL acotadas (punto 12),
     * en vez de la biblioteca completa: la semilla se resuelve con una sola
     * consulta y su género con la lectura local existente. Si la muestra
     * sale entera ya reproducida se pide otra (reintentos acotados) y, si
     * ambos pools acaban vacíos, se rescata del servidor.
     */
    internal suspend fun buildSongPools(seedTrackId: String) {
        val seed = trackUseCases.getLocalTrackById(seedTrackId)
        if (seed == null) {
            // Seed not resolvable locally: fall back to server random discovery.
            topUpExploreFromServer(force = true)
            return
        }
        val genre = trackUseCases.getGenreForTrack(seedTrackId)
        smartSeedTrack = seed
        val excluded = baselineExclusions() + seed.id
        val core = sampleFiltered(excluded) {
            trackUseCases.sampleSongCore(seed.id, seed.artistName, genre, POOL_SAMPLE_SIZE)
        }
        val explore = sampleFiltered(excluded + core.map { it.track.id }) {
            trackUseCases.sampleSongExplore(seed.id, seed.artistName, genre, POOL_SAMPLE_SIZE)
        }
        replaceSmartPools(core.shuffled(), explore.shuffled())
        if (corePool.isEmpty() && explorePool.isEmpty()) {
            topUpExploreFromServer(force = true)
        }
    }

    /** Pools de la radio por artista, con el mismo muestreo acotado. */
    internal suspend fun buildArtistPools(artistName: String) {
        val excluded = baselineExclusions()
        val core = sampleFiltered(excluded) {
            trackUseCases.sampleArtistCore(artistName, POOL_SAMPLE_SIZE)
        }
        val explore = sampleFiltered(excluded + core.map { it.track.id }) {
            trackUseCases.sampleArtistExplore(artistName, POOL_SAMPLE_SIZE)
        }
        replaceSmartPools(core.shuffled(), explore.shuffled())
        if (corePool.isEmpty() && explorePool.isEmpty()) {
            topUpExploreFromServer(force = true)
        }
    }

    /**
     * Lo que nunca debe reentrar en un pool recién muestreado: lo ya sonado
     * en la sesión y lo que ya ocupaba los pools vigentes al reconstruirlos.
     */
    private fun baselineExclusions(): Set<String> =
        sessionPlayedIds + (corePool + explorePool).map { it.track.id }

    /**
     * Filtra una muestra contra lo ya reproducido y, si queda vacía, pide
     * otra hasta agotar los reintentos acotados: con muestras de 300 y un
     * historial de sesión largo es posible que toda la muestra haya sonado
     * aunque queden temas locales sin reproducir.
     */
    private suspend fun sampleFiltered(
        excludedIds: Set<String>,
        request: suspend () -> List<TrackWithGenre>
    ): List<SmartItem> {
        repeat(MAX_SAMPLE_ATTEMPTS) {
            val filtered = request()
                .filter { it.track.id !in excludedIds }
                .distinctBy { it.track.id }
                .map { SmartItem(it.track, it.genre) }
            if (filtered.isNotEmpty()) return filtered
        }
        return emptyList()
    }

    private fun replaceSmartPools(core: List<SmartItem>, explore: List<SmartItem>) {
        corePool = core.toMutableList()
        explorePool = explore.toMutableList()
    }

    /**
     * Exploration fuel: server random songs keep the discovery side alive once
     * the local neighborhood is exhausted.
     */
    internal suspend fun topUpExploreFromServer(force: Boolean) {
        if (!force && explorePool.size >= EXPLORE_TOPUP_THRESHOLD) return
        val fresh = fetchWithRetry { trackUseCases.getRandomSongs(size = 30) }
        val existing = (corePool + explorePool).map { it.track.id }.toSet() + sessionPlayedIds
        for (track in fresh) {
            if (track.id !in existing) {
                explorePool += SmartItem(track, trackUseCases.getGenreForTrack(track.id))
            }
        }
    }

    private suspend fun loadTasteProfile(): TasteProfile? {
        tasteProfile?.let {
            if (System.currentTimeMillis() - tasteProfileAt < PROFILE_TTL_MS) return it
        }
        val fresh = runCatchingWithCancellation {
            // The two server lists are independent: fetch them concurrently so
            // the profile costs max(latency) instead of their sum.
            coroutineScope {
                val frequentDeferred = async { albumUseCases.getTopAlbums(PROFILE_SIZE) }
                val recentDeferred = async { albumUseCases.getRecentlyPlayedAlbums(PROFILE_SIZE) }
                TasteProfileBuilder.fromServerLists(
                    frequent = frequentDeferred.await().getOrDefault(emptyList()),
                    recent = recentDeferred.await().getOrDefault(emptyList())
                )
            }
        }.getOrNull()
        if (fresh != null) {
            tasteProfile = fresh
            tasteProfileAt = System.currentTimeMillis()
        }
        return tasteProfile // stale profile beats none when the refresh fails
    }

    // ── Selection ────────────────────────────────────────────────────────────

    private suspend fun pickNext(count: Int): List<Track> {
        return when (currentContext) {
            is RadioContext.Song, is RadioContext.Artist -> pickSmart(count)
            else -> pickLegacy(count)
        }
    }

    private fun pickLegacy(count: Int): List<Track> {
        val selected = mutableListOf<Track>()

        val currentPlaylist = playerManager.playlist.value
        if (recentArtists.isEmpty() && currentPlaylist.isNotEmpty()) {
            currentPlaylist.takeLast(2).forEach { recentArtists.addLast(it.artistName) }
        }

        for (i in 0 until count) {
            if (pool.isEmpty()) break

            val candidates = pool.filter { it.artistName !in recentArtists }
            val chosen = if (candidates.isNotEmpty()) candidates.random() else pool.random()

            pool.remove(chosen)
            rememberPlayedTrack(chosen.id)
            selected.add(chosen)

            recentArtists.addLast(chosen.artistName)
            if (recentArtists.size > 2) recentArtists.removeFirst()
        }
        return selected
    }

    /**
     * Smart picking:
     * - Song seeds draw ~60% core (same genre / same artist) and ~40% exploration.
     * - Artist seeds start dense (~80% artist) and open up batch by batch until
     *   exploration reaches 50%.
     * - Exploration picks are weighted by the cross-device taste profile.
     */
    private suspend fun pickSmart(count: Int): List<Track> {
        val selected = mutableListOf<Track>()
        val profile = loadTasteProfile()

        repeat(count) {
            if (corePool.isEmpty() && explorePool.isEmpty()) return selected

            val wantCore = when (val ctx = currentContext) {
                is RadioContext.Artist -> {
                    val useCore = Random.nextDouble() > explorationBias
                    explorationBias = (explorationBias + ARTIST_EXPLORE_RAMP)
                        .coerceAtMost(ARTIST_EXPLORE_MAX)
                    useCore
                }
                else -> Random.nextDouble() < SONG_CORE_PROBABILITY
            }

            val primary = if (wantCore) corePool else explorePool
            val secondary = if (wantCore) explorePool else corePool
            val source = primary.ifEmpty { secondary }.ifEmpty { return selected }

            val candidates = source.filter { it.track.artistName !in recentArtists }
            val bucket = candidates.ifEmpty { source }
            val chosen = if (source === explorePool) {
                weightedPickByGenre(bucket, profile?.genreWeights ?: emptyMap())
                    ?: bucket.random()
            } else {
                bucket.random()
            }

            source.remove(chosen)
            rememberPlayedTrack(chosen.track.id)
            selected.add(chosen.track)

            recentArtists.addLast(chosen.track.artistName)
            if (recentArtists.size > 2) recentArtists.removeFirst()
        }

        // Keep exploration fueled for future batches.
        topUpExploreFromServer(force = false)

        return selected
    }

    private suspend fun fetchWithRetry(
        request: suspend () -> Result<List<Track>>
    ): List<Track> {
        repeat(MAX_FETCH_ATTEMPTS) { attempt ->
            val result = try {
                request()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Result.failure(error)
            }

            if (result.isSuccess) {
                return result.getOrDefault(emptyList())
            }

            if (attempt == MAX_FETCH_ATTEMPTS - 1) {
                val failure = result.exceptionOrNull()
                // El mensaje del error de red arrastra la URL con u/t/s: se registra saneado.
                Log.w(TAG, "Track fetch failed after retries: ${LogSanitizer.sanitizeForLog(failure)}")
            } else {
                delay((RETRY_DELAY_MS * (attempt + 1)).milliseconds)
            }
        }
        return emptyList()
    }

    private companion object {
        const val MAX_FETCH_ATTEMPTS = 3
        const val RETRY_DELAY_MS = 500L
        const val TAG = "SmartRadioEngine"

        const val SONG_CORE_PROBABILITY = 0.6
        const val ARTIST_EXPLORE_START = 0.2   // dense artist start
        const val ARTIST_EXPLORE_MAX = 0.5
        const val ARTIST_EXPLORE_RAMP = 0.05   // per picked track
        const val EXPLORE_TOPUP_THRESHOLD = 10
        const val POOL_SAMPLE_SIZE = 300
        const val MAX_SAMPLE_ATTEMPTS = 3
        const val MAX_SESSION_PLAYED_IDS = 500
        const val PROFILE_SIZE = 50
        const val PROFILE_TTL_MS = 24L * 60 * 60 * 1000
    }
}
