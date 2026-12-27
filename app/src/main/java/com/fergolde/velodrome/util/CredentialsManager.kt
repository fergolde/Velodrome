package com.fergolde.velodrome.util

import android.content.SharedPreferences
import androidx.core.content.edit
import com.fergolde.velodrome.data.remote.NavidromeApi
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.HexFormat
import javax.inject.Inject
import javax.inject.Singleton


private const val STREAMING_BITRATE_ORIGINAL = 999

/** Scope used before any account is configured. */
const val NO_ACCOUNT_SCOPE = "anonymous"

/** 8 bytes of the digest is plenty to separate accounts and keeps keys short. */
private const val SCOPE_HASH_BYTES = 8


@Singleton
class CredentialsManager @Inject constructor(
    private val encryptedPrefs: SharedPreferences
) {


    private var cachedToken: String? = null
    private var cachedSalt: String? = null
    private var lastAuthTimestamp: Long = 0L
    private val SESSION_DURATION_MS = 3600_000L // 1 hora

    // Memoized credential fields: EncryptedSharedPreferences decrypts (AES) on
    // every getString, so a 200-cover grid would pay ~600 AES ops per screen.
    // Loaded once per invalidation instead.
    private var cachedUsername: String? = null
    private var cachedPassword: String? = null
    private var cachedServerUrl: String? = null
    private var credentialsLoaded = false

    // Scope de cuenta memoizado: depende solo de username/serverUrl, que ya
    // están cacheados y solo cambian tras invalidateAuth().
    private var cachedAccountScope: String? = null

    // In-memory credentials used during login ping; never persisted.
    private var tempUsername: String? = null
    private var tempPassword: String? = null
    private var tempServerUrl: String? = null

    private val KEY_USERNAME = "username"
    private val KEY_PASSWORD = "password"
    private val KEY_SERVER_URL = "server_url"

    // -------------------------
    // SESSION MANAGEMENT
    // -------------------------

    /**
     * Returns the (username, token, salt) triple for the current session, or
     * null when no credentials are available.
     *
     * The token/salt pair is memoized for [SESSION_DURATION_MS] to avoid one
     * MD5 per request. The pair is NOT persisted and is discarded on
     * [invalidateAuth]. Note that reuse bounds how often the app mints a new
     * token, not how long a leaked token stays valid: the server accepts a
     * token until the account password changes.
     */
    @Synchronized
    fun getValidAuthParams(): Triple<String, String, String>? {
        val username = tempUsername ?: getUsername() ?: return null
        val password = tempPassword ?: getPassword() ?: return null
        val now = System.currentTimeMillis()

        if (cachedToken != null && cachedSalt != null && (now - lastAuthTimestamp) < SESSION_DURATION_MS) {
            return Triple(username, cachedToken!!, cachedSalt!!)
        }

        val salt = NavidromeAuth.generateSalt()
        val token = NavidromeAuth.calculateToken(password, salt)

        cachedToken = token
        cachedSalt = salt
        lastAuthTimestamp = now

        return Triple(username, token, salt)
    }

    @Synchronized
    fun invalidateAuth() {
        cachedAccountScope = null
        cachedToken = null
        cachedSalt = null
        lastAuthTimestamp = 0
        // Force re-read of credentials from prefs on next access. This is the
        // single reset point; saveCredentials/clearCredentials both call it.
        credentialsLoaded = false
    }

    // -------------------------
    // PERSISTENCE
    // -------------------------

    /**
     * Sets in-memory credentials for the login ping. These are NOT persisted and
     * are cleared when the real credentials are saved or when login fails.
     */
    fun setTemporaryCredentials(username: String, password: String, serverUrl: String) {
        tempUsername = username
        tempPassword = password
        tempServerUrl = serverUrl
        invalidateAuth() // Force the interceptor to build a token from the new secrets.
    }

    /**
     * Clears temporary in-memory credentials and invalidates cached auth tokens.
     */
    fun clearTemporaryCredentials() {
        tempUsername = null
        tempPassword = null
        tempServerUrl = null
        invalidateAuth()
    }

    fun saveCredentials(username: String, password: String, serverUrl: String) {
        encryptedPrefs.edit {
            putString(KEY_USERNAME, username)
                .putString(KEY_PASSWORD, password)
                .putString(KEY_SERVER_URL, serverUrl)
        }
        clearTemporaryCredentials() // Wipe temp state; next read loads persisted values.
    }

    fun clearCredentials() {
        encryptedPrefs.edit { clear() }
        clearTemporaryCredentials()
    }

    private fun ensureCredentialsLoaded() {
        if (credentialsLoaded) return
        synchronized(this) {
            if (credentialsLoaded) return
            cachedUsername = encryptedPrefs.getString(KEY_USERNAME, null)
            cachedPassword = encryptedPrefs.getString(KEY_PASSWORD, null)
            cachedServerUrl = encryptedPrefs.getString(KEY_SERVER_URL, null)
            credentialsLoaded = true
        }
    }

    // --- Getters servidos desde caché (re-lee solo tras invalidateAuth) ---
    fun getUsername(): String? {
        ensureCredentialsLoaded()
        return cachedUsername
    }

    fun getPassword(): String? {
        ensureCredentialsLoaded()
        return cachedPassword
    }

    fun getServerUrl(): String? {
        tempServerUrl?.let { return it }
        ensureCredentialsLoaded()
        return cachedServerUrl
    }

    fun hasCredentials(): Boolean = !getUsername().isNullOrBlank() && !getPassword().isNullOrBlank() && !getServerUrl().isNullOrBlank()

    /**
     * Opaque identifier for the currently configured account + server, used to
     * partition on-disk caches so one account can never read another's data.
     *
     * A hash rather than the raw username/server so the value is safe to embed
     * in cache keys and filenames without leaking either. Returns
     * [NO_ACCOUNT_SCOPE] when nothing is configured yet, which keeps pre-login
     * requests from colliding with a real account's scope.
     *
     * Memoizado: el SHA-256 solo se recalcula tras [invalidateAuth], que es
     * el único punto de reset y al que llegan todas las mutaciones de
     * credenciales (save/clear/temporales y el 401 de AuthInterceptor).
     */
    @Synchronized
    fun getAccountScope(): String = cachedAccountScope ?: computeAccountScope().also { cachedAccountScope = it }

    private fun computeAccountScope(): String {
        val username = getUsername() ?: return NO_ACCOUNT_SCOPE
        val serverUrl = getServerUrl() ?: return NO_ACCOUNT_SCOPE
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$serverUrl|$username".toByteArray(Charsets.UTF_8))
        return HexFormat.of().formatHex(digest, 0, SCOPE_HASH_BYTES)
    }

    // -------------------------
    // URL HELPERS (Refactorizadas para usar la caché)
    // -------------------------

    /**
     * Cover-art URL WITHOUT auth params. Use this everywhere the URL is stored
     * in Media3 metadata or passed to Coil; the consumer adds authentication
     * separately so rotating tokens do not leak into cache keys or persisted URIs.
     */
    fun getCoverArtBaseUrl(coverArtId: String?, size: Int): String? {
        if (coverArtId.isNullOrBlank()) return null
        val serverUrl = getServerUrl() ?: return null

        return "${serverUrl.trimEnd('/')}/rest/getCoverArt.view" +
                "?id=${URLEncoder.encode(coverArtId, Charsets.UTF_8)}&size=$size" +
                "&v=${NavidromeApi.API_VERSION}&c=${NavidromeApi.CLIENT_NAME}"
    }

    /**
     * Stream URL WITHOUT auth params.
     *
     * The URI of a MediaItem is readable by any controller that connects to the
     * session, including untrusted watch companions, so credentials must never
     * be embedded here. [AuthInterceptor] appends `u`/`t`/`s` at request time.
     */
    fun getStreamUrl(trackId: String): String {
        val serverUrl = getServerUrl() ?: return ""

        return "${serverUrl.trimEnd('/')}/rest/stream.view" +
                "?id=${URLEncoder.encode(trackId, Charsets.UTF_8)}" +
                "&v=${NavidromeApi.API_VERSION}&c=${NavidromeApi.CLIENT_NAME}" +
                "&maxBitRate=$STREAMING_BITRATE_ORIGINAL" // Fuerza calidad original
    }
}
