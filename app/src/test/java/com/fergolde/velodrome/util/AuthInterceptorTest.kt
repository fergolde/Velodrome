package com.fergolde.velodrome.util

import com.fergolde.velodrome.data.remote.NavidromeApi
import io.mockk.*
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class AuthInterceptorTest {

    private val credentialsManager: CredentialsManager = mockk()
    private val interceptor = AuthInterceptor(credentialsManager)

    @Before
    fun stubServerUrl() {
        // The host allowlist needs a configured server; without it no request
        // is ever considered on-server and no test below would be meaningful.
        every { credentialsManager.getServerUrl() } returns "https://server.com/"
    }

    private fun chainWithUrl(url: String): Interceptor.Chain {
        val request = Request.Builder().url(url.toHttpUrl()).build()
        val chain = mockk<Interceptor.Chain>()
        every { chain.request() } returns request
        return chain
    }

    private fun mockChainProceed(chain: Interceptor.Chain, code: Int = 200): Response {
        val response = mockk<Response>()
        every { response.code } returns code
        every { chain.proceed(any()) } returns response
        return response
    }

    @Test
    fun addsAuthParamsToRequest() {
        every { credentialsManager.getValidAuthParams() } returns Triple("user", "token123", "salt123")

        val chain = chainWithUrl("https://server.com/rest/ping.view")
        val response = mockChainProceed(chain)

        val result = interceptor.intercept(chain)

        val capturedRequest = slot<Request>()
        verify { chain.proceed(capture(capturedRequest)) }

        val url = capturedRequest.captured.url
        assertEquals("user", url.queryParameter("u"))
        assertEquals("token123", url.queryParameter("t"))
        assertEquals("salt123", url.queryParameter("s"))
        assertEquals(NavidromeApi.API_VERSION, url.queryParameter("v"))
        assertEquals(NavidromeApi.CLIENT_NAME, url.queryParameter("c"))
        assertEquals("json", url.queryParameter("f"))
    }

    @Test
    fun noAuthParams_skipsAuth() {
        every { credentialsManager.getValidAuthParams() } returns null

        val chain = chainWithUrl("https://server.com/rest/ping.view")
        val response = mockChainProceed(chain)

        val result = interceptor.intercept(chain)

        val capturedRequest = slot<Request>()
        verify { chain.proceed(capture(capturedRequest)) }

        val url = capturedRequest.captured.url
        assertNull(url.queryParameter("u"))
        assertNull(url.queryParameter("t"))
        assertNull(url.queryParameter("s"))
    }

    @Test
    fun response401_invalidatesAuth() {
        every { credentialsManager.getValidAuthParams() } returns Triple("user", "token", "salt")
        every { credentialsManager.invalidateAuth() } just runs

        val chain = chainWithUrl("https://server.com/rest/ping.view")
        val response = mockChainProceed(chain, 401)

        interceptor.intercept(chain)

        verify { credentialsManager.invalidateAuth() }
    }

    @Test
    fun response403_invalidatesAuth() {
        every { credentialsManager.getValidAuthParams() } returns Triple("user", "token", "salt")
        every { credentialsManager.invalidateAuth() } just runs

        val chain = chainWithUrl("https://server.com/rest/ping.view")
        val response = mockChainProceed(chain, 403)

        interceptor.intercept(chain)

        verify { credentialsManager.invalidateAuth() }
    }

    @Test
    fun response200_doesNotInvalidateAuth() {
        every { credentialsManager.getValidAuthParams() } returns Triple("user", "token", "salt")
        every { credentialsManager.invalidateAuth() } just runs

        val chain = chainWithUrl("https://server.com/rest/ping.view")
        val response = mockChainProceed(chain, 200)

        interceptor.intercept(chain)

        verify(exactly = 0) { credentialsManager.invalidateAuth() }
    }

    @Test
    fun preservesExistingQueryParams() {
        every { credentialsManager.getValidAuthParams() } returns Triple("user", "token", "salt")

        val chain = chainWithUrl("https://server.com/rest/ping.view?id=123&type=album")
        val response = mockChainProceed(chain)

        interceptor.intercept(chain)

        val capturedRequest = slot<Request>()
        verify { chain.proceed(capture(capturedRequest)) }

        val url = capturedRequest.captured.url
        assertEquals("123", url.queryParameter("id"))
        assertEquals("album", url.queryParameter("type"))
        assertEquals("user", url.queryParameter("u"))
    }

    @Test
    fun replacesExistingAuthParams_insteadOfDuplicatingThem() {
        every { credentialsManager.getValidAuthParams() } returns Triple("user", "new-token", "new-salt")

        val chain = chainWithUrl(
            "https://server.com/rest/getCoverArt.view?id=al-123&u=old-user&t=old-token&s=old-salt"
        )
        mockChainProceed(chain)

        interceptor.intercept(chain)

        val capturedRequest = slot<Request>()
        verify { chain.proceed(capture(capturedRequest)) }

        val url = capturedRequest.captured.url
        assertEquals(listOf("user"), url.queryParameterValues("u"))
        assertEquals(listOf("new-token"), url.queryParameterValues("t"))
        assertEquals(listOf("new-salt"), url.queryParameterValues("s"))
    }

    @Test
    fun response500_doesNotInvalidateAuth() {
        every { credentialsManager.getValidAuthParams() } returns Triple("user", "token", "salt")
        every { credentialsManager.invalidateAuth() } just runs

        val chain = chainWithUrl("https://server.com/rest/ping.view")
        val response = mockChainProceed(chain, 500)

        interceptor.intercept(chain)

        verify(exactly = 0) { credentialsManager.invalidateAuth() }
    }

    // ========= HOST ALLOWLIST =========

    @Test
    fun foreignHost_doesNotReceiveCredentials() {
        every { credentialsManager.getValidAuthParams() } returns Triple("user", "token123", "salt123")

        val chain = chainWithUrl("https://evil.example/rest/getCoverArt.view?id=al-1")
        mockChainProceed(chain)

        interceptor.intercept(chain)

        val capturedRequest = slot<Request>()
        verify { chain.proceed(capture(capturedRequest)) }

        val url = capturedRequest.captured.url
        assertNull(url.queryParameter("u"))
        assertNull(url.queryParameter("t"))
        assertNull(url.queryParameter("s"))
    }

    @Test
    fun foreignHost_doesNotLeakTokenEvenWhenCredentialsExist() {
        every { credentialsManager.getValidAuthParams() } returns Triple("user", "token123", "salt123")

        val chain = chainWithUrl("https://attacker.test/collect")
        mockChainProceed(chain)

        interceptor.intercept(chain)

        val capturedRequest = slot<Request>()
        verify { chain.proceed(capture(capturedRequest)) }
        val url = capturedRequest.captured.url.toString()
        assertFalse(url.contains("token123"))
        assertFalse(url.contains("salt123"))
    }

    @Test
    fun foreignHost_doesNotInvalidateAuthOn401() {
        // A third party answering 401 must not be able to clear the session
        // token the real server is still using.
        every { credentialsManager.getValidAuthParams() } returns Triple("user", "token", "salt")
        every { credentialsManager.invalidateAuth() } just runs

        val chain = chainWithUrl("https://evil.example/rest/ping.view")
        mockChainProceed(chain, 401)

        interceptor.intercept(chain)

        verify(exactly = 0) { credentialsManager.invalidateAuth() }
    }

    @Test
    fun subdomainOfConfiguredServer_isTreatedAsForeign() {
        every { credentialsManager.getValidAuthParams() } returns Triple("user", "token", "salt")

        val chain = chainWithUrl("https://evil.server.com.attacker.test/rest/ping.view")
        mockChainProceed(chain)

        interceptor.intercept(chain)

        val capturedRequest = slot<Request>()
        verify { chain.proceed(capture(capturedRequest)) }
        assertNull(capturedRequest.captured.url.queryParameter("t"))
    }

    @Test
    fun hostMatch_isCaseInsensitive() {
        every { credentialsManager.getServerUrl() } returns "https://Server.COM/"
        every { credentialsManager.getValidAuthParams() } returns Triple("user", "token", "salt")

        val chain = chainWithUrl("https://server.com/rest/ping.view")
        mockChainProceed(chain)

        interceptor.intercept(chain)

        val capturedRequest = slot<Request>()
        verify { chain.proceed(capture(capturedRequest)) }
        assertEquals("user", capturedRequest.captured.url.queryParameter("u"))
    }

    @Test
    fun sameHostAndSamePort_receivesCredentials() {
        // El host y el puerto del despliegue definen el servidor propio: si
        // ambos coinciden la petición es nuestra, aunque el puerto no sea el
        // estándar del esquema.
        every { credentialsManager.getServerUrl() } returns "https://server.com:4533/"
        every { credentialsManager.getValidAuthParams() } returns Triple("user", "token", "salt")

        val chain = chainWithUrl("https://server.com:4533/rest/ping.view")
        mockChainProceed(chain)

        interceptor.intercept(chain)

        val capturedRequest = slot<Request>()
        verify { chain.proceed(capture(capturedRequest)) }
        assertEquals("user", capturedRequest.captured.url.queryParameter("u"))
    }

    // ========= SCOPE: HOST + ESQUEMA + PUERTO =========

    @Test
    fun sameHostOnDifferentPort_doesNotReceiveCredentials() {
        // Otro puerto del mismo host puede ser un servicio ajeno escuchando en
        // la misma máquina: el token no viaja ahí.
        every { credentialsManager.getServerUrl() } returns "https://server.com:4533/"
        every { credentialsManager.getValidAuthParams() } returns Triple("user", "token123", "salt123")
        every { credentialsManager.invalidateAuth() } just runs

        val chain = chainWithUrl("https://server.com:8080/rest/ping.view")
        mockChainProceed(chain, 401)

        interceptor.intercept(chain)

        val capturedRequest = slot<Request>()
        verify { chain.proceed(capture(capturedRequest)) }
        val url = capturedRequest.captured.url
        assertNull(url.queryParameter("u"))
        assertNull(url.queryParameter("t"))
        assertNull(url.queryParameter("s"))
        assertFalse(url.toString().contains("token123"))
        // Un 401 de ese puerto ajeno tampoco puede invalidar la sesión real.
        verify(exactly = 0) { credentialsManager.invalidateAuth() }
    }

    @Test
    fun sameHostOnDifferentScheme_doesNotReceiveCredentials() {
        // Un downgrade a http expone el token en claro: el esquema forma parte
        // de la identidad del servidor configurado.
        every { credentialsManager.getServerUrl() } returns "https://server.com/"
        every { credentialsManager.getValidAuthParams() } returns Triple("user", "token123", "salt123")

        val chain = chainWithUrl("http://server.com/rest/ping.view")
        mockChainProceed(chain)

        interceptor.intercept(chain)

        val capturedRequest = slot<Request>()
        verify { chain.proceed(capture(capturedRequest)) }
        val url = capturedRequest.captured.url
        assertNull(url.queryParameter("u"))
        assertNull(url.queryParameter("t"))
        assertNull(url.queryParameter("s"))
    }

    @Test
    fun explicitDefaultPort_receivesCredentials() {
        // `:443` explícito y el puerto implícito de https son el mismo destino.
        every { credentialsManager.getServerUrl() } returns "https://server.com/"
        every { credentialsManager.getValidAuthParams() } returns Triple("user", "token", "salt")

        val chain = chainWithUrl("https://server.com:443/rest/ping.view")
        mockChainProceed(chain)

        interceptor.intercept(chain)

        val capturedRequest = slot<Request>()
        verify { chain.proceed(capture(capturedRequest)) }
        assertEquals("user", capturedRequest.captured.url.queryParameter("u"))
        assertEquals("token", capturedRequest.captured.url.queryParameter("t"))
    }

    @Test
    fun ipv6Server_receivesCredentials() {
        // La comparación por host textual partía `[::1]:4533` en `[`: un
        // servidor IPv6 quedaba fuera de su propio allowlist.
        every { credentialsManager.getServerUrl() } returns "http://[::1]:4533/"
        every { credentialsManager.getValidAuthParams() } returns Triple("user", "token", "salt")

        val chain = chainWithUrl("http://[::1]:4533/rest/ping.view")
        mockChainProceed(chain)

        interceptor.intercept(chain)

        val capturedRequest = slot<Request>()
        verify { chain.proceed(capture(capturedRequest)) }
        assertEquals("user", capturedRequest.captured.url.queryParameter("u"))
        assertEquals("token", capturedRequest.captured.url.queryParameter("t"))
    }

    @Test
    fun ipv6OtherPort_doesNotReceiveCredentials() {
        every { credentialsManager.getServerUrl() } returns "http://[::1]:4533/"
        every { credentialsManager.getValidAuthParams() } returns Triple("user", "token123", "salt123")

        val chain = chainWithUrl("http://[::1]:8080/rest/ping.view")
        mockChainProceed(chain)

        interceptor.intercept(chain)

        val capturedRequest = slot<Request>()
        verify { chain.proceed(capture(capturedRequest)) }
        assertNull(capturedRequest.captured.url.queryParameter("t"))
    }

    @Test
    fun scopeCheck_comparesSchemeHostAndEffectivePort() {
        // Cobertura directa de la función pura que usa el interceptor.
        assertTrue(
            isRequestForConfiguredServer(
                "https://server.com/",
                "https://server.com/rest/ping.view".toHttpUrl()
            )
        )
        assertTrue(
            isRequestForConfiguredServer(
                "https://server.com:4533",
                "https://server.com:4533/rest/ping.view".toHttpUrl()
            )
        )
        assertTrue(
            isRequestForConfiguredServer(
                "http://[::1]:4533",
                "http://[::1]:4533/rest/ping.view".toHttpUrl()
            )
        )

        assertFalse(
            isRequestForConfiguredServer(
                "https://server.com:4533/",
                "https://server.com:8080/rest/ping.view".toHttpUrl()
            )
        )
        assertFalse(
            isRequestForConfiguredServer(
                "https://server.com/",
                "http://server.com/rest/ping.view".toHttpUrl()
            )
        )
        assertFalse(
            isRequestForConfiguredServer(
                "http://[::1]:4533/",
                "http://[::1]:8080/rest/ping.view".toHttpUrl()
            )
        )
        assertFalse(
            isRequestForConfiguredServer(
                "https://evil.example/",
                "https://server.com/rest/ping.view".toHttpUrl()
            )
        )
        assertFalse(isRequestForConfiguredServer(null, "https://server.com/rest/ping.view".toHttpUrl()))
        assertFalse(
            isRequestForConfiguredServer(
                "not a url",
                "https://server.com/rest/ping.view".toHttpUrl()
            )
        )
    }

    @Test
    fun noConfiguredServer_doesNotAttachCredentials() {
        every { credentialsManager.getServerUrl() } returns null
        every { credentialsManager.getValidAuthParams() } returns Triple("user", "token", "salt")

        val chain = chainWithUrl("https://server.com/rest/ping.view")
        mockChainProceed(chain)

        interceptor.intercept(chain)

        val capturedRequest = slot<Request>()
        verify { chain.proceed(capture(capturedRequest)) }
        assertNull(capturedRequest.captured.url.queryParameter("t"))
    }
}
