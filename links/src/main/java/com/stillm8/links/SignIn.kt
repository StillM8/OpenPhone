package com.stillm8.links

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** The name under which a service knows this app. [secret] is only a formality for apps on a phone. */
data class AppId(val id: String, val secret: String = "")

/** Signs in with the browser, and keeps the sign-in fresh. Every function here waits, so call them from a background thread. */
internal class SignIn(private val app: String) {
    /** Where to go to sign in, what for, and what to ask. */
    class Place(val issuer: String, val authorize: String, val token: String, val register: String, val revoke: String, val resource: String, val scopes: List<String>, val ways: List<String>, val namesItself: Boolean)

    @Volatile private var open: ServerSocket? = null
    fun cancel() { runCatching { open?.close() } }

    /** Finds out from the server itself where its users sign in. */
    fun find(server: String, challenge: String): Place {
        val base = Http.origin(server); val path = URI(server).rawPath.orEmpty().trimEnd('/')
        val told = Regex("resource_metadata=\"([^\"]+)\"").find(challenge)?.groupValues?.get(1)
        val about = listOfNotNull(told, "$base/.well-known/oauth-protected-resource$path", "$base/.well-known/oauth-protected-resource").distinct().firstNotNullOfOrNull(::json)
        // A server can't have the key made out for somebody else.
        val resource = about?.optString("resource").orEmpty().ifEmpty { server }
        check(Http.origin(resource).equals(base, true)) { "Its sign-in is meant for another address" }
        val issuer = about?.optJSONArray("authorization_servers").strings().firstOrNull() ?: base
        val i = Http.origin(issuer); val p = URI(issuer).rawPath.orEmpty().trimEnd('/')
        val meta = listOf("$i/.well-known/oauth-authorization-server$p", "$i/.well-known/openid-configuration$p", "$i$p/.well-known/openid-configuration").distinct().firstNotNullOfOrNull(::json)
            ?: throw IllegalStateException("It doesn't say how to sign in")
        check(meta.optString("issuer").trimEnd('/') == issuer.trimEnd('/')) { "Its sign-in page isn't who it says it is" }
        val scopes = Regex("(?<![a-z_])scope=\"([^\"]+)\"").find(challenge)?.groupValues?.get(1)?.split(' ') ?: about?.optJSONArray("scopes_supported").strings()
        // Without this some give a sign-in that ends within the hour.
        val lasting = listOf("offline_access").filter { it in meta.optJSONArray("scopes_supported").strings() }
        return Place(issuer, meta.getString("authorization_endpoint"), meta.getString("token_endpoint"), meta.optString("registration_endpoint"), meta.optString("revocation_endpoint"),
            resource, (scopes + lasting).distinct(), meta.optJSONArray("token_endpoint_auth_methods_supported").strings(), meta.optBoolean("authorization_response_iss_parameter_supported"))
            .also { require(listOf(it.authorize, it.token).all(Http::allowed)) { "Its sign-in isn't safe" } }
    }

    private fun json(url: String) = runCatching { Http.send("GET", url, mapOf("Accept" to "application/json", "MCP-Protocol-Version" to Mcp.NEW)).takeIf { it.ok }?.let { JSONObject(it.text) } }.getOrNull()

    /** Opens the browser and waits until it comes back. Without [known], the app first introduces itself. */
    fun run(place: Place, known: AppId?, more: Map<String, String>, browse: (String) -> Unit): JSONObject {
        cancel()
        val here = InetAddress.getByName("127.0.0.1")
        ServerSocket(0, 4, here).use { door ->
            open = door
            door.soTimeout = 5 * 60_000
            val back = "http://127.0.0.1:${door.localPort}/callback"
            val me = known ?: register(place, back)
            val state = random(); val proof = random()
            val ask = linkedMapOf("client_id" to me.id, "response_type" to "code", "redirect_uri" to back, "state" to state, "code_challenge" to challenge(proof), "code_challenge_method" to "S256")
            if (place.scopes.isNotEmpty()) ask["scope"] = place.scopes.joinToString(" ")
            if (place.resource.isNotEmpty()) ask["resource"] = place.resource
            ask += more
            browse(place.authorize + (if ('?' in place.authorize) "&" else "?") + Http.form(ask))
            val got = try { await(door, state) } catch (e: SocketException) { throw Cancelled() } catch (e: SocketTimeoutException) { throw IllegalStateException("Nothing came back from the browser. Try again") }
            // Another sign-in page can't slip in an answer of its own.
            check(got["iss"]?.let { it.trimEnd('/') == place.issuer.trimEnd('/') } ?: !place.namesItself) { "The answer came from somewhere else" }
            got["error"]?.let { throw if (it == "access_denied") Cancelled() else IllegalStateException("It said no: ${got["error_description"] ?: it}".take(300)) }
            val form = linkedMapOf("grant_type" to "authorization_code", "code" to requireNotNull(got["code"]) { "It sent no code" }, "redirect_uri" to back, "code_verifier" to proof)
            if (place.resource.isNotEmpty()) form["resource"] = place.resource
            val way = when { me.secret.isEmpty() -> "none"; place.ways.isEmpty() || "client_secret_post" in place.ways -> "client_secret_post"; else -> "client_secret_basic" }
            val kept = JSONObject().put("client", me.id).put("secret", me.secret).put("way", way).put("token_url", place.token).put("revoke_url", place.revoke).put("resource", place.resource)
            return keep(kept, exchange(kept, form))
        }
    }

    class Cancelled : Exception("Not connected")

    private fun register(place: Place, back: String): AppId {
        check(place.register.isNotEmpty()) { "This service has to know the app beforehand, so it can't be connected with an address alone" }
        val body = JSONObject().put("client_name", app).put("redirect_uris", JSONArray(listOf(back))).put("grant_types", JSONArray(listOf("authorization_code", "refresh_token")))
            .put("response_types", JSONArray(listOf("code"))).put("application_type", "native")
            .put("token_endpoint_auth_method", if (place.ways.isEmpty() || "none" in place.ways) "none" else place.ways.firstOrNull { it == "client_secret_post" } ?: "client_secret_basic")
        val a = Http.send("POST", place.register, mapOf("Content-Type" to "application/json", "Accept" to "application/json"), body.toString())
        check(a.ok) { "It doesn't let new apps in (${a.code})" }
        return JSONObject(a.text).let { AppId(it.getString("client_id"), it.optString("client_secret")) }
    }

    private fun await(door: ServerSocket, state: String): Map<String, String> {
        while (true) door.accept().use { s ->
            s.soTimeout = 5_000
            val target = runCatching { s.getInputStream().bufferedReader().readLine() }.getOrNull().orEmpty().split(' ').getOrElse(1) { "" }
            val got = Http.query(target.substringAfter('?', ""))
            val ours = target.startsWith("/callback?") && got["state"] == state
            val page = if (!ours) "Not found" else "<!doctype html><meta name=viewport content=\"width=device-width\"><body style=\"font:20px sans-serif;margin:22vh 28px;color:#18233a\"><b>" +
                (if ("error" in got) "Not connected" else "Connected") + "</b><p>Go back to $app.</p>"
            val bytes = page.toByteArray()
            runCatching { s.getOutputStream().write("HTTP/1.1 ${if (ours) "200 OK" else "404 Not Found"}\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray() + bytes) }
            if (ours) return got
        }
    }

    /** For services that show a code to type in on their website. [show] gets the code and the address. */
    fun code(client: String, scopes: String, start: String, token: String, show: (String, String) -> Unit, going: () -> Boolean): JSONObject {
        val json = mapOf("Accept" to "application/json", "Content-Type" to "application/x-www-form-urlencoded")
        val a = JSONObject(Http.send("POST", start, json, Http.form(mapOf("client_id" to client, "scope" to scopes))).text)
        check(a.has("device_code")) { a.optString("error_description").ifEmpty { "It gave no code" } }
        show(a.getString("user_code"), a.getString("verification_uri"))
        var every = a.optInt("interval", 5); val end = System.currentTimeMillis() + a.optInt("expires_in", 900) * 1000L
        while (System.currentTimeMillis() < end) {
            for (i in 0 until every * 4) { if (!going()) throw Cancelled(); Thread.sleep(250) }
            // The connection may drop while the browser is in front.
            val r = try { JSONObject(Http.send("POST", token, json, Http.form(mapOf("client_id" to client, "device_code" to a.getString("device_code"), "grant_type" to "urn:ietf:params:oauth:grant-type:device_code"))).text) } catch (e: IOException) { continue }
            when (val e = r.optString("error")) {
                "" -> return keep(JSONObject().put("client", client).put("secret", "").put("way", "none").put("token_url", token), r)
                "authorization_pending" -> {}
                "slow_down" -> every = r.optInt("interval", every + 5)
                "access_denied" -> throw Cancelled()
                else -> throw IllegalStateException(r.optString("error_description").ifEmpty { e })
            }
        }
        throw IllegalStateException("The code ran out. Try again")
    }

    /** A sign-in that is good for at least two more minutes. */
    fun fresh(kept: JSONObject): JSONObject? {
        if (kept.optLong("until") == 0L || kept.optLong("until") > System.currentTimeMillis() + 120_000) return kept
        return renew(kept)
    }

    /** Null when the service no longer accepts it. */
    fun renew(kept: JSONObject): JSONObject? {
        val refresh = kept.optString("refresh").ifEmpty { return null }
        val form = linkedMapOf("grant_type" to "refresh_token", "refresh_token" to refresh)
        kept.optString("resource").takeIf { it.isNotEmpty() }?.let { form["resource"] = it }
        return try { keep(kept, exchange(kept, form)) } catch (e: Denied) { null }
    }

    private class Denied(message: String) : Exception(message)

    private fun exchange(kept: JSONObject, form: LinkedHashMap<String, String>): JSONObject {
        val a = Http.send("POST", kept.getString("token_url"), mapOf("Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json") + sign(kept, form), Http.form(form))
        val o = runCatching { JSONObject(a.text) }.getOrDefault(JSONObject())
        if (o.optString("access_token").isNotEmpty()) return o
        val why = o.optString("error_description").ifEmpty { o.optString("error") }.take(200)
        // Only a clear no ends the sign-in. A server with a problem gets another chance later.
        if (o.optString("error") in setOf("invalid_grant", "invalid_client", "unauthorized_client", "bad_refresh_token")) throw Denied(why)
        throw IOException("Signing in didn't work (${why.ifEmpty { a.code.toString() }})")
    }

    private fun sign(kept: JSONObject, form: MutableMap<String, String>): Map<String, String> {
        val id = kept.getString("client"); val secret = kept.optString("secret")
        if (kept.optString("way") == "client_secret_basic") {
            fun e(s: String) = Http.form(mapOf("a" to s)).substring(2)
            return mapOf("Authorization" to "Basic " + Base64.getEncoder().encodeToString("${e(id)}:${e(secret)}".toByteArray()))
        }
        form["client_id"] = id
        if (secret.isNotEmpty()) form["client_secret"] = secret
        return emptyMap()
    }

    private fun keep(kept: JSONObject, got: JSONObject) = JSONObject(kept.toString()).put("access", got.getString("access_token"))
        .put("refresh", got.optString("refresh_token").ifEmpty { kept.optString("refresh") }).put("scope", got.optString("scope").ifEmpty { kept.optString("scope") })
        .put("until", if (got.optLong("expires_in") > 0) System.currentTimeMillis() + got.optLong("expires_in") * 1000 else 0L)

    /** Tells the service that the sign-in is over. True when it said yes. */
    fun revoke(kept: JSONObject): Boolean {
        val url = kept.optString("revoke_url").ifEmpty { return false }
        val form = linkedMapOf("token" to kept.optString("refresh").ifEmpty { kept.optString("access") })
        return runCatching { Http.send("POST", url, mapOf("Content-Type" to "application/x-www-form-urlencoded") + sign(kept, form), Http.form(form), 10_000).ok }.getOrDefault(false)
    }

    /** GitHub has a way of its own. */
    fun revokeGithub(kept: JSONObject): Boolean {
        if (kept.optString("secret").isEmpty()) return false
        val me = Base64.getEncoder().encodeToString("${kept.getString("client")}:${kept.getString("secret")}".toByteArray())
        return runCatching { Http.send("DELETE", "https://api.github.com/applications/${kept.getString("client")}/token", mapOf("Authorization" to "Basic $me", "Accept" to "application/vnd.github+json", "Content-Type" to "application/json", "User-Agent" to app),
            JSONObject().put("access_token", kept.getString("access")).toString(), 10_000).ok }.getOrDefault(false)
    }

    companion object {
        private val b64 = Base64.getUrlEncoder().withoutPadding()
        fun random(): String = b64.encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })
        fun challenge(proof: String): String = b64.encodeToString(MessageDigest.getInstance("SHA-256").digest(proof.toByteArray()))
    }
}
