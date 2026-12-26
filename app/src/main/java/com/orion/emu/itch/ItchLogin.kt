package com.orion.emu.itch

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Sign-in on itch.io's own page: OAuth authorization code with PKCE, so there is no client secret and no password here.
 */
object ItchLogin {
    sealed interface State {
        data object Idle : State
        data object Working : State
        data object Done : State
        data class Failed(val message: String) : State
    }

    /** Public by design: it only names the app that is asking. */
    private const val CLIENT_ID = "553ee4088808a11311a5919aa59e7a67"
    private const val REDIRECT = "orion://itch-callback"
    private const val SCOPE = "profile:me profile:owned game:view:uploads"
    private const val TOKEN_URL = "https://api.itch.io/oauth/token"
    private const val PENDING = "itch_login"

    val state = MutableStateFlow<State>(State.Idle)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

    private fun random() = encode(ByteArray(32).also { SecureRandom().nextBytes(it) })

    /** Opens the browser. The verifier is kept on disk, as Android may close Orion while the browser is in front. */
    fun start(context: Context) {
        val verifier = random()
        val expected = random()
        context.getSharedPreferences(PENDING, Context.MODE_PRIVATE).edit()
            .putString("verifier", verifier)
            .putString("state", expected)
            .apply()
        val challenge = encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
        val url = Uri.parse("https://itch.io/user/oauth").buildUpon()
            .appendQueryParameter("client_id", CLIENT_ID)
            .appendQueryParameter("scope", SCOPE)
            .appendQueryParameter("redirect_uri", REDIRECT)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("state", expected)
            .build()
        state.value = State.Idle
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url)) }
            .onFailure { state.value = State.Failed("No browser could be opened for itch.io.") }
    }

    /** Finishes a sign-in from the redirect. A redirect Orion did not ask for is ignored. */
    fun finish(context: Context, redirect: Uri) {
        val app = context.applicationContext
        val pending = app.getSharedPreferences(PENDING, Context.MODE_PRIVATE)
        val expected = pending.getString("state", null) ?: return
        val verifier = pending.getString("verifier", null) ?: return
        if (redirect.getQueryParameter("state") != expected) return
        pending.edit().clear().apply()
        val code = redirect.getQueryParameter("code")
        if (code.isNullOrBlank()) {
            state.value = State.Failed("itch.io sign-in was not approved.")
            return
        }
        state.value = State.Working
        scope.launch {
            try {
                val token = exchange(code, verifier)
                val account = ItchAccount(app)
                val (id, name) = ItchApi.profile(ItchSession(account), token)
                account.save(token, id, name, browser = true)
                state.value = State.Done
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                state.value = State.Failed(e.message ?: "itch.io sign-in failed.")
            }
        }
    }

    private fun exchange(code: String, verifier: String): String {
        val body = listOf(
            "grant_type" to "authorization_code",
            "client_id" to CLIENT_ID,
            "code" to code,
            "code_verifier" to verifier,
            "redirect_uri" to REDIRECT,
        ).joinToString("&") { (k, v) -> "$k=${Uri.encode(v)}" }
        val conn = (URL(TOKEN_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            instanceFollowRedirects = false
            connectTimeout = 15_000
            readTimeout = 30_000
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        }
        try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = conn.responseCode
            if (status !in 200..299) throw ItchHttpException(status)
            val answer = String(conn.inputStream.use { it.readBytesBounded(1 shl 20) }, Charsets.UTF_8)
            return JSONObject(answer).optString("access_token").takeIf { it.isNotBlank() }
                ?: error("itch.io did not return a sign-in token.")
        } finally {
            conn.disconnect()
        }
    }
}
