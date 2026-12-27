package com.fergolde.velodrome.data.local.queue

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Coordina la persistencia de la cola en dos piezas: la lista de temas
 * (escritura cara, solo cuando cambia) y el estado ligero (índice, posición y
 * tema sonando, barato). Posee además el bucle de guardado completo —no solo
 * los flags—, con debounce trailing, porque dos fallos reales solo se
 * reproducen ejercitando el bucle:
 *
 * - Un cambio que llega durante una escritura lenta no debe perderse: el
 *   `while` envuelve también las escrituras, no solo la espera del debounce.
 * - Si la escritura de la lista falla, hay que volver a marcarla y reintentar,
 *   y no escribir el estado en esa pasada (quedaría un índice nuevo sobre una
 *   lista vieja).
 *
 * Clase pura de JVM (sin tipos de Android ni de DataStore): las escrituras y
 * la espera se inyectan como hooks para poder probar los fallos en tests
 * unitarios deterministas. Cada hook devuelve si la escritura tuvo éxito; un
 * `false` vuelve a marcar su flag y el bucle reintenta tras otro debounce.
 * [CancellationException] nunca se traga: se relanza y el bucle termina.
 *
 * Los flags se protegen con un lock porque las marcas pueden llegar desde el
 * hilo principal mientras el bucle corre en su corrutina.
 *
 * @param writeTracks persiste la lista completa; `false` si falló.
 * @param writeState persiste el estado ligero; `false` si falló. Solo se
 *   invoca cuando la lista está limpia y el estado está marcado.
 * @param debounceMs quietud exigida tras el último evento antes de escribir.
 * @param delayFn espera inyectable (por defecto, [delay] de coroutines).
 */
class QueuePersistCoordinator(
    private val writeTracks: suspend () -> Boolean,
    private val writeState: suspend () -> Boolean,
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    private val delayFn: suspend (Long) -> Unit = { delay(it) }
) {
    private val lock = Any()

    /** Hay cambios de lista sin persistir. */
    val tracksDirty: Boolean
        get() = synchronized(lock) { tracksDirtyFlag }

    /** Hay cambios de estado sin persistir. */
    val stateDirty: Boolean
        get() = synchronized(lock) { stateDirtyFlag }

    private var tracksDirtyFlag = false
    private var stateDirtyFlag = false
    private var running = false

    /**
     * Generación del coordinador: [clearPending] la incrementa para que un
     * bucle en curso no resucite una cola ya vaciada ni escriba el estado
     * tras una escritura de lista posterior al vaciado.
     */
    private var generation = 0L

    /**
     * Marca la lista como cambiada. El estado también queda marcado: el
     * índice y la posición pertenecen a la lista nueva, así que siempre deben
     * reescribirse justo después de persistirla.
     */
    fun markTracksChanged() {
        synchronized(lock) {
            tracksDirtyFlag = true
            stateDirtyFlag = true
        }
    }

    /** Marca solo el estado ligero (pausa, transición, seek): no toca la lista. */
    fun markStateChanged() {
        synchronized(lock) {
            stateDirtyFlag = true
        }
    }

    /**
     * Descarta todo el trabajo pendiente y invalida cualquier bucle en curso:
     * tras esta llamada ninguna pasada escribirá nada hasta que vuelva a
     * marcarse algo. Lo usa el vaciado de la cola para que un guardado en
     * vuelo no resucite lo borrado.
     */
    fun clearPending() {
        synchronized(lock) {
            tracksDirtyFlag = false
            stateDirtyFlag = false
            generation++
        }
    }

    private fun currentGeneration(): Long = synchronized(lock) { generation }

    /**
     * Bucle de guardado, de vuelo único: si ya hay una corrida activa, esta
     * llamada no hace nada (las marcas posteriores ya las recoge la corrida en
     * curso al volver al `while`).
     *
     * Cada pasada consume los flags, espera el debounce (una marca durante la
     * espera reinicia la ventana: es trailing) y después escribe. El `while`
     * envuelve también las escrituras, así que cualquier marca que llegue
     * mientras se escribe provoca otra pasada inmediatamente: ningún cambio
     * se pierde aunque llegue en el peor momento.
     *
     * Si la lista no se pudo escribir, se vuelve a marcar y se reintenta en la
     * siguiente pasada sin escribir el estado en la fallida. Si es el estado
     * el que falla, se reintenta solo el estado.
     */
    suspend fun run() {
        val epoch: Long
        synchronized(lock) {
            if (running) return
            running = true
            epoch = generation
        }
        try {
            while (synchronized(lock) { generation == epoch && (tracksDirtyFlag || stateDirtyFlag) }) {
                var passTracks = false
                var passState = false

                // Debounce trailing: consumir flags, esperar, y si llegó algo
                // durante la espera, acumularlo y volver a esperar.
                while (synchronized(lock) { generation == epoch && (tracksDirtyFlag || stateDirtyFlag) }) {
                    synchronized(lock) {
                        passTracks = passTracks || tracksDirtyFlag
                        passState = passState || stateDirtyFlag
                        tracksDirtyFlag = false
                        stateDirtyFlag = false
                    }
                    delayFn(debounceMs)
                }
                if (currentGeneration() != epoch) break

                if (passTracks) {
                    val saved = try {
                        writeTracks()
                    } catch (error: CancellationException) {
                        throw error
                    }
                    if (!saved) {
                        // La lista no quedó persistida: rema­rcarla y reintentar
                        // en otra pasada. El estado NO se escribe en esta pasada,
                        // o apuntaría a una lista que en disco es la anterior.
                        synchronized(lock) {
                            tracksDirtyFlag = true
                            if (passState) stateDirtyFlag = true
                        }
                        continue
                    }
                }

                if (currentGeneration() != epoch) break

                if (passState) {
                    val saved = try {
                        writeState()
                    } catch (error: CancellationException) {
                        throw error
                    }
                    if (!saved) {
                        synchronized(lock) { stateDirtyFlag = true }
                    }
                }
                // Las marcas que hayan llegado durante las escrituras quedan
                // recogidas por el while exterior: otra pasada inmediata.
            }
        } finally {
            synchronized(lock) { running = false }
        }
    }

    private companion object {
        const val DEFAULT_DEBOUNCE_MS = 300L
    }
}
