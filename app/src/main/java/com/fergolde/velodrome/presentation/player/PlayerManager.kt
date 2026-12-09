package com.fergolde.velodrome.presentation.player

import com.fergolde.velodrome.domain.model.Track
import com.fergolde.velodrome.presentation.audio.AudioPlayerManager
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Estado de reproducción y control de cola de la aplicación.
 *
 * Es una fachada sobre [AudioPlayerManager]: no guarda estado propio, todos los
 * flujos y operaciones delegan en el manager inyectado. Hilt lo entrega como
 * singleton para que todas las pantallas vean la misma cola y el mismo tema
 * sonando.
 *
 * Contrato general: ningún método lanza. Cuando la operación no aplica (lista
 * vacía, índice fuera de rango) se ignora en silencio y la cola queda intacta.
 */
@Singleton
class PlayerManager @Inject constructor(
    private val audioPlayerManager: AudioPlayerManager
) {
    /** Cola actual, en orden de reproducción. */
    val playlist: StateFlow<List<Track>> = audioPlayerManager.playlist

    /** Índice del tema sonando dentro de [playlist]; -1 cuando no hay nada cargado. */
    val currentIndex: StateFlow<Int> = audioPlayerManager.currentIndex

    /** `true` mientras suena audio; `false` en pausa, detenido o tras un error. */
    val isPlaying: StateFlow<Boolean> = audioPlayerManager.isPlaying

    /** Posición de reproducción en milisegundos desde el inicio del tema actual. */
    val currentPosition: StateFlow<Long> = audioPlayerManager.currentPosition

    /** Tema sonando, o `null` cuando la cola está vacía. */
    val currentTrack: StateFlow<Track?> = audioPlayerManager.currentTrack

    /** Id del tema sonando, o `null`; permite comparar sin materializar el tema. */
    val currentTrackId: StateFlow<String?> = audioPlayerManager.currentTrackId

    /** Shuffle activo en el reproductor. */
    val isShuffleEnabled: StateFlow<Boolean> = audioPlayerManager.isShuffleEnabled

    /** Repetición activa en el reproductor. */
    val isRepeatEnabled: StateFlow<Boolean> = audioPlayerManager.isRepeatEnabled

    /**
     * Reemplaza la cola y arranca por el primer tema.
     *
     * @param tracks nueva cola; si está vacía no se toca la cola actual.
     * @param startPlaying intención de arrancar sonando; la ruta de arranque la
     *   resuelve [AudioPlayerManager.playTrack].
     */
    fun setPlaylist(tracks: List<Track>, startPlaying: Boolean = true) {
        if (tracks.isNotEmpty()) {
            audioPlayerManager.playTrack(tracks[0], tracks, if (startPlaying) 0 else -1)
        }
    }

    /**
     * Reemplaza la cola y arranca por [startIndex].
     *
     * @param tracks nueva cola; si está vacía no se toca la cola actual.
     * @param startIndex índice de arranque; fuera de rango cae al primer tema en
     *   lugar de fallar.
     * @param startPlaying intención de arrancar sonando; la ruta de arranque la
     *   resuelve [AudioPlayerManager.playTrack].
     */
    fun setPlaylist(tracks: List<Track>, startIndex: Int, startPlaying: Boolean = true) {
        if (tracks.isNotEmpty() && startIndex in tracks.indices) {
            audioPlayerManager.playTrack(tracks[startIndex], tracks, startIndex)
        } else if (tracks.isNotEmpty()) {
            audioPlayerManager.playTrack(tracks[0], tracks, 0)
        }
    }

    /**
     * Reproduce [track] dentro de la cola indicada.
     *
     * @param track tema a sonar.
     * @param playlist cola de contexto; por defecto el propio tema como cola de
     *   un elemento. Si [track] no está en ella, se arranca por el primer tema.
     */
    fun playTrack(track: Track, playlist: List<Track> = listOf(track)) {
        val index = playlist.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        audioPlayerManager.playTrack(track, playlist, index)
    }

    /**
     * Inserta [track] justo después del tema sonando y salta a él.
     *
     * Con la cola vacía el tema queda como único elemento y arranca.
     */
    fun playNow(track: Track) {
        val currentList = audioPlayerManager.playlist.value.toMutableList()
        val currentIndex = audioPlayerManager.currentIndex.value
        val insertIndex = (currentIndex + 1).coerceAtMost(currentList.size)
        currentList.add(insertIndex, track)
        audioPlayerManager.setPlaylist(currentList)
        audioPlayerManager.playTrack(track, currentList, insertIndex)
    }

    /** Coloca [track] justo después del tema sonando, sin cambiar lo que suena. */
    fun playNext(track: Track) {
        val currentIndex = audioPlayerManager.currentIndex.value
        val insertIndex = (currentIndex + 1).coerceAtMost(audioPlayerManager.playlist.value.size)
        audioPlayerManager.insertIntoPlaylist(insertIndex, listOf(track))
    }

    /** Añade [track] al final de la cola sin alterar la reproducción actual. */
    fun addToQueue(track: Track) {
        audioPlayerManager.addToPlaylist(listOf(track))
    }

    /**
     * Reemplaza la cola con [tracks] y arranca por la primera.
     *
     * @param tracks nueva cola; si está vacía no se toca la cola actual.
     */
    fun playNow(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        setPlaylist(tracks, startIndex = 0, startPlaying = true)
    }

    /**
     * Inserta [tracks] como bloque justo después del tema sonando.
     *
     * @param tracks temas a insertar; si la lista está vacía no se hace nada.
     */
    fun playNext(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        val insertIndex = (audioPlayerManager.currentIndex.value + 1).coerceAtMost(audioPlayerManager.playlist.value.size)
        audioPlayerManager.insertIntoPlaylist(insertIndex, tracks)
    }

    /**
     * Añade [tracks] al final de la cola sin alterar la reproducción actual.
     *
     * @param tracks temas a encolar; si la lista está vacía no se hace nada.
     */
    fun addToQueue(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        audioPlayerManager.addToPlaylist(tracks)
    }

    /**
     * Registra el callback con el que el reproductor pide más temas al acercarse
     * al final de la cola (radios y listas paginadas).
     *
     * @param callback se invoca sin argumentos; sustituye al anterior.
     */
    fun setLoadMoreCallback(callback: () -> Unit) {
        audioPlayerManager.setLoadMoreCallback(callback)
    }

    /**
     * Extiende la cola con [tracks] al final.
     *
     * @param tracks temas a añadir; si la lista está vacía no se hace nada.
     */
    fun appendToPlaylist(tracks: List<Track>) {
        audioPlayerManager.appendToPlaylist(tracks)
    }

    /**
     * Salta al tema en [index] de la cola actual.
     *
     * @param index índice destino; fuera de rango se ignora y sigue sonando lo
     *   mismo.
     */
    fun setCurrentIndex(index: Int) {
        val p = audioPlayerManager.playlist.value
        if (index in p.indices) {
            audioPlayerManager.playTrack(p[index], p, index)
        }
    }

    /**
     * Quita de la cola el tema en [index].
     *
     * @param index índice a quitar; fuera de rango se ignora.
     */
    fun removeFromPlaylist(index: Int) {
        audioPlayerManager.removeFromPlaylist(index)
    }

    /**
     * Reordena la cola moviendo el elemento [from] a la posición [to].
     *
     * @param from índice de origen; fuera de rango, o igual a [to], se ignora.
     * @param to índice destino; fuera de rango se ignora.
     */
    fun moveInPlaylist(from: Int, to: Int) {
        audioPlayerManager.moveInPlaylist(from, to)
    }

    /** Alterna entre reproducir y pausa. */
    fun togglePlayPause() {
        audioPlayerManager.togglePlayPause()
    }

    /**
     * Salta al siguiente tema de la cola.
     *
     * @return `true` si había siguiente y se saltó; `false` si no hay cola o ya
     *   era el último.
     */
    fun next(): Boolean {
        return audioPlayerManager.next()
    }

    /**
     * Salta al tema anterior de la cola.
     *
     * @return `true` si había anterior y se saltó; `false` si no hay cola o ya
     *   era el primero.
     */
    fun previous(): Boolean {
        return audioPlayerManager.previous()
    }

    /**
     * Mueve la reproducción a [positionMs] dentro del tema actual.
     *
     * @param positionMs posición destino en milisegundos; el reproductor recorta
     *   lo que exceda la duración.
     */
    fun seekTo(positionMs: Long) {
        audioPlayerManager.seekTo(positionMs)
    }



    /**
     * Alterna el shuffle. Activar shuffle desactiva la repetición: los dos modos
     * son mutuamente excluyentes.
     */
    fun toggleShuffle() {
        audioPlayerManager.toggleShuffle()
    }

    /**
     * Alterna la repetición. Activar repetición desactiva el shuffle: los dos
     * modos son mutuamente excluyentes.
     */
    fun toggleRepeat() {
        audioPlayerManager.toggleRepeat()
    }
}