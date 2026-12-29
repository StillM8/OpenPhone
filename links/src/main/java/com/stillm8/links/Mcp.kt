package com.stillm8.links

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

/**
 * Talks to one server of the Model Context Protocol over HTTP. Tries the version of July 2026 first, where every request stands
 * alone, and falls back to the older ones that begin with a greeting.
 */
internal class Mcp(private val url: String, private val app: String, private val version: String) {
    /** The server wants a sign-in. [challenge] says where. */
    class Closed(val challenge: String) : IOException("Sign-in needed")
    class Refused(val code: Int, message: String) : IOException(message)

    private enum class Era { UNKNOWN, NEW, OLD }
    @Volatile private var era = Era.UNKNOWN
    @Volatile private var session = ""
    @Volatile private var spoken = OLD
    private val ids = AtomicInteger()

    fun tools(token: String?): List<JSONObject> {
        val all = ArrayList<JSONObject>(); var next = ""
        for (page in 0 until 20) {
            val r = ask("tools/list", JSONObject().apply { if (next.isNotEmpty()) put("cursor", next) }, token)
            r.optJSONArray("tools")?.let { l -> for (i in 0 until l.length()) l.optJSONObject(i)?.takeIf { it.optString("name").isNotEmpty() && mirrored(it.optJSONObject("inputSchema")) != null }?.let(all::add) }
            next = r.optString("nextCursor"); if (next.isEmpty()) break
        }
        return all
    }

    /** [answer] gets what the server wants to know from the user, and returns the chosen value or null for no. */
    fun call(name: String, args: JSONObject, schema: JSONObject, token: String?, answer: (Question) -> String?): Outcome {
        val base = JSONObject().put("name", name).put("arguments", args)
        val headers = mirrored(schema).orEmpty().mapNotNull { (path, header) -> dig(args, path)?.let { "Mcp-Param-$header" to safe(it) } }.toMap()
        var params = base
        repeat(4) {
            val r = ask("tools/call", params, token, headers)
            if (r.optString("resultType") != "input_required") return outcome(r)
            val replies = JSONObject()
            val asked = r.optJSONObject("inputRequests") ?: JSONObject()
            for (key in asked.keys()) {
                val request = asked.getJSONObject(key)
                val (question, field) = question(request) ?: return Outcome("It wants to know something this app can't ask: ${request.optJSONObject("params")?.optString("message").orEmpty().take(300)}", false)
                val chosen = answer(question)
                replies.put(key, if (chosen == null) JSONObject().put("action", "decline") else JSONObject().put("action", "accept").put("content", JSONObject().put(field, chosen)))
                if (chosen == null) {
                    // Told politely, so that it doesn't stay open there. What it says to that changes nothing.
                    runCatching { ask("tools/call", again(base, r, replies), token, headers) }
                    return Outcome(DECLINED, false)
                }
            }
            params = again(base, r, replies)
        }
        return Outcome("It kept asking", false)
    }

    private fun again(base: JSONObject, r: JSONObject, replies: JSONObject) = JSONObject(base.toString()).put("inputResponses", replies).apply { if (r.has("requestState")) put("requestState", r.get("requestState")) }

    private fun ask(method: String, params: JSONObject, token: String?, more: Map<String, String> = emptyMap()): JSONObject {
        if (era != Era.OLD) {
            val r = post(method, JSONObject(params.toString()).put("_meta", JSONObject()
                .put("io.modelcontextprotocol/protocolVersion", NEW).put("io.modelcontextprotocol/clientInfo", me())
                .put("io.modelcontextprotocol/clientCapabilities", JSONObject().put("elicitation", JSONObject().put("form", JSONObject())))), token, NEW, more)
            val error = r.second?.optJSONObject("error")
            val result = r.second?.optJSONObject("result")
            if (result != null) { era = Era.NEW; return result }
            // Only a server that knows the new version uses these numbers; any other refusal of the first try means it is an older one.
            if (era == Era.NEW || error != null && error.optInt("code") in KNOWN) throw refused(r.first, error)
            if (r.first.code >= 500) throw refused(r.first, error)
            era = Era.OLD
        }
        for (attempt in 0..1) {
            if (session.isEmpty()) greet(token)
            val r = post(method, params, token, spoken, more)
            r.second?.optJSONObject("result")?.let { return it }
            // Forgotten by the server, so it wants to be greeted again.
            if (attempt == 0 && (r.first.code == 404 || r.first.code == 400) && session != NONE) { session = ""; continue }
            throw refused(r.first, r.second?.optJSONObject("error"))
        }
        throw IOException("No answer")
    }

    private fun greet(token: String?) = synchronized(this) {
        if (session.isNotEmpty()) return@synchronized
        val (http, o) = post("initialize", JSONObject().put("protocolVersion", OLD).put("capabilities", JSONObject()).put("clientInfo", me()), token, null)
        val result = o?.optJSONObject("result") ?: throw refused(http, o?.optJSONObject("error"))
        spoken = result.optString("protocolVersion").ifEmpty { OLD }
        session = http.header("Mcp-Session-Id").ifEmpty { NONE }
        Http.send("POST", url, headers(token, spoken), JSONObject().put("jsonrpc", "2.0").put("method", "notifications/initialized").toString())
    }

    private fun me() = JSONObject().put("name", app).put("version", version)

    private fun headers(token: String?, version: String?) = buildMap {
        put("Content-Type", "application/json"); put("Accept", "application/json, text/event-stream"); put("User-Agent", "$app/${this@Mcp.version}")
        if (version != null) put("MCP-Protocol-Version", version)
        if (session.isNotEmpty() && session != NONE) put("Mcp-Session-Id", session)
        if (!token.isNullOrEmpty()) put("Authorization", "Bearer $token")
    }

    private fun post(method: String, params: JSONObject, token: String?, version: String?, more: Map<String, String> = emptyMap()): Pair<Http.Answer, JSONObject?> {
        val id = ids.incrementAndGet()
        val body = JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method).put("params", params)
        val extra = if (version != NEW) emptyMap() else more + ("Mcp-Method" to method) + (params.optString("name").takeIf { method == "tools/call" }?.let { mapOf("Mcp-Name" to safe(it)) } ?: emptyMap())
        val a = Http.send("POST", url, headers(token, version) + extra, body.toString(), 90_000) { e -> runCatching { JSONObject(e).let { it.opt("id")?.toString() == "$id" && (it.has("result") || it.has("error")) } }.getOrDefault(false) }
        if (a.code == 401 || a.code == 403 && "insufficient_scope" in a.header("WWW-Authenticate")) throw Closed(a.header("WWW-Authenticate"))
        return a to runCatching { JSONObject(a.text) }.getOrNull()
    }

    private fun refused(a: Http.Answer, error: JSONObject?) = Refused(a.code, error?.optString("message")?.ifEmpty { null }?.take(400) ?: when (a.code) {
        403 -> "It doesn't allow this"; 404 -> "Nothing answers at this address"; 429 -> "Too many requests. Try again later"
        in 500..599 -> "The service has a problem right now"; else -> "It didn't understand (${a.code})"
    })

    companion object {
        const val NEW = "2026-07-28"
        const val OLD = "2025-06-18"
        const val DECLINED = "The user said no"
        private const val NONE = "-"
        private val KNOWN = setOf(-32020, -32021, -32022)

        /** Header values are plain letters; anything else goes wrapped. */
        fun safe(s: String) = if (s.all { it in ' '..'~' } && s == s.trim() && !(s.startsWith("=?base64?") && s.endsWith("?="))) s
            else "=?base64?${Base64.getEncoder().encodeToString(s.toByteArray())}?="

        /** Which inputs also have to go in a header, by where they are. Null when the server wrote that down wrongly. */
        fun mirrored(schema: JSONObject?): List<Pair<List<String>, String>>? {
            val out = ArrayList<Pair<List<String>, String>>()
            fun walk(o: JSONObject?, at: List<String>): Boolean {
                val props = o?.optJSONObject("properties") ?: return true
                for (k in props.keys()) {
                    val p = props.optJSONObject(k) ?: continue
                    if (p.has("x-mcp-header")) {
                        val h = p.optString("x-mcp-header")
                        if (!Regex("[A-Za-z0-9!#$%&'*+.^_`|~-]+").matches(h) || p.optString("type") !in setOf("string", "integer", "boolean") || out.any { it.second.equals(h, true) }) return false
                        out.add(at + k to h)
                    }
                    if (!walk(p, at + k)) return false
                }
                return true
            }
            return if (walk(schema, emptyList())) out else null
        }

        private fun dig(args: JSONObject, path: List<String>): String? {
            var o: Any? = args
            for (k in path) o = (o as? JSONObject)?.opt(k)
            return o?.takeIf { it != JSONObject.NULL }?.toString()
        }

        /** What it wants to know, when that is one choice out of a few or a plain yes or no, and the name of the field for it. */
        fun question(request: JSONObject): Pair<Question, String>? {
            val p = request.optJSONObject("params") ?: return null
            if (request.optString("method") != "elicitation/create" || p.optString("mode", "form") != "form") return null
            val schema = p.optJSONObject("requestedSchema") ?: return null
            val fields = schema.optJSONObject("properties") ?: return null
            if (fields.length() != 1) return null
            val field = fields.keys().next(); val f = fields.getJSONObject(field)
            val values = f.optJSONArray("enum").strings(); val names = f.optJSONArray("enumNames").strings()
            val choices = if (values.isNotEmpty()) values.mapIndexed { i, v -> Question.Choice(v, names.getOrNull(i) ?: v) }
                else f.optJSONArray("oneOf")?.let { l -> List(l.length()) { l.getJSONObject(it) }.map { Question.Choice(it.optString("const"), it.optString("title").ifEmpty { it.optString("const") }) } } ?: return null
            return if (choices.isEmpty()) null else Question(plain(p.optString("message")), f.optString("title"), choices) to field
        }

        /** Without the signs of Markdown. */
        fun plain(s: String) = s.replace(Regex("\\[([^\\]]*)]\\([^)]*\\)"), "$1").replace(Regex("\\*\\*|__|`"), "").lines().joinToString("\n") { it.trimEnd().removePrefix("### ").removePrefix("## ").removePrefix("# ") }.trim()

        fun outcome(r: JSONObject): Outcome {
            val list = r.optJSONArray("content") ?: JSONArray()
            val text = List(list.length()) { list.optJSONObject(it) }.filterNotNull().mapNotNull { c ->
                when (c.optString("type")) {
                    "text" -> c.optString("text")
                    "resource" -> c.optJSONObject("resource")?.optString("text")
                    "resource_link" -> "${c.optString("name")}: ${c.optString("uri")}"
                    else -> "(${c.optString("type")}, not shown)"
                }?.ifEmpty { null }
            }.joinToString("\n").ifEmpty { r.opt("structuredContent")?.toString().orEmpty() }
            return Outcome(text.ifEmpty { "Done" }, !r.optBoolean("isError"), r.optJSONObject("structuredContent"))
        }
    }
}
