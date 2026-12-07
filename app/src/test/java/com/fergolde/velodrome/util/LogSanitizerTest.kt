package com.fergolde.velodrome.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Protege logcat contra la fuga de credenciales Subsonic.
 *
 * Los `Log.w`/`Log.e` de red pasaban el `Throwable` entero: el mensaje de
 * [retrofit2.HttpException] y de varios errores de OkHttp arrastra la URL
 * completa, y esa URL lleva `u`/`t`/`s` cuando la petición ya pasó por
 * [AuthInterceptor]. En release eso deja usuario, token y salt en logcat,
 * donde cualquier app con permiso de lectura de logs puede cosecharlos.
 *
 * Esta prueba fija el contrato de la función pura [LogSanitizer.sanitizeForLog]
 * que sustituye esos logs, y comprueba primero que el secreto realmente llegó
 * al mensaje del throwable: sin esa precondición la prueba pasaría en vacío.
 */
class LogSanitizerTest {

    private val usuario = "fernando"
    private val token = "9f8e7d6c5b4a39281706f5e4d3c2b1a0"
    private val salt = "salt9876"

    private fun urlConCredenciales(base: String = "https://music.example.com"): String =
        "$base/rest/stream?id=42&u=$usuario&t=$token&s=$salt&format=mp3"

    /** Reproduce la forma del error de red real: mensaje con la URL autenticada. */
    private class HttpExceptionSimulada(url: String) :
        RuntimeException("HTTP 401 Client Error: Unauthorized for url: $url")

    @Test
    fun sanitizeForLog_redactaCredencialesDelMensajeDeError() {
        val error = HttpExceptionSimulada(urlConCredenciales())

        // Precondición: el secreto SÍ está en el throwable; si no, la prueba
        // no demostraría nada sobre la redacción.
        val mensajeCrudo = requireNotNull(error.message)
        assertTrue("El token debe llegar al mensaje", mensajeCrudo.contains(token))
        assertTrue("El salt debe llegar al mensaje", mensajeCrudo.contains(salt))
        assertTrue("El usuario debe llegar al mensaje", mensajeCrudo.contains(usuario))

        val saneado = LogSanitizer.sanitizeForLog(error)

        assertFalse("El token no puede sobrevivir al saneado", saneado.contains(token))
        assertFalse("El salt no puede sobrevivir al saneado", saneado.contains(salt))
        assertFalse("El usuario no puede sobrevivir al saneado", saneado.contains(usuario))
        assertFalse("La URL cruda no puede sobrevivir", saneado.contains("u=$usuario"))
    }

    @Test
    fun sanitizeForLog_conservaHostRutaYParametrosInocuos() {
        val saneado = LogSanitizer.sanitizeForLog(
            "HTTP 401 Client Error: Unauthorized for url: ${urlConCredenciales()}"
        )

        assertTrue("Se conserva el tipo de error", saneado.contains("HTTP 401 Client Error"))
        assertTrue("Se conserva el host", saneado.contains("music.example.com"))
        assertTrue("Se conserva la ruta", saneado.contains("/rest/stream"))
        assertTrue("Se conserva el id del track", saneado.contains("id=42"))
        assertTrue("Se conserva el formato", saneado.contains("format=mp3"))
        assertTrue("Se marca la redacción", saneado.contains(LogSanitizer.REDACTED))
    }

    @Test
    fun sanitizeForLog_redactaTodasLasAparicionesYVariasUrls() {
        val mensaje = buildString {
            append("fallo ${urlConCredenciales("https://a.example.com")} ")
            append("y tambien ${urlConCredenciales("https://b.example.com")}")
        }

        val saneado = LogSanitizer.sanitizeForLog(mensaje)

        assertFalse("Ninguna aparición del token sobrevive", saneado.contains(token))
        assertFalse("Ninguna aparición del salt sobrevive", saneado.contains(salt))
        assertFalse("Ninguna aparición del usuario sobrevive", saneado.contains(usuario))
        assertTrue("Ambas URLs siguen legibles", saneado.contains("a.example.com"))
        assertTrue("Ambas URLs siguen legibles", saneado.contains("b.example.com"))
        // Dos URLs x tres credenciales, todas redactadas con el mismo marcador.
        listOf("u=", "t=", "s=").forEach { parametro ->
            assertEquals(
                "$parametro debe redactarse en las dos URLs",
                2,
                Regex("[?&]$parametro${Regex.escape(LogSanitizer.REDACTED)}").findAll(saneado).count()
            )
        }
    }

    @Test
    fun sanitizeForLog_noRompeParametrosQueEmpiezanComoLosSensibles() {
        val mensaje = "url: https://example.com/rest/search?query=rock&user=$usuario" +
            "&size=10&tracks=3&sort=name"

        val saneado = LogSanitizer.sanitizeForLog(mensaje)

        assertTrue("query se conserva", saneado.contains("query=rock"))
        assertTrue("user no es u", saneado.contains("user=$usuario"))
        assertTrue("size no es s", saneado.contains("size=10"))
        assertTrue("tracks no es t", saneado.contains("tracks=3"))
        assertTrue("sort no es s", saneado.contains("sort=name"))
    }

    @Test
    fun sanitizeForLog_throwableIncluyeTipoDeErrorYRedacta() {
        val saneado = LogSanitizer.sanitizeForLog(
            IllegalStateException("source error at ${urlConCredenciales()}")
        )

        assertTrue(
            "Diagnóstico útil: se nombra el tipo de excepción",
            saneado.contains("IllegalStateException")
        )
        assertTrue("Se conserva la causa legible", saneado.contains("source error"))
        assertFalse(saneado.contains(token))
    }

    @Test
    fun sanitizeForLog_tambienSaneaLaCadenaDeCausas() {
        val causa = HttpExceptionSimulada(urlConCredenciales())
        val error = RuntimeException("Playback failed track=42", causa)

        val saneado = LogSanitizer.sanitizeForLog(error)

        assertTrue("Se conserva el mensaje de la causa", saneado.contains("Playback failed"))
        assertFalse("El token de la causa no puede sobrevivir", saneado.contains(token))
        assertFalse("El salt de la causa no puede sobrevivir", saneado.contains(salt))
    }

    @Test
    fun sanitizeForLog_throwableSinMensajeNoQuedaVacio() {
        val saneado = LogSanitizer.sanitizeForLog(java.net.UnknownHostException())

        assertTrue(
            "Sin mensaje, el tipo sigue siendo útil",
            saneado.contains("UnknownHostException")
        )
    }

    @Test
    fun sanitizeForLog_mensajeNuloSeConvierteEnTextoVacio() {
        assertEquals("", LogSanitizer.sanitizeForLog(null as String?))
    }

    @Test
    fun sanitizeForLog_conservaComillasAlRedactar() {
        val saneado = LogSanitizer.sanitizeForLog(
            """{"url":"${urlConCredenciales()}"}"""
        )

        assertTrue(saneado.startsWith("""{"url":"https://"""))
        assertTrue(saneado.endsWith("\"}"))
        assertFalse(saneado.contains(token))
    }
}
