package com.fergolde.velodrome.data.local.queue

import com.fergolde.velodrome.domain.model.Track
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QueueSnapshotTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `snapshot round-trips through json`() {
        val snapshot = QueueSnapshot(
            tracks = listOf(
                Track(id = "t1", albumId = "a1", title = "Song One", artistName = "Artist",
                    albumName = "Album", durationSec = 200, sizeBytes = 5_000_000L,
                    trackNumber = 1, coverArtId = "c1").toDto(),
                Track(id = "t2", albumId = "a1", title = "Song Two",
                    durationSec = 180, sizeBytes = 4_000_000L, trackNumber = 2).toDto()
            ),
            currentIndex = 1,
            positionMs = 42_000
        )

        val raw = json.encodeToString(snapshot)
        val restored = json.decodeFromString<QueueSnapshot>(raw)

        assertEquals(snapshot, restored)
    }

    @Test
    fun `dto maps back to domain with defaults for playback-only fields`() {
        val domain = TrackDto(
            id = "t1", title = "Song", artistName = "A", albumName = "B",
            albumId = "a1", durationSec = 100, trackNumber = 3, coverArtId = "cov"
        ).toDomain()

        assertEquals("t1", domain.id)
        assertEquals("Song", domain.title)
        assertEquals("a1", domain.albumId)
        assertEquals(100, domain.durationSec)
        assertEquals(0L, domain.sizeBytes)      // not persisted, rebuilt later
        assertEquals(0, domain.playCount)       // not persisted
        assertEquals("cov", domain.coverArtId)
    }

    private fun trackDto(id: String) = TrackDto(id = id, title = "Song $id")

    @Test
    fun `state whose trackId matches the stored index keeps index and position`() {
        val tracks = listOf(trackDto("t1"), trackDto("t2"), trackDto("t3"))
        val snapshot = QueueSnapshot(tracks = tracks, currentIndex = 0, positionMs = 0)
        val state = QueueState(currentIndex = 1, positionMs = 5_000, trackId = "t2")

        assertEquals(1 to 5_000L, resolveRestoredPosition(tracks, state, snapshot))
    }

    @Test
    fun `state whose trackId does not match the stored index resolves by searching the list`() {
        // La app murió entre las dos escrituras: la lista nueva dice índice 0
        // pero el estado viejo apunta a t3; la posición debe caer en t3, no en t1.
        val tracks = listOf(trackDto("t1"), trackDto("t2"), trackDto("t3"))
        val snapshot = QueueSnapshot(tracks = tracks, currentIndex = 0, positionMs = 0)
        val state = QueueState(currentIndex = 0, positionMs = 5_000, trackId = "t3")

        assertEquals(2 to 5_000L, resolveRestoredPosition(tracks, state, snapshot))
    }

    @Test
    fun `unknown trackId in state falls back to index zero and position zero`() {
        val tracks = listOf(trackDto("t1"), trackDto("t2"))
        val snapshot = QueueSnapshot(tracks = tracks, currentIndex = 1, positionMs = 9_000)
        val state = QueueState(currentIndex = 1, positionMs = 5_000, trackId = "gone")

        assertEquals(0 to 0L, resolveRestoredPosition(tracks, state, snapshot))
    }

    @Test
    fun `missing state falls back to the index and position stored in the snapshot json`() {
        // Formato antiguo: solo queue_json, sin queue_state todavía.
        val tracks = listOf(trackDto("t1"), trackDto("t2"))
        val snapshot = QueueSnapshot(tracks = tracks, currentIndex = 7, positionMs = 42_000)

        // El índice fuera de rango se recorta contra la lista.
        assertEquals(1 to 42_000L, resolveRestoredPosition(tracks, null, snapshot))
    }

    @Test
    fun `corrupt json decodes to null instead of crashing restore`() {
        val result = runCatching {
            json.decodeFromString<QueueSnapshot>("{ not valid")
        }.getOrNull()

        assertNull(result)
    }
}
