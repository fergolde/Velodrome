package com.fergolde.velodrome.presentation.audio

import kotlinx.coroutines.Job
import java.util.concurrent.ConcurrentHashMap

/**
 * Índice del siguiente tema a precachear según Media3.
 *
 * Con shuffle activo el siguiente tema NO es `currentIndex + 1`: hay que leer
 * [androidx.media3.common.Player.getNextMediaItemIndex]. Devuelve null cuando
 * no hay siguiente (`nextIndex` fuera de rango, p. ej. INDEX_UNSET = -1) o
 * cuando coincide con el actual (cola de un solo elemento con REPEAT_ALL).
 *
 * Ojo: REPEAT_MODE_ONE no se representa con `next == current`; Media3 trata
 * repeat-one como repeat-off para navegar, así que el siguiente índice es el
 * secuencial (o INDEX_UNSET al final de la cola).
 */
internal fun precacheTargetIndex(currentIndex: Int, nextIndex: Int, mediaItemCount: Int): Int? {
    if (nextIndex !in 0 until mediaItemCount) return null
    if (nextIndex == currentIndex) return null
    return nextIndex
}

/**
 * Registro de los jobs de precache en curso, indexado por trackId.
 *
 * Sin tipos de Media3 ni de Android a propósito: el servicio conecta el
 * `cancel()` del `CacheWriter` de cada intento como hook de cancelación
 * ([Handle.cancelLoad]), actualizable por intento vía [updateCancelLoad].
 * Así la lógica es testeable en JVM pura.
 *
 * Thread-safe: la cancelación llega desde el hilo del player mientras la
 * corrutina termina en el suyo.
 */
internal class PrecacheRegistry {

    /**
     * Manejador de un precache registrado. Guarda el [Job] y el hook de
     * cancelación del intento en curso, reemplazable en cada reintento.
     */
    internal class Handle internal constructor(
        val trackId: String,
        val job: Job,
        initialCancelLoad: () -> Unit = {}
    ) {
        @Volatile
        var cancelLoad: () -> Unit = initialCancelLoad
            internal set

        /**
         * Cancela primero el job y después el hook de carga: así, cuando el
         * `cache()` bloqueante sale por la excepción de cancelación, el job
         * ya está cancelado y el catch no reintenta.
         */
        internal fun cancel() {
            job.cancel()
            cancelLoad()
        }
    }

    private val entries = ConcurrentHashMap<String, Handle>()

    val size: Int
        get() = entries.size

    /** Registra [job] para [trackId] y devuelve su manejador. */
    fun register(trackId: String, job: Job, cancelLoad: () -> Unit = {}): Handle {
        val handle = Handle(trackId, job, cancelLoad)
        entries[trackId] = handle
        return handle
    }

    /** Reemplaza el hook de cancelación del intento en curso, si [handle] sigue registrado. */
    fun updateCancelLoad(handle: Handle, cancelLoad: () -> Unit) {
        if (entries[handle.trackId] === handle) {
            handle.cancelLoad = cancelLoad
        }
    }

    fun isActive(trackId: String): Boolean = entries[trackId]?.job?.isActive == true

    /**
     * Cancela toda entrada cuyo trackId difiera de [trackId] (null cancela
     * todas). Cada baja hace primero `job.cancel()` y luego el hook.
     */
    fun retainOnly(trackId: String?) {
        for ((id, handle) in entries.entries.toList()) {
            if (id != trackId && entries.remove(id, handle)) {
                handle.cancel()
            }
        }
    }

    /** Cancela todas las entradas y vacía el registro. */
    fun cancelAll() {
        val handles = entries.values.toList()
        entries.clear()
        handles.forEach { it.cancel() }
    }

    /**
     * Elimina la entrada de [trackId] solo si el job registrado es exactamente
     * [job]. Evita la carrera del `finally`: un job antiguo que termina no
     * debe borrar el registro de un job nuevo de la misma canción (saltar
     * adelante y atrás).
     */
    fun removeIfSame(trackId: String, job: Job) {
        entries.computeIfPresent(trackId) { _, handle ->
            if (handle.job === job) null else handle
        }
    }

    /** Elimina la entrada solo si el manejador registrado es este mismo [handle]. */
    fun removeIfSame(handle: Handle) {
        entries.remove(handle.trackId, handle)
    }
}
