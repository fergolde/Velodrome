package com.fergolde.velodrome.util

import com.fergolde.velodrome.data.remote.NavidromeApi
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Decide si [requestUrl] apunta al servidor configurado en [serverUrl].
 *
 * Compara esquema, host y puerto efectivo (el que OkHttp resuelve cuando la URL
 * no lo declara). Mientras el token Subsonic viaje en la URL, la comprobación
 * tiene que ser exacta: cualquier diferencia significa que la petición puede
 * acabar en manos de un tercero.
 *
 * Es una función pura y top-level para poder probarla en JVM.
 */
internal fun isRequestForConfiguredServer(serverUrl: String?, requestUrl: HttpUrl): Boolean {
    val configuredUrl = serverUrl?.trim()?.toHttpUrlOrNull() ?: return false
    return configuredUrl.scheme.equals(requestUrl.scheme, ignoreCase = true) &&
        configuredUrl.port == requestUrl.port &&
        configuredUrl.host.equals(requestUrl.host, ignoreCase = true)
}

/**
 * OkHttp Interceptor that adds Subsonic authentication parameters to requests
 * aimed at the configured server.
 *
 * Per Subsonic API requirements:
 * - u: username
 * - t: token (md5(password + salt))
 * - s: salt
 * - v: API version (1.16.1)
 * - c: client name (Velodrome)
 *
 * The token/salt pair is cached by [CredentialsManager] and reused until the
 * session window expires; it is never written to disk.
 *
 * Credentials are attached ONLY when the request scheme, host and port match
 * the configured server. This client is shared by Retrofit, Coil and ExoPlayer,
 * so a URL that originates outside the configured server (a `coverArt` value
 * returned by the server, a media URI pushed by an external MediaController, or
 * another port of the same host) would otherwise carry the account token to a
 * third party.
 */
@Singleton
class AuthInterceptor @Inject constructor(
    private val credentialsManager: CredentialsManager
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()

        if (!isRequestForConfiguredServer(originalRequest.url)) {
            return chain.proceed(originalRequest)
        }

        val authParams = credentialsManager.getValidAuthParams()
            ?: return chain.proceed(originalRequest)

        val (username, token, salt) = authParams

        val newUrl = originalRequest.url.newBuilder()
            .setQueryParameter("u", username)
            .setQueryParameter("t", token)
            .setQueryParameter("s", salt)
            .setQueryParameter("v", NavidromeApi.API_VERSION)
            .setQueryParameter("c", NavidromeApi.CLIENT_NAME)
            .setQueryParameter("f", "json")
            .build()

        val newRequest = originalRequest.newBuilder().url(newUrl).build()
        val response = chain.proceed(newRequest)

        // Si el servidor nos rechaza el token (401/403), invalidamos la caché
        if (response.code == 401 || response.code == 403) {
            credentialsManager.invalidateAuth()
        }

        return response
    }

    /**
     * Delega la comprobación de alcance en [isRequestForConfiguredServer], que
     * es pura y testeable en JVM.
     */
    private fun isRequestForConfiguredServer(requestUrl: HttpUrl): Boolean =
        isRequestForConfiguredServer(credentialsManager.getServerUrl(), requestUrl)
}
