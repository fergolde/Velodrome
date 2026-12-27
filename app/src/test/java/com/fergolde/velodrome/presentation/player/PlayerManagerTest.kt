package com.fergolde.velodrome.presentation.player

import com.fergolde.velodrome.domain.model.Track
import com.fergolde.velodrome.presentation.audio.AudioPlayerManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Before
import org.junit.Test

/**
 * `PlayerManager` es una fachada sobre [AudioPlayerManager]: saltar a un tema
 * de la cola y `playNow` deben delegar en seek/insert, nunca reconstruir la
 * cola entera (`playTrack`/`setPlaylist`).
 */
class PlayerManagerTest {

    private val audioPlayerManager: AudioPlayerManager = mockk(relaxed = true)

    private val trackA = track("A")
    private val trackB = track("B")
    private val trackC = track("C")
    private val trackX = track("X")

    private val playlistFlow = MutableStateFlow(listOf(trackA, trackB, trackC))
    private val currentIndexFlow = MutableStateFlow(0)
    private val isPlayingFlow = MutableStateFlow(false)
    private val currentPositionFlow = MutableStateFlow(0L)
    private val currentTrackFlow = MutableStateFlow<Track?>(trackA)
    private val currentTrackIdFlow = MutableStateFlow<String?>("A")
    private val isShuffleEnabledFlow = MutableStateFlow(false)
    private val isRepeatEnabledFlow = MutableStateFlow(false)

    private lateinit var playerManager: PlayerManager

    @Before
    fun setup() {
        every { audioPlayerManager.playlist } returns playlistFlow
        every { audioPlayerManager.currentIndex } returns currentIndexFlow
        every { audioPlayerManager.isPlaying } returns isPlayingFlow
        every { audioPlayerManager.currentPosition } returns currentPositionFlow
        every { audioPlayerManager.currentTrack } returns currentTrackFlow
        every { audioPlayerManager.currentTrackId } returns currentTrackIdFlow
        every { audioPlayerManager.isShuffleEnabled } returns isShuffleEnabledFlow
        every { audioPlayerManager.isRepeatEnabled } returns isRepeatEnabledFlow
        playerManager = PlayerManager(audioPlayerManager)
    }

    @Test
    fun `setCurrentIndex dentro de rango hace seekToIndex sin reconstruir la cola`() {
        playerManager.setCurrentIndex(2)

        verify(exactly = 1) { audioPlayerManager.seekToIndex(2) }
        verify(exactly = 0) { audioPlayerManager.playTrack(any(), any(), any()) }
    }

    @Test
    fun `setCurrentIndex fuera de rango no toca el reproductor`() {
        playerManager.setCurrentIndex(3)
        playerManager.setCurrentIndex(-1)

        verify(exactly = 0) { audioPlayerManager.seekToIndex(any()) }
        verify(exactly = 0) { audioPlayerManager.playTrack(any(), any(), any()) }
    }

    @Test
    fun `playNow inserta tras el tema actual y salta a el sin reconstruir la cola`() {
        currentIndexFlow.value = 0

        playerManager.playNow(trackX)

        verifyOrder {
            audioPlayerManager.insertIntoPlaylist(1, listOf(trackX))
            audioPlayerManager.seekToIndex(1)
        }
        verify(exactly = 1) { audioPlayerManager.insertIntoPlaylist(1, listOf(trackX)) }
        verify(exactly = 1) { audioPlayerManager.seekToIndex(1) }
        verify(exactly = 0) { audioPlayerManager.setPlaylist(any<List<Track>>()) }
        verify(exactly = 0) { audioPlayerManager.playTrack(any(), any(), any()) }
    }

    @Test
    fun `playNow con la cola vacia inserta en 0 y arranca`() {
        playlistFlow.value = emptyList()
        currentIndexFlow.value = 0

        playerManager.playNow(trackX)

        verifyOrder {
            audioPlayerManager.insertIntoPlaylist(0, listOf(trackX))
            audioPlayerManager.seekToIndex(0)
        }
        verify(exactly = 0) { audioPlayerManager.setPlaylist(any<List<Track>>()) }
        verify(exactly = 0) { audioPlayerManager.playTrack(any(), any(), any()) }
    }

    private fun track(id: String) = Track(
        id = id,
        albumId = "album-$id",
        title = "Title $id",
        durationSec = 180,
        sizeBytes = 1024L,
        trackNumber = 1
    )
}
