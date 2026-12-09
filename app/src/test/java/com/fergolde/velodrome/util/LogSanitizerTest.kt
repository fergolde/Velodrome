package com.fergolde.velodrome.util

import java.io.File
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
 *
 * Incluye además una guarda sobre el código del reproductor: la función solo
 * protege si las llamadas la usan, así que se lee el fuente de
 * `AudioPlayerManager.kt` y `AudioPlayerService.kt` y se falla si un log vuelve
 * a recibir el `Throwable` crudo de un `catch`. Es una revisión de fuente y no
 * de comportamiento porque `android.util.Log` es un stub en la JVM: en una
 * prueba unitaria no hay logcat que inspeccionar.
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

    // ------------------------------------------------------------------
    // Guarda sobre el código del reproductor
    // ------------------------------------------------------------------

    /** Una invocación de `Log` del fuente analizado. */
    private data class LogCall(val level: String, val line: Int, val arguments: List<String>)

    private val managerPath =
        "src/main/java/com/fergolde/velodrome/presentation/audio/AudioPlayerManager.kt"
    private val servicePath =
        "src/main/java/com/fergolde/velodrome/presentation/audio/AudioPlayerService.kt"

    private val logCallPattern = Regex("""\bLog\.([ewidv])\(""")

    /** Nombre de la excepción capturada en cada `catch (error: ...)`. */
    private val catchPattern = Regex("""catch\s*\(\s*([A-Za-z_][A-Za-z0-9_]*)\s*:""")

    /**
     * Lee el fuente resolviendo la ruta desde el módulo o desde la raíz del
     * repositorio, porque el directorio de trabajo de Gradle no es el mismo en
     * todos los runners.
     */
    private fun sourceOf(relativePath: String): String =
        listOf(relativePath, "app/$relativePath")
            .map(::File)
            .firstOrNull(File::isFile)
            ?.readText()
            ?: error("$relativePath no encontrado (cwd=${File(".").absolutePath})")

    /** Invocaciones de `Log` del fuente, con sus argumentos de primer nivel separados. */
    private fun logCalls(source: String): List<LogCall> =
        logCallPattern.findAll(source).map { match ->
            val start = match.range.last + 1
            val end = endOfCall(source, start)
            LogCall(
                level = match.groupValues[1],
                line = source.substring(0, match.range.first).count { it == '\n' } + 1,
                arguments = splitArguments(source.substring(start, end)),
            )
        }.toList()

    /** Nombre de cada excepción capturada en el fuente. */
    private fun caughtNames(source: String): Set<String> =
        catchPattern.findAll(source).map { it.groupValues[1] }.toSet()

    /**
     * Índice del paréntesis que cierra la invocación abierta en [from].
     * Recorre literales de cadena y de carácter para no confundir un paréntesis
     * escrito dentro de un texto con uno del código.
     */
    private fun endOfCall(source: String, from: Int): Int {
        var depth = 1
        var index = from
        while (index < source.length) {
            val char = source[index]
            when {
                source.startsWith("\"\"\"", index) -> {
                    val close = source.indexOf("\"\"\"", index + 3)
                    index = if (close < 0) source.length else close + 3
                }
                char == '"' || char == '\'' -> index = endOfLiteral(source, index)
                char == '(' -> {
                    depth++
                    index++
                }
                char == ')' -> {
                    depth--
                    if (depth == 0) return index
                    index++
                }
                else -> index++
            }
        }
        return source.length
    }

    /** Índice justo después del literal que empieza en [quoteIndex]. */
    private fun endOfLiteral(text: String, quoteIndex: Int): Int {
        val quote = text[quoteIndex]
        var index = quoteIndex + 1
        while (index < text.length && text[index] != quote) {
            // Una barra invertida escapa el siguiente carácter (\").
            if (text[index] == '\\') index++
            index++
        }
        return minOf(index + 1, text.length)
    }

    /** Separa por comas de primer nivel, respetando paréntesis y literales. */
    private fun splitArguments(text: String): List<String> {
        val arguments = mutableListOf<String>()
        val current = StringBuilder()
        var depth = 0
        var index = 0
        while (index < text.length) {
            val char = text[index]
            when {
                text.startsWith("\"\"\"", index) -> {
                    val close = text.indexOf("\"\"\"", index + 3)
                    val end = if (close < 0) text.length else close + 3
                    current.append(text, index, end)
                    index = end
                }
                char == '"' || char == '\'' -> {
                    val end = endOfLiteral(text, index)
                    current.append(text, index, end)
                    index = end
                }
                char == '(' || char == '[' || char == '{' -> {
                    depth++
                    current.append(char)
                    index++
                }
                char == ')' || char == ']' || char == '}' -> {
                    depth--
                    current.append(char)
                    index++
                }
                char == ',' && depth == 0 -> {
                    arguments += current.toString().trim()
                    current.clear()
                    index++
                }
                else -> {
                    current.append(char)
                    index++
                }
            }
        }
        if (current.isNotBlank()) arguments += current.toString().trim()
        return arguments
    }

    /**
     * Formas en las que un log todavía arrastraría el throwable: interpolación
     * directa (`$error`, `${error}`) o lectura de un campo sensible.
     */
    private fun rawFormsOf(name: String): List<Regex> = listOf(
        Regex("(?<![A-Za-z0-9_])\\$" + name + "(?![A-Za-z0-9_{])"),
        Regex("\\$\\{" + name + "\\}"),
        Regex(
            "\\b" + name +
                "\\.(message|localizedMessage|cause|stackTrace|stackTraceToString|toString)\\b"
        ),
    )

    /**
     * Exige que ningún log del archivo reciba la excepción cruda de un `catch`.
     *
     * Las precondiciones evitan el falso verde: si el análisis dejara de
     * encontrar logs, excepciones capturadas o un log ya saneado, la prueba
     * falla aquí en vez de pasar sin comprobar nada.
     */
    private fun assertNoRawThrowableInLogs(relativePath: String) {
        val source = sourceOf(relativePath)
        val calls = logCalls(source)
        val caught = caughtNames(source)
        val rawForms = caught.flatMap(::rawFormsOf)

        assertTrue("$relativePath debería contener invocaciones de Log", calls.size >= 3)
        assertTrue("$relativePath debería contener excepciones capturadas", caught.isNotEmpty())
        assertTrue(
            "$relativePath debería usar LogSanitizer en algún log",
            calls.any { call -> call.arguments.any { "LogSanitizer.sanitizeForLog" in it } },
        )

        val leaks = calls.filter { call ->
            call.arguments.any { argument ->
                argument.trim() in caught || rawForms.any { it.containsMatchIn(argument) }
            }
        }

        assertTrue(
            "$relativePath pasa el throwable crudo a Log en las líneas " +
                leaks.joinToString { it.line.toString() } +
                "; envuélvelo en LogSanitizer.sanitizeForLog(...)",
            leaks.isEmpty(),
        )
    }

    @Test
    fun `los logs de AudioPlayerManager redactan las credenciales`() {
        assertNoRawThrowableInLogs(managerPath)
    }

    @Test
    fun `los logs de AudioPlayerService redactan las credenciales`() {
        assertNoRawThrowableInLogs(servicePath)
    }

    @Test
    fun `los fallos de conexion siguen en nivel error con el mismo mensaje`() {
        val calls = logCalls(sourceOf(managerPath)).filter { call ->
            call.arguments.any { argument -> "Unable to connect MediaController" in argument }
        }

        assertTrue("Debe haber varios fallos de conexión registrados", calls.size >= 3)
        assertTrue(
            "El mensaje y el nivel error se conservan",
            calls.all { call -> call.level == "e" },
        )
    }

    @Test
    fun `el fallo de reproduccion del servicio conserva codigo y mensaje`() {
        val source = sourceOf(servicePath)
        val playbackFailure = logCalls(source).filter { call ->
            call.arguments.any { argument -> "Playback failed track=" in argument }
        }

        assertEquals("Solo el listener de error registra el fallo", 1, playbackFailure.size)
        assertTrue(
            "Se conserva el código de error de Media3",
            playbackFailure.single().arguments.any { "errorCodeName" in it },
        )
        assertTrue(
            "El mensaje se compone con la excepción saneada",
            playbackFailure.single().arguments.any { "LogSanitizer.sanitizeForLog(error)" in it },
        )
    }
}
