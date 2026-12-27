package com.fergolde.velodrome.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The account scope partitions every on-disk cache so a second account signing
 * in on the same device cannot read the first account's data.
 */
class AccountScopeTest {

    private fun managerWith(username: String?, serverUrl: String?): CredentialsManager =
        managerWithStore(username, serverUrl).first

    // Devuelve también el almacén para poder mutar las prefs guardadas
    // directamente y comprobar la recomputación tras invalidateAuth().
    private fun managerWithStore(
        username: String?,
        serverUrl: String?
    ): Pair<CredentialsManager, MutableMap<String, String>> {
        val prefs: android.content.SharedPreferences = io.mockk.mockk(relaxed = true)
        val editor: android.content.SharedPreferences.Editor = io.mockk.mockk(relaxed = true)
        val store = mutableMapOf<String, String>()
        io.mockk.every { prefs.edit() } returns editor
        io.mockk.every { editor.putString(any(), any()) } answers {
            store[firstArg()] = secondArg(); editor
        }
        io.mockk.every { editor.clear() } answers {
            store.clear(); editor
        }
        io.mockk.every { prefs.getString(any(), any()) } answers { store[firstArg()] ?: secondArg() }
        val manager = CredentialsManager(prefs)
        if (username != null && serverUrl != null) manager.saveCredentials(username, "pw", serverUrl)
        return manager to store
    }

    @Test
    fun `same account always resolves to the same scope`() {
        val a = managerWith("fernando", "https://music.example.com/").getAccountScope()
        val b = managerWith("fernando", "https://music.example.com/").getAccountScope()
        assertEquals(a, b)
    }

    @Test
    fun `different users on the same server get different scopes`() {
        val a = managerWith("fernando", "https://music.example.com/").getAccountScope()
        val b = managerWith("guest", "https://music.example.com/").getAccountScope()
        assertNotEquals(a, b)
    }

    @Test
    fun `same user on different servers gets different scopes`() {
        val a = managerWith("fernando", "https://one.example.com/").getAccountScope()
        val b = managerWith("fernando", "https://two.example.com/").getAccountScope()
        assertNotEquals(a, b)
    }

    @Test
    fun `scope does not leak the username or the server url`() {
        val scope = managerWith("fernando", "https://music.example.com/").getAccountScope()
        assertTrue(scope.none { it.isLetter() && it.isUpperCase() })
        assertTrue("scope must not contain the username", !scope.contains("fernando"))
        assertTrue("scope must not contain the host", !scope.contains("example"))
    }

    @Test
    fun `unconfigured account falls back to a stable sentinel`() {
        val manager = managerWith(null, null)
        assertEquals(NO_ACCOUNT_SCOPE, manager.getAccountScope())
    }

    @Test
    fun `known account resolves to the pinned scope value`() {
        // Valor fijado a partir de la salida de la implementación anterior
        // (joinToString con "%02x") para la cuenta del helper: serverUrl
        // "https://music.example.com/" y username "fernando", es decir el
        // string "https://music.example.com/|fernando". Si el formato
        // hexadecimal cambia, este test debe seguir pasando sin tocar el
        // valor: las claves de caché ya calculadas no deben cambiar.
        val scope = managerWith("fernando", "https://music.example.com/").getAccountScope()
        assertEquals("d862653a3dd234b0", scope)
    }

    @Test
    fun `scope is memoized and returns the same instance`() {
        // Hoy joinToString crea un String nuevo en cada llamada, así que
        // assertSame falla; tras memoizar, ambas llamadas devuelven la
        // misma instancia cacheada.
        val manager = managerWith("fernando", "https://music.example.com/")
        assertSame(manager.getAccountScope(), manager.getAccountScope())
    }

    @Test
    fun `saveCredentials with a different user or server changes the scope`() {
        val manager = managerWith("fernando", "https://music.example.com/")
        val original = manager.getAccountScope()

        manager.saveCredentials("guest", "pw", "https://music.example.com/")
        assertNotEquals(original, manager.getAccountScope())
        val byUser = manager.getAccountScope()

        manager.saveCredentials("guest", "pw", "https://other.example.com/")
        assertNotEquals(byUser, manager.getAccountScope())
    }

    @Test
    fun `clearCredentials returns the anonymous sentinel`() {
        val manager = managerWith("fernando", "https://music.example.com/")
        manager.getAccountScope()

        manager.clearCredentials()

        assertEquals(NO_ACCOUNT_SCOPE, manager.getAccountScope())
    }

    @Test
    fun `invalidateAuth recomputes the scope from the stored prefs`() {
        val (manager, store) = managerWithStore("fernando", "https://music.example.com/")
        val original = manager.getAccountScope()

        store["username"] = "guest"
        store["server_url"] = "https://other.example.com/"
        manager.invalidateAuth()

        val recomputed = manager.getAccountScope()
        assertEquals(
            managerWith("guest", "https://other.example.com/").getAccountScope(),
            recomputed
        )
        assertNotEquals(original, recomputed)
        // La recomputación vuelve a memoizar.
        assertSame(recomputed, manager.getAccountScope())
    }

    @Test
    fun `temporary credentials only affect scope through the temp server url`() {
        // tempUsername NO afecta al scope: getUsername() solo devuelve el
        // usuario guardado. getServerUrl() sí mira tempServerUrl, así que
        // setTemporaryCredentials solo cambia el scope cuando ya hay una
        // cuenta guardada y la URL temporal es distinta de la guardada.
        // Sin cuenta guardada, el scope sigue en NO_ACCOUNT_SCOPE.
        val anonymous = managerWith(null, null)
        anonymous.setTemporaryCredentials("fernando", "pw", "https://music.example.com/")
        assertEquals(NO_ACCOUNT_SCOPE, anonymous.getAccountScope())

        val manager = managerWith("fernando", "https://music.example.com/")
        val original = manager.getAccountScope()

        // Otro usuario temporal con la misma URL: el scope no cambia,
        // porque tempUsername no participa en el cálculo.
        manager.setTemporaryCredentials("otro", "pw", "https://music.example.com/")
        assertEquals(original, manager.getAccountScope())

        // URL temporal distinta: el scope sí cambia.
        manager.setTemporaryCredentials("fernando", "pw", "https://other.example.com/")
        assertNotEquals(original, manager.getAccountScope())
        assertEquals(
            managerWith("fernando", "https://other.example.com/").getAccountScope(),
            manager.getAccountScope()
        )

        // Al limpiar las temporales, el scope vuelve al de la cuenta guardada.
        manager.clearTemporaryCredentials()
        assertEquals(original, manager.getAccountScope())
    }

    @Test
    fun `audio cache keys are partitioned per account`() {
        val mine = NavidromeCacheKeyFactory.trackCacheKey("acct-1", "track-1")
        val theirs = NavidromeCacheKeyFactory.trackCacheKey("acct-2", "track-1")
        assertNotEquals(
            "a second account must not resolve the first account's cached audio",
            mine, theirs
        )
        assertEquals(NavidromeCacheKeyFactory.trackCacheKey("acct-1", "track-1"), mine)
    }
}
