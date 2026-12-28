package com.orion.emu.itch

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Stores the user's itch.io API key encrypted with AndroidKeyStore AES/GCM. */
class ItchAccount(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("itch_account", Context.MODE_PRIVATE)

    fun name(): String? = preferences.getString("name", null)?.takeIf { preferences.contains("secret") }

    fun signedIn(): Boolean = preferences.contains("secret")

    /** 18+ tags need a signed-in account that turned them on; signing out clears the choice. */
    fun adultEnabled(): Boolean = signedIn() && preferences.getBoolean("show_adult", false)

    fun setAdult(on: Boolean) = preferences.edit().putBoolean("show_adult", on).apply()

    /** A browser sign-in carries only the permissions it asked for, unlike a key from the account settings. */
    fun browserLogin(): Boolean = preferences.getBoolean("browser", false)

    /** The sign-in in the clear, for a backup the player chose to put it in; null when signed out. */
    fun export(): JSONObject? = unsealed()?.put("browser", browserLogin())?.put("showAdult", adultEnabled())

    /** Signs in again from [export], sealing the key with this phone's own keystore. */
    fun adopt(saved: JSONObject): Boolean {
        val key = saved.optString("apiKey").ifBlank { return false }
        save(key, saved.optString("account"), saved.optString("username"), saved.optBoolean("browser"))
        setAdult(saved.optBoolean("showAdult"))
        return true
    }

    fun apiKey(): String? = unsealed()?.optString("apiKey")?.takeIf { it.isNotBlank() }

    private fun unsealed(): JSONObject? {
        val sealed = preferences.getString("secret", null) ?: return null
        val text = runCatching {
            val bytes = Base64.decode(sealed, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV))
            String(cipher.doFinal(bytes, IV, bytes.size - IV), Charsets.UTF_8)
        }.getOrNull() ?: return null
        return runCatching { JSONObject(text) }.getOrNull()
    }

    fun save(apiKey: String, accountId: String, userName: String, browser: Boolean = false) {
        val payload = JSONObject().put("apiKey", apiKey).put("account", accountId).put("username", userName).toString()
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        check(cipher.iv.size == IV)
        val sealed = cipher.iv + cipher.doFinal(payload.toByteArray(Charsets.UTF_8))
        preferences.edit()
            .putString("name", userName.ifBlank { "itch.io" })
            .putString("secret", Base64.encodeToString(sealed, Base64.NO_WRAP))
            .putBoolean("browser", browser)
            .apply()
    }

    fun clear() {
        preferences.edit().clear().apply()
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(STORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val STORE = "AndroidKeyStore"
        const val ALIAS = "orion.itch"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV = 12
    }
}

class ItchHttpException(val status: Int, message: String = "itch.io answered $status") : IOException(message)

class ItchSignedOut : IOException("Sign in to itch.io again.")

/**
 * HTTPS client for itch.io API and public catalog/store pages.
 */
class ItchSession(private val account: ItchAccount) {
    fun signedIn(): Boolean = account.signedIn()

    fun name(): String? = account.name()

    fun apiKey(): String? = account.apiKey()

    fun canSearch(): Boolean = account.signedIn() && !account.browserLogin()

    fun signIn(token: String): Pair<String, String> {
        val clean = token.trim()
        val (id, userName) = ItchApi.signIn(this, clean)
        account.save(clean, id, userName)
        return id to userName
    }

    fun signOut() {
        account.clear()
    }

    fun apiGet(url: String, tokenOverride: String? = null, limit: Int = 8 shl 20): String {
        val token = tokenOverride ?: account.apiKey() ?: throw ItchSignedOut()
        return get(url, headers = mapOf("Authorization" to "Bearer $token"), limit = limit, sendAuth = true)
    }

    fun pageGet(url: String, limit: Int = 4 shl 20): String =
        get(url, headers = mapOf("User-Agent" to MOBILE_UA), limit = limit, sendAuth = false)

    private fun get(url: String, headers: Map<String, String>, limit: Int, sendAuth: Boolean): String {
        var currentUrl = url
        repeat(10) {
            val parsed = URL(currentUrl)
            require(parsed.protocol == "https") { "itch.io requests require HTTPS" }
            val conn = (parsed.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 45_000
                headers.forEach { (k, v) ->
                    if (sendAuth || !k.equals("Authorization", ignoreCase = true)) {
                        setRequestProperty(k, v)
                    }
                }
            }
            try {
                val code = conn.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val loc = conn.getHeaderField("Location") ?: throw IOException("itch.io returned an invalid redirect")
                    val next = URL(parsed, loc)
                    require(next.protocol == "https") { "itch.io redirect requires HTTPS" }
                    // Strip Authorization if redirecting off api.itch.io
                    currentUrl = next.toString()
                    if (next.host != parsed.host) {
                        return get(currentUrl, headers.filterKeys { !it.equals("Authorization", ignoreCase = true) }, limit, sendAuth = false)
                    }
                    return@repeat
                }
                if (code == 401 || code == 403) {
                    if (sendAuth && currentUrl.startsWith("https://api.itch.io/")) throw ItchSignedOut()
                    throw ItchHttpException(code)
                }
                if (code !in 200..299) throw ItchHttpException(code)
                val stream = conn.inputStream
                val bytes = stream.readBytesBounded(limit)
                return String(bytes, Charsets.UTF_8)
            } finally {
                conn.disconnect()
            }
        }
        throw IOException("Too many redirects from itch.io")
    }

    companion object {
        const val MOBILE_UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/128.0.0.0 Mobile Safari/537.36"
    }
}

internal fun java.io.InputStream.readBytesBounded(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(64 * 1024)
    while (true) {
        val n = read(buf)
        if (n < 0) break
        check(out.size() + n <= limit) { "itch.io response exceeded size limit" }
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}
