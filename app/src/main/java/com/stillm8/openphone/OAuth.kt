package com.stillm8.openphone

import org.json.JSONObject
import java.math.BigInteger
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

/** Pure helpers for Sign in with ChatGPT (OAuth + PKCE + OpenID Connect) and its event stream. */
object OAuth {
    const val AUTHORIZE = "https://auth.openai.com/api/accounts/authorize"
    const val TOKEN = "https://auth.openai.com/api/accounts/oauth/token"
    const val RESOURCE = "https://api.openai.com/v1"
    const val PLAN_SCOPE = "chatgpt.tokens.use.direct"
    const val SCOPES = "openid profile email offline_access resource.invoke $PLAN_SCOPE"
    const val NEW_CLIENT = "dynamic_agent_client"

    private val b64 = Base64.getUrlEncoder().withoutPadding()
    fun random(): String = b64.encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })
    fun challenge(verifier: String): String =
        b64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))

    fun form(values: Map<String, String>): String =
        values.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }

    fun query(q: String): Map<String, String> = q.split('&').filter { '=' in it }.associate {
        URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
    }

    fun authorizeUrl(clientId: String?, hostId: String, redirect: String, state: String, nonce: String, verifier: String): String {
        val p = linkedMapOf(
            "client_id" to (clientId ?: NEW_CLIENT),
            "ext_agent_host_id" to hostId,
            "response_type" to "code",
            "redirect_uri" to redirect,
            "scope" to SCOPES,
            "resource" to RESOURCE,
            "state" to state,
            "nonce" to nonce,
            "code_challenge_method" to "S256",
            "code_challenge" to challenge(verifier),
        )
        if (clientId == null) p["agent_name_hint"] = "OpenPhone"
        return "$AUTHORIZE?${form(p)}"
    }

    /** Verifies an RS256 ID token against the provider's published keys and returns its claims. */
    fun verifyIdToken(token: String, jwks: JSONObject, issuer: String, clientId: String, nonce: String?, nowSeconds: Long): JSONObject {
        val parts = token.split('.')
        require(parts.size == 3) { "Bad ID token" }
        val decoder = Base64.getUrlDecoder()
        val header = JSONObject(String(decoder.decode(parts[0])))
        require(header.getString("alg") == "RS256") { "Unexpected ID token algorithm" }
        val keys = jwks.getJSONArray("keys")
        val key = (0 until keys.length()).map { keys.getJSONObject(it) }
            .firstOrNull { it.optString("kid") == header.optString("kid") && it.optString("kty") == "RSA" }
        requireNotNull(key) { "Unknown signing key" }
        fun number(name: String) = BigInteger(1, decoder.decode(key.getString(name)))
        val public = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(number("n"), number("e")))
        val signature = Signature.getInstance("SHA256withRSA").apply {
            initVerify(public)
            update("${parts[0]}.${parts[1]}".toByteArray())
        }
        require(signature.verify(decoder.decode(parts[2]))) { "ID token signature is invalid" }
        val claims = JSONObject(String(decoder.decode(parts[1])))
        require(claims.getString("iss") == issuer) { "Wrong issuer" }
        val audience = claims.optJSONArray("aud")
        val audienceOk = if (audience != null) (0 until audience.length()).any { audience.getString(it) == clientId }
        else claims.getString("aud") == clientId
        require(audienceOk) { "Wrong audience" }
        require(claims.getLong("exp") > nowSeconds - 60) { "ID token expired" }
        require(nonce == null || claims.optString("nonce") == nonce) { "Wrong nonce" }
        return claims
    }

    /** Collects text from a Responses API event stream. Only response.completed counts as success. */
    /** True when a refusal is about the fast lane and not about something else. */
    fun refusesFast(code: Int, body: String) = code == 400 && ("service_tier" in body || "service tier" in body.lowercase())

    /** What OpenAI says is wrong with a request. It never holds anything the user said. */
    fun reason(body: String): String = runCatching { JSONObject(body).getJSONObject("error").let { "${it.optString("code")} ${it.optString("param")} ${it.optString("message")}" } }.getOrDefault(body).take(300)

    /** Which lane the last line of an answer says was used, or empty. */
    fun lane(line: String): String = runCatching {
        JSONObject(line.removePrefix("data:").trim()).getJSONObject("response").optString("service_tier")
    }.getOrDefault("")

    fun readStream(lines: Sequence<String>, onText: (String) -> Unit = {}): String {
        val text = StringBuilder()
        for (line in lines) {
            if (!line.startsWith("data:")) continue
            val data = line.removePrefix("data:").trim()
            if (!data.startsWith("{")) continue
            val event = JSONObject(data)
            when (val type = event.optString("type")) {
                "response.output_text.delta" -> { text.append(event.optString("delta")); onText(text.toString()) }
                "response.completed" -> return text.toString()
                "response.failed", "response.incomplete", "error" -> {
                    val error = event.optJSONObject("response")?.optJSONObject("error") ?: event.optJSONObject("error") ?: event
                    throw IllegalStateException("ChatGPT: ${error.optString("code").ifBlank { type }}")
                }
            }
        }
        throw IllegalStateException("The answer was cut off")
    }
}
