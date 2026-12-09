package com.fergolde.velodrome.util

/**
 * Saneador de mensajes de error antes de escribirlos en logcat.
 *
 * Un `Throwable` de red suele llevar la URL completa dentro de su mensaje
 * (`HttpException` de Retrofit y varios errores de OkHttp lo hacen), y esa URL
 * arrastra el usuario, el token y el salt (`u`, `t`, `s`) que añade
 * [AuthInterceptor]. Pasar el `Throwable` a `Log.w`/`Log.e` equivale a dejar
 * las credenciales Subsonic en el log del dispositivo, legible por cualquier
 * app con acceso a logcat. Por eso se registra el mensaje saneado, nunca la
 * excepción entera.
 *
 * Son funciones puras y sin dependencias de Android a propósito: la redacción
 * tiene que poder probarse en la JVM.
 */
object LogSanitizer {

    /** Marcador que sustituye cada valor sensible. */
    const val REDACTED: String = "***"

    /** Cuántas causas de la cadena se describen antes de cortar. */
    private const val MAX_CAUSA_DEPTH = 3

    /**
     * Parámetros de autenticación Subsonic. El valor llega hasta el siguiente
     * `&` o separador en blanco; se excluyen las comillas para no deformar el
     * mensaje alrededor de una URL entrecomillada.
     */
    private val PARAMETRO_SENSIBLE = Regex("""([?&])(u|t|s)=[^&\s"']*""")

    /**
     * Redacta `u`, `t` y `s` en cualquier URL presente en [message].
     *
     * El resto del texto (host, ruta, parámetros inocuos) se conserva para que
     * el log siga sirviendo de diagnóstico.
     */
    fun sanitizeForLog(message: String?): String {
        if (message.isNullOrEmpty()) return ""
        return PARAMETRO_SENSIBLE.replace(message) { coincidencia ->
            "${coincidencia.groupValues[1]}${coincidencia.groupValues[2]}=$REDACTED"
        }
    }

    /**
     * Describe [error] como `Tipo: mensaje saneado`, incluyendo hasta
     * [MAX_CAUSA_DEPTH] causas de la cadena.
     *
     * El tipo de excepción se mantiene porque es la parte útil del diagnóstico
     * una vez que el mensaje ya está redactado.
     */
    fun sanitizeForLog(error: Throwable?): String {
        if (error == null) return ""
        val partes = mutableListOf<String>()
        var actual: Throwable? = error
        while (actual != null && partes.size < MAX_CAUSA_DEPTH) {
            partes += describir(actual)
            // Una causa que se apunta a sí misma cortaría el bucle indefinidamente.
            val siguiente = actual.cause
            actual = if (siguiente === actual) null else siguiente
        }
        return partes.joinToString(separator = " <- ")
    }

    private fun describir(error: Throwable): String {
        val mensaje = sanitizeForLog(error.message)
        return if (mensaje.isBlank()) {
            error.javaClass.simpleName
        } else {
            "${error.javaClass.simpleName}: $mensaje"
        }
    }
}
