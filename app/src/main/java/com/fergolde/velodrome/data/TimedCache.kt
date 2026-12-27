package com.fergolde.velodrome.data

/**
 * Caché TTL en memoria de un único valor, thread-safe.
 *
 * Guarda un valor junto con el instante en que se guardó; [get] devuelve
 * `null` si no hay valor o si ya caducó (edad >= [ttlMs]). El reloj es
 * inyectable (`nowMs`) para que los tests en JVM controlen el paso del
 * tiempo sin reloj real. Todas las operaciones están sincronizadas: el
 * repositorio puede leer y escribir desde corrutinas concurrentes.
 *
 * No cachea errores ni valores vacíos por sí solo: eso queda en manos del
 * llamador, que solo debe hacer [put] de resultados válidos.
 */
class TimedCache<T>(
    private val ttlMs: Long,
    private val nowMs: () -> Long = System::currentTimeMillis
) {
    private var cachedValue: T? = null
    private var cachedAtMs: Long = 0L
    private var hasValue: Boolean = false

    /** Valor cacheado si existe y no ha caducado; `null` en caso contrario. */
    @Synchronized
    fun get(): T? {
        if (!hasValue) return null
        if (nowMs() - cachedAtMs >= ttlMs) {
            clearLocked()
            return null
        }
        return cachedValue
    }

    /** Guarda [value] como valor vigente, reiniciando su TTL desde ahora. */
    @Synchronized
    fun put(value: T) {
        cachedValue = value
        cachedAtMs = nowMs()
        hasValue = true
    }

    /** Vacía la caché: el siguiente [get] devolverá `null`. */
    @Synchronized
    fun clear() {
        clearLocked()
    }

    private fun clearLocked() {
        cachedValue = null
        cachedAtMs = 0L
        hasValue = false
    }
}
