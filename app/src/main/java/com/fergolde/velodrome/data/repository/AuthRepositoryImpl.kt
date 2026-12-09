package com.fergolde.velodrome.data.repository

import android.content.Context
import com.fergolde.velodrome.R
import com.fergolde.velodrome.data.remote.NavidromeApi
import com.fergolde.velodrome.data.remote.requireOk
import com.fergolde.velodrome.data.remote.runCatchingWithCancellation
import dagger.hilt.android.qualifiers.ApplicationContext
import com.fergolde.velodrome.domain.model.AuthResult
import com.fergolde.velodrome.domain.repository.AuthRepository
import com.fergolde.velodrome.util.CredentialsManager
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AuthRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: NavidromeApi,
    private val credentialsManager: CredentialsManager
) : AuthRepository {

    override suspend fun login(username: String, password: String, serverUrl: String): Result<AuthResult> {
        return runCatchingWithCancellation {
            try {
                // Use in-memory credentials for the ping so bad credentials are never persisted.
                credentialsManager.setTemporaryCredentials(username, password, serverUrl)

                // Try ping - auth interceptor will add u, t, s params automatically
                val response = api.ping()
                response.requireOk()

                // Persist only after the server accepts the credentials.
                credentialsManager.saveCredentials(username, password, serverUrl)

                AuthResult(success = true)
            } catch (e: CancellationException) {
                // La cancelación no es un fallo de red: se limpian las
                // credenciales temporales y se propaga para no tragar la
                // cancelación de la corrutina llamadora.
                credentialsManager.clearTemporaryCredentials()
                throw e
            } catch (e: Exception) {
                credentialsManager.clearTemporaryCredentials()
                val userMessage = when (e) {
                    is com.fergolde.velodrome.data.remote.SubsonicApiException ->
                        e.error.message
                    is java.net.UnknownHostException,
                    is java.net.ConnectException -> context.getString(R.string.error_no_connection)
                    is java.net.SocketTimeoutException -> context.getString(R.string.error_server_timeout)
                    is java.io.IOException,
                    is IllegalArgumentException -> context.getString(R.string.error_invalid_url)
                    else -> context.getString(R.string.error_network_generic)
                }
                AuthResult(success = false, error = userMessage)
            }
        }
    }
}