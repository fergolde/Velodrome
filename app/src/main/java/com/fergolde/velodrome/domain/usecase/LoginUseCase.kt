package com.fergolde.velodrome.domain.usecase

import com.fergolde.velodrome.domain.model.AuthResult
import com.fergolde.velodrome.domain.repository.AuthRepository
import javax.inject.Inject
import javax.inject.Named

/**
 * Inicio de sesión contra el servidor configurado.
 *
 * Contrato:
 * - Valida antes de tocar la red: usuario, contraseña o URL en blanco devuelven
 *   `Result.failure(IllegalArgumentException)` con el mensaje
 *   `"Username cannot be empty"`, `"Password cannot be empty"` o
 *   `"Server URL cannot be empty"` respectivamente.
 * - Sanea la URL: recorta espacios, añade `https://` si falta esquema y una `/`
 *   final si falta.
 * - Rechaza `http://` con `Result.failure(IllegalArgumentException)` y el mensaje
 *   inyectado `cleartextNotAllowedMessage`: HTTPS es obligatorio en todos los
 *   builds.
 * - Solo si todo lo anterior pasa, delega en [AuthRepository.login] y devuelve
 *   su `Result` sin transformar.
 */
class LoginUseCase @Inject constructor(
    private val repository: AuthRepository,
    @Named("cleartextNotAllowedMessage") private val cleartextNotAllowedMessage: String
) {
    suspend operator fun invoke(username: String, password: String, serverUrl: String): Result<AuthResult> {
        if (username.isBlank()) {
            return Result.failure(IllegalArgumentException("Username cannot be empty"))
        }
        if (password.isBlank()) {
            return Result.failure(IllegalArgumentException("Password cannot be empty"))
        }
        if (serverUrl.isBlank()) {
            return Result.failure(IllegalArgumentException("Server URL cannot be empty"))
        }

        // Saneamiento inteligente de la URL
        var cleanUrl = serverUrl.trim()
        if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
            cleanUrl = "https://$cleanUrl"
        }
        if (!cleanUrl.endsWith("/")) {
            cleanUrl = "$cleanUrl/"
        }

        // HTTPS es obligatorio en todos los builds: el manifest desactiva
        // usesCleartextTraffic y la NetworkSecurityConfig fuerza HTTPS.
        if (cleanUrl.startsWith("http://")) {
            return Result.failure(IllegalArgumentException(cleartextNotAllowedMessage))
        }

        return repository.login(username, password, cleanUrl)
    }
}
