package com.fergolde.velodrome.data.local.queue

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

private val Context.queueDataStore: androidx.datastore.core.DataStore<Preferences>
        by preferencesDataStore(name = "queue_snapshot")

private val Context.queueStateDataStore: androidx.datastore.core.DataStore<Preferences>
        by preferencesDataStore(name = "queue_state")

/**
 * Persistencia local de la cola del reproductor para sobrevivir a la muerte
 * del proceso. Event-driven only: se escribe en transiciones, pausas, seeks
 * y mutaciones de la cola — nunca con un temporizador en reproducción.
 *
 * Hay dos ficheros porque DataStore Preferences reescribe el archivo entero
 * en cada edit: la lista (caro, crece con N temas) solo se toca cuando
 * cambia, y el estado ligero (índice, posición y tema sonando) se guarda en
 * `queue_state` aparte, así que pausar o buscar no re-serializan la cola.
 */
@Singleton
class QueueSnapshotStore @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Guarda solo la lista de temas en `queue_snapshot`/`queue_json`. El
     * índice y la posición incluidos son el último respaldo conocido: sirven
     * de fallback en [load] si aún no existe `queue_state` (colas guardadas
     * por versiones anteriores a la separación).
     *
     * No captura errores: la excepción de DataStore se propaga para que el
     * coordinador de persistencia sepa que debe reintentar.
     */
    suspend fun saveTracks(tracks: List<TrackDto>, currentIndex: Int = 0, positionMs: Long = 0) {
        val snapshot = QueueSnapshot(
            tracks = tracks,
            currentIndex = currentIndex,
            positionMs = positionMs
        )
        context.queueDataStore.edit { prefs ->
            prefs[KEY_QUEUE] = json.encodeToString(snapshot)
        }
    }

    /**
     * Guarda la lista tomando el snapshot completo. Equivale a [saveTracks]
     * con su índice y posición embebidos; se conserva por compatibilidad con
     * el formato anterior.
     */
    suspend fun saveSnapshot(snapshot: QueueSnapshot) {
        saveTracks(
            tracks = snapshot.tracks,
            currentIndex = snapshot.currentIndex,
            positionMs = snapshot.positionMs
        )
    }

    /** Compatibilidad con la API anterior de guardado único. */
    suspend fun save(snapshot: QueueSnapshot) = saveSnapshot(snapshot)

    /**
     * Guarda el estado ligero en `queue_state`. No captura errores: la
     * excepción se propaga para que el coordinador reintente.
     */
    suspend fun saveState(currentIndex: Int, positionMs: Long, trackId: String?) {
        context.queueStateDataStore.edit { prefs ->
            prefs[KEY_INDEX] = currentIndex
            prefs[KEY_POSITION] = positionMs
            if (trackId.isNullOrEmpty()) {
                prefs.remove(KEY_TRACK_ID)
            } else {
                prefs[KEY_TRACK_ID] = trackId
            }
        }
    }

    /**
     * Lee la cola combinando ambos ficheros: si existe `queue_state` manda su
     * índice/posición/tema (con la guarda de [resolveRestoredPosition]); si
     * no, se usa lo guardado dentro del propio JSON, así que las colas
     * antiguas se leen sin código de migración.
     */
    suspend fun load(): QueueSnapshot? {
        val raw = context.queueDataStore.data.first()[KEY_QUEUE] ?: return null
        val snapshot = runCatching { json.decodeFromString<QueueSnapshot>(raw) }.getOrNull() ?: return null
        val statePrefs = context.queueStateDataStore.data.first()
        val state = if (
            statePrefs.contains(KEY_INDEX) || statePrefs.contains(KEY_POSITION) || statePrefs.contains(KEY_TRACK_ID)
        ) {
            QueueState(
                currentIndex = statePrefs[KEY_INDEX] ?: 0,
                positionMs = statePrefs[KEY_POSITION] ?: 0L,
                trackId = statePrefs[KEY_TRACK_ID]
            )
        } else {
            null
        }
        val (index, positionMs) = resolveRestoredPosition(snapshot.tracks, state, snapshot)
        return snapshot.copy(currentIndex = index, positionMs = positionMs)
    }

    /**
     * Vacía ambos almacenes: borrar solo el estado dejaría que el fallback
     * del JSON resucitara una cola ya vaciada, y borrar solo el JSON haría
     * que la próxima carga devolviera null pese a quedar estado residual.
     */
    suspend fun clear() {
        context.queueDataStore.edit { prefs ->
            prefs.remove(KEY_QUEUE)
        }
        context.queueStateDataStore.edit { prefs ->
            prefs.clear()
        }
    }

    private companion object {
        val KEY_QUEUE = stringPreferencesKey("queue_json")
        val KEY_INDEX = intPreferencesKey("current_index")
        val KEY_POSITION = longPreferencesKey("position_ms")
        val KEY_TRACK_ID = stringPreferencesKey("track_id")
    }
}
