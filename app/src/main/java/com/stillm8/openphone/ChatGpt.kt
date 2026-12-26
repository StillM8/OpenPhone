package com.stillm8.openphone

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.util.UUID

/**
 * Sign in with ChatGPT, using OpenAI's flow for open-source apps that run locally:
 * https://developers.openai.com/siwc/token-sharing-open-source/sign-in
 */
class ChatGpt(context: Context) {
    private val config = Config(context)

    private fun account(): JSONObject? = config.secret("chatgpt").takeIf { it.isNotEmpty() }?.let(::JSONObject)
    private fun save(account: JSONObject) = config.setSecret("chatgpt", account.toString())

    val signedIn: Boolean get() = account()?.has("refresh_token") == true
    val email: String get() = account()?.optString("email").orEmpty()

    /** Blocks until the browser returns to the phone. Call from a background thread. */
    fun signIn(openBrowser: (String) -> Unit) {
        pending?.close()
        val loopback = InetAddress.getByName("127.0.0.1")
        val server = runCatching { ServerSocket(1455, 1, loopback) }.getOrElse { ServerSocket(0, 1, loopback) }
        pending = server
        server.use {
            server.soTimeout = 5 * 60_000
            val previous = account()
            val knownClient = previous?.optString("client_id")?.ifEmpty { null }
            val redirect = "http://127.0.0.1:${server.localPort}/auth/callback"
            val state = OAuth.random()
            val nonce = OAuth.random()
            val verifier = OAuth.random()
            openBrowser(OAuth.authorizeUrl(knownClient, config.hostId, redirect, state, nonce, verifier))

            val params = awaitCallback(server, state)
            params["error"]?.let { throw IllegalStateException("Sign-in was not approved ($it)") }
            val issued = params["client_id"]
            require(knownClient == null || issued == null || issued == knownClient) { "Unexpected client ID" }
            val clientId = requireNotNull(knownClient ?: issued) { "Registration was not completed" }
            // Keep the issued ID even if the exchange fails, so a retry does not register another app.
            save((previous ?: JSONObject()).put("client_id", clientId))

            val tokens = post(
                OAuth.TOKEN,
                mapOf(
                    "grant_type" to "authorization_code", "client_id" to clientId,
                    "code" to requireNotNull(params["code"]) { "No code returned" },
                    "code_verifier" to verifier, "redirect_uri" to redirect, "resource" to OAuth.RESOURCE,
                ),
            )
            val discovery = get("https://auth.openai.com/.well-known/openid-configuration")
            val claims = OAuth.verifyIdToken(
                tokens.getString("id_token"), get(discovery.getString("jwks_uri")),
                discovery.getString("issuer"), clientId, nonce, System.currentTimeMillis() / 1000,
            )
            val subject = previous?.optString("sub").orEmpty()
            require(subject.isEmpty() || subject == claims.getString("sub")) {
                "That is a different ChatGPT account. Use Sign out first."
            }
            require(OAuth.PLAN_SCOPE in tokens.optString("scope").split(' ')) {
                "Signed in, but plan usage was not allowed. Try again and allow it."
            }
            save(store(JSONObject().put("client_id", clientId).put("sub", claims.getString("sub"))
                .put("email", claims.optString("email")), tokens))
        }
    }

    private fun awaitCallback(server: ServerSocket, state: String): Map<String, String> {
        while (true) {
            server.accept().use { socket ->
                socket.soTimeout = 5_000
                val line = runCatching { socket.getInputStream().bufferedReader().readLine() }.getOrNull().orEmpty()
                val target = line.split(' ').getOrElse(1) { "" }
                val params = OAuth.query(target.substringAfter('?', ""))
                val ours = target.startsWith("/auth/callback?") && params["state"] == state
                val body = if (ours) "Done. Return to OpenPhone." else "Not found"
                socket.getOutputStream().write(
                    ("HTTP/1.1 ${if (ours) "200 OK" else "404 Not Found"}\r\nContent-Type: text/plain\r\n" +
                        "Content-Length: ${body.length}\r\nConnection: close\r\n\r\n$body").toByteArray(),
                )
                if (ours) return params
            }
        }
    }

    private fun store(account: JSONObject, tokens: JSONObject) = account
        .put("access_token", tokens.getString("access_token"))
        .put("refresh_token", tokens.optString("refresh_token").ifEmpty { account.getString("refresh_token") })
        .put("expires_at", System.currentTimeMillis() + tokens.optLong("expires_in", 3600) * 1000)

    /** Returns a valid access token, refreshing it first when it is about to expire. */
    fun accessToken(): String = synchronized(lock) {
        var account = checkNotNull(account()) { "Sign in with ChatGPT first" }
        if (account.optLong("expires_at") < System.currentTimeMillis() + 120_000) {
            val tokens = post(
                OAuth.TOKEN,
                mapOf(
                    "grant_type" to "refresh_token", "client_id" to account.getString("client_id"),
                    "refresh_token" to account.getString("refresh_token"), "resource" to OAuth.RESOURCE,
                ),
            )
            account = store(account, tokens)
            save(account)
        }
        account.getString("access_token")
    }

    data class ModelInfo(val slug: String, val name: String, val efforts: List<String>)

    /** Models this account can use. */
    fun models(): List<ModelInfo> {
        val list = get("${OAuth.RESOURCE}/models", accessToken()).getJSONArray("models")
        return (0 until list.length()).map { list.getJSONObject(it) }
            .filter { it.optString("visibility") == "list" }
            .map { ModelInfo(it.getString("slug"), it.optString("display_name", it.getString("slug")), Thinking.levels(it)) }
    }

    /** Revokes the session and clears tokens, keeping the registration. Returns false if revocation failed. */
    fun signOut(): Boolean {
        val account = account() ?: return true
        val revoked = runCatching {
            val url = get("https://auth.openai.com/.well-known/openid-configuration").getString("revocation_endpoint")
            val c = open(url)
            c.requestMethod = "POST"
            c.doOutput = true
            c.outputStream.use {
                it.write(OAuth.form(mapOf("token" to account.getString("refresh_token"),
                    "token_type_hint" to "refresh_token", "client_id" to account.getString("client_id"))).toByteArray())
            }
            c.responseCode == 200
        }.getOrDefault(false)
        config.setSecret("chatgpt", "")
        save(JSONObject().put("client_id", account.getString("client_id")))
        config.chatModel = ""
        return revoked
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        instanceFollowRedirects = false
    }

    private fun read(c: HttpURLConnection): JSONObject {
        val code = c.responseCode
        check(code == 200) { "ChatGPT sign-in error $code. Try signing in again." }
        return JSONObject(c.inputStream.bufferedReader().use { it.readText() })
    }

    private fun get(url: String, token: String? = null): JSONObject {
        val c = open(url)
        if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
        return read(c)
    }

    private fun post(url: String, values: Map<String, String>): JSONObject {
        val c = open(url)
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        c.outputStream.use { it.write(OAuth.form(values).toByteArray()) }
        return read(c)
    }

    private companion object {
        val lock = Any()
        @Volatile var pending: ServerSocket? = null
    }
}
