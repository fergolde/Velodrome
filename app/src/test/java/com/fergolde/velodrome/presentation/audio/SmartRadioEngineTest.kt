package com.fergolde.velodrome.presentation.audio

import com.fergolde.velodrome.domain.model.Track
import com.fergolde.velodrome.domain.repository.TrackRepository
import com.fergolde.velodrome.domain.repository.TrackWithGenre
import com.fergolde.velodrome.domain.usecase.AlbumUseCases
import com.fergolde.velodrome.domain.usecase.GetAllLocalTracksUseCase
import com.fergolde.velodrome.domain.usecase.GetOfflineTracksUseCase
import com.fergolde.velodrome.domain.usecase.GetRandomSongsUseCase
import com.fergolde.velodrome.domain.usecase.GetTopGlobalTracksUseCase
import com.fergolde.velodrome.domain.usecase.GetTracksForAlbumIdsUseCase
import com.fergolde.velodrome.domain.usecase.GatherArtistTracksUseCase
import com.fergolde.velodrome.domain.usecase.ObserveTracksByAlbumUseCase
import com.fergolde.velodrome.domain.usecase.SearchRemoteTracksUseCase
import com.fergolde.velodrome.domain.usecase.SyncTracksForAlbumUseCase
import com.fergolde.velodrome.domain.usecase.TrackUseCases
import com.fergolde.velodrome.presentation.player.PlayerManager
import com.fergolde.velodrome.util.ServerDataResetNotifier
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Pools de la radio inteligente construidos desde muestras SQL acotadas
 * (punto 12): sin cargar la biblioteca completa y sin repetir lo ya sonado
 * en la sesión, ni siquiera en recargas posteriores.
 */
class SmartRadioEngineTest {

    private val repository: TrackRepository = mockk()
    private val playerManager: PlayerManager = mockk(relaxed = true)
    private val albumUseCases: AlbumUseCases = mockk(relaxed = true)

    private val trackUseCases = TrackUseCases(
        observeTracksByAlbum = ObserveTracksByAlbumUseCase(repository),
        syncTracksForAlbum = SyncTracksForAlbumUseCase(repository),
        getRandomSongs = GetRandomSongsUseCase(repository),
        searchRemoteTracks = SearchRemoteTracksUseCase(repository),
        getOfflineTracks = GetOfflineTracksUseCase(repository),
        getTopGlobalTracks = GetTopGlobalTracksUseCase(repository),
        getAllLocalTracks = GetAllLocalTracksUseCase(repository),
        getTracksForAlbumIds = GetTracksForAlbumIdsUseCase(repository),
        gatherArtistTracks = GatherArtistTracksUseCase(repository)
    )

    private fun track(id: String, artistName: String = "SeedArtist", albumId: String = "album-$id") = Track(
        id = id,
        albumId = albumId,
        albumName = "Album $id",
        artistName = artistName,
        title = "Title $id",
        durationSec = 180,
        sizeBytes = 1000L,
        trackNumber = 1
    )

    private fun sampled(id: String, genre: String?, artistName: String = "SeedArtist") =
        TrackWithGenre(track(id, artistName = artistName), genre)

    private fun seedTrack() = track("seed", artistName = "SeedArtist")

    @Test(timeout = 10_000)
    fun buildSongPools_usesBoundedSamples_neverWholeLibrary() = runTest {
        val engine = SmartRadioEngine(
            trackUseCases, playerManager, albumUseCases, ServerDataResetNotifier(),
            StandardTestDispatcher(testScheduler)
        )
        coEvery { repository.getLocalTrackById("seed") } returns seedTrack()
        coEvery { repository.getGenreForTrack("seed") } returns "Rock"
        coEvery { repository.sampleSongCore("seed", "SeedArtist", "Rock", 300) } returns listOf(
            sampled("c1", "Rock"),
            sampled("seed", "Rock")
        )
        coEvery { repository.sampleSongExplore("seed", "SeedArtist", "Rock", 300) } returns listOf(
            sampled("e1", null, artistName = "OtherArtist"),
            sampled("e2", "Pop", artistName = "OtherArtist")
        )

        engine.buildSongPools("seed")

        // La semilla nunca entra en el pool core: la abre ella misma.
        assertEquals(setOf("c1"), engine.corePoolSnapshot.map { it.track.id }.toSet())
        assertEquals(setOf("e1", "e2"), engine.explorePoolSnapshot.map { it.track.id }.toSet())
        // El género nulo (sin fila de álbum, LEFT JOIN) sobrevive en explore.
        assertEquals(null, engine.explorePoolSnapshot.first { it.track.id == "e1" }.genre)
        coVerify(exactly = 1) { repository.sampleSongCore("seed", "SeedArtist", "Rock", 300) }
        coVerify(exactly = 1) { repository.sampleSongExplore("seed", "SeedArtist", "Rock", 300) }
        coVerify(exactly = 0) { repository.getAllLocalTracks() }
        coVerify(exactly = 0) { albumUseCases.getLocalAlbums.invoke() }
        coVerify(exactly = 0) { albumUseCases.albumCount.invoke() }
    }

    @Test(timeout = 10_000)
    fun buildArtistPools_usesBoundedSamples() = runTest {
        val engine = SmartRadioEngine(
            trackUseCases, playerManager, albumUseCases, ServerDataResetNotifier(),
            StandardTestDispatcher(testScheduler)
        )
        coEvery { repository.sampleArtistCore("TheArtist", 300) } returns listOf(
            sampled("a1", "Rock", artistName = "TheArtist"),
            sampled("a2", null, artistName = "TheArtist")
        )
        coEvery { repository.sampleArtistExplore("TheArtist", 300) } returns listOf(
            sampled("b1", null, artistName = "SomeoneElse")
        )

        engine.buildArtistPools("TheArtist")

        assertEquals(setOf("a1", "a2"), engine.corePoolSnapshot.map { it.track.id }.toSet())
        assertEquals(setOf("b1"), engine.explorePoolSnapshot.map { it.track.id }.toSet())
        assertEquals(null, engine.explorePoolSnapshot.first().genre)
        coVerify(exactly = 1) { repository.sampleArtistCore("TheArtist", 300) }
        coVerify(exactly = 1) { repository.sampleArtistExplore("TheArtist", 300) }
        coVerify(exactly = 0) { repository.getAllLocalTracks() }
    }

    @Test(timeout = 10_000)
    fun secondRefill_excludesAlreadyPlayedTracks() = runTest {
        val engine = SmartRadioEngine(
            trackUseCases, playerManager, albumUseCases, ServerDataResetNotifier(),
            StandardTestDispatcher(testScheduler)
        )
        coEvery { repository.getLocalTrackById("seed") } returns seedTrack()
        coEvery { repository.getGenreForTrack("seed") } returns "Rock"
        coEvery { repository.sampleSongCore("seed", "SeedArtist", "Rock", 300) } returns listOf(
            sampled("c1", "Rock"),
            sampled("c2", "Rock")
        )
        coEvery { repository.sampleSongExplore("seed", "SeedArtist", "Rock", 300) } returns listOf(
            sampled("e1", "Pop", artistName = "OtherArtist")
        )
        engine.buildSongPools("seed")

        // Lo sonado entre recarga y recarga no puede volver a salir.
        engine.rememberPlayedTrack("c1")
        engine.rememberPlayedTrack("e1")
        coEvery { repository.sampleSongCore("seed", "SeedArtist", "Rock", 300) } returns listOf(
            sampled("c1", "Rock"),
            sampled("c3", "Rock")
        )
        coEvery { repository.sampleSongExplore("seed", "SeedArtist", "Rock", 300) } returns listOf(
            sampled("e1", "Pop", artistName = "OtherArtist"),
            sampled("e2", null, artistName = "OtherArtist")
        )

        engine.buildSongPools("seed")

        val rebuiltIds = (engine.corePoolSnapshot + engine.explorePoolSnapshot).map { it.track.id }
        assertTrue("c1 no debe repetirse: $rebuiltIds", "c1" !in rebuiltIds)
        assertTrue("e1 no debe repetirse: $rebuiltIds", "e1" !in rebuiltIds)
        assertEquals(setOf("c3"), engine.corePoolSnapshot.map { it.track.id }.toSet())
        assertEquals(setOf("e2"), engine.explorePoolSnapshot.map { it.track.id }.toSet())
    }

    @Test(timeout = 10_000)
    fun sampleEntirelyPlayed_requestsAnotherSample() = runTest {
        val engine = SmartRadioEngine(
            trackUseCases, playerManager, albumUseCases, ServerDataResetNotifier(),
            StandardTestDispatcher(testScheduler)
        )
        engine.rememberPlayedTrack("old1")
        coEvery { repository.getLocalTrackById("seed") } returns seedTrack()
        coEvery { repository.getGenreForTrack("seed") } returns "Rock"
        coEvery { repository.sampleSongCore("seed", "SeedArtist", "Rock", 300) } returnsMany listOf(
            listOf(sampled("old1", "Rock")),
            listOf(sampled("fresh", "Rock"))
        )
        coEvery { repository.sampleSongExplore("seed", "SeedArtist", "Rock", 300) } returns listOf(
            sampled("e1", null, artistName = "OtherArtist")
        )

        engine.buildSongPools("seed")

        assertEquals(setOf("fresh"), engine.corePoolSnapshot.map { it.track.id }.toSet())
        coVerify(exactly = 2) { repository.sampleSongCore("seed", "SeedArtist", "Rock", 300) }
        coVerify(exactly = 0) { repository.getRandomSongs(any(), any(), any(), any()) }
    }

    @Test(timeout = 10_000)
    fun sampleStillEmptyAfterRetries_fallsBackToServerTopUp() = runTest {
        val engine = SmartRadioEngine(
            trackUseCases, playerManager, albumUseCases, ServerDataResetNotifier(),
            StandardTestDispatcher(testScheduler)
        )
        engine.rememberPlayedTrack("old1")
        engine.rememberPlayedTrack("old2")
        coEvery { repository.getLocalTrackById("seed") } returns seedTrack()
        coEvery { repository.getGenreForTrack("seed") } returns "Rock"
        coEvery { repository.sampleSongCore("seed", "SeedArtist", "Rock", 300) } returns listOf(
            sampled("old1", "Rock")
        )
        coEvery { repository.sampleSongExplore("seed", "SeedArtist", "Rock", 300) } returns listOf(
            sampled("old2", "Pop", artistName = "OtherArtist")
        )
        coEvery { repository.getRandomSongs(30, null, null, null) } returns
            Result.success(listOf(track("srv1", artistName = "RadioArtist")))
        coEvery { repository.getGenreForTrack("srv1") } returns "Jazz"

        engine.buildSongPools("seed")

        // Reintentos acotados y, con ambos pools vacíos, rescate del servidor.
        coVerify(exactly = 3) { repository.sampleSongCore("seed", "SeedArtist", "Rock", 300) }
        coVerify(exactly = 1) { repository.getRandomSongs(30, null, null, null) }
        assertTrue(engine.corePoolSnapshot.isEmpty())
        assertEquals(setOf("srv1"), engine.explorePoolSnapshot.map { it.track.id }.toSet())
        assertEquals("Jazz", engine.explorePoolSnapshot.first().genre)
    }

    @Test(timeout = 10_000)
    fun seedMissingLocally_fallsBackToServerWithoutSampling() = runTest {
        val engine = SmartRadioEngine(
            trackUseCases, playerManager, albumUseCases, ServerDataResetNotifier(),
            StandardTestDispatcher(testScheduler)
        )
        coEvery { repository.getLocalTrackById("missing") } returns null
        coEvery { repository.getRandomSongs(30, null, null, null) } returns
            Result.success(listOf(track("srv1", artistName = "RadioArtist")))
        coEvery { repository.getGenreForTrack("srv1") } returns null

        engine.buildSongPools("missing")

        assertEquals(setOf("srv1"), engine.explorePoolSnapshot.map { it.track.id }.toSet())
        assertEquals(null, engine.explorePoolSnapshot.first().genre)
        coVerify(exactly = 0) { repository.sampleSongCore(any(), any(), any(), any()) }
        coVerify(exactly = 0) { repository.sampleSongExplore(any(), any(), any(), any()) }
        coVerify(exactly = 1) { repository.getRandomSongs(30, null, null, null) }
    }

    @Test(timeout = 10_000)
    fun buildSongPools_cancellationPropagates() {
        val engine = SmartRadioEngine(
            trackUseCases, playerManager, albumUseCases, ServerDataResetNotifier(),
            StandardTestDispatcher()
        )
        coEvery { repository.getLocalTrackById("seed") } returns seedTrack()
        coEvery { repository.getGenreForTrack("seed") } returns "Rock"
        coEvery { repository.sampleSongCore("seed", "SeedArtist", "Rock", 300) } throws
            CancellationException("cancelled")

        try {
            runBlocking { engine.buildSongPools("seed") }
            fail("La cancelación debe propagarse, no convertirse en pool vacío")
        } catch (expected: CancellationException) {
            // Esperado: ni el muestreo ni el motor se tragan la cancelación.
        }
    }
}
