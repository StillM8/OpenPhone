package com.stillm8.links

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.nio.file.Files

class Exchange(private val s: Socket) {
    private val input = s.getInputStream().buffered()
    private fun line(): String { val b = StringBuilder(); while (true) { val c = input.read(); if (c < 0 || c == 10) return b.toString().trimEnd('\r'); b.append(c.toChar()) } }
    private val first = line().split(' ')
    val method = first[0]
    val path = first.getOrElse(1) { "" }.substringBefore('?')
    val heads = generateSequence { line().ifEmpty { null } }.associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
    val body = ByteArray(heads["content-length"]?.toInt() ?: 0).also { b -> var n = 0; while (n < b.size) n += input.read(b, n, b.size - n) }.decodeToString()
    fun say(code: Int, o: Any, vararg h: Pair<String, String>) {
        val b = o.toString().toByteArray(); val all = mapOf("Content-Type" to "application/json") + h + mapOf("Content-Length" to "${b.size}", "Connection" to "close")
        s.getOutputStream().write("HTTP/1.1 $code x\r\n${all.entries.joinToString("") { "${it.key}: ${it.value}\r\n" }}\r\n".toByteArray() + b); s.close()
    }
}

/** A service on this computer, with a sign-in, that does what the real ones do. */
class Fake(private val old: Boolean = false, private val open: Boolean = false) {
    val log = ArrayList<String>()
    var good = "key-1"; var refresh = "again-1"; var renewals = 0; var dead = false; var broken = false; var issuer = ""; var resource = ""
    var session = "s1"; var answers = JSONObject(); var last = JSONObject(); val heads = ArrayList<Map<String, String>>()
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val base = "http://127.0.0.1:${server.localPort}"
    val url = "$base/mcp"
    /** More tools that only look, and what they say to what they are given. */
    val more = LinkedHashMap<String, (JSONObject) -> String>()

    init {
        fun serve(x: Exchange) {
            val path = x.path; val body = x.body; synchronized(log) { log += "${x.method} $path" }
            when {
                path == "/.well-known/oauth-protected-resource/mcp" -> x.say(200, JSONObject().put("resource", resource.ifEmpty { url }).put("authorization_servers", JSONArray(listOf(base))))
                path == "/.well-known/oauth-authorization-server" -> x.say(200, JSONObject().put("issuer", issuer.ifEmpty { base }).put("authorization_endpoint", "$base/authorize").put("token_endpoint", "$base/token")
                    .put("registration_endpoint", "$base/register").put("revocation_endpoint", "$base/revoke").put("token_endpoint_auth_methods_supported", JSONArray(listOf("none"))).put("authorization_response_iss_parameter_supported", true))
                path == "/register" -> { last = JSONObject(body); x.say(201, JSONObject().put("client_id", "me")) }
                path == "/token" -> {
                    val f = Http.query(body)
                    if (broken) x.say(503, "busy")
                    else if (f["grant_type"] == "refresh_token") {
                        renewals++
                        if (dead || f["refresh_token"] != refresh) x.say(400, JSONObject().put("error", "invalid_grant"))
                        else { good = "key-${renewals + 1}"; refresh = "again-${renewals + 1}"; x.say(200, JSONObject().put("access_token", good).put("refresh_token", refresh).put("expires_in", 3600)) }
                    } else if (SignIn.challenge(f["code_verifier"].orEmpty()) != wanted || f["code"] != "c0de" || f["resource"] != url) x.say(400, JSONObject().put("error", "invalid_grant"))
                    else x.say(200, JSONObject().put("access_token", good).put("refresh_token", refresh).put("expires_in", 3600).put("token_type", "bearer"))
                }
                path == "/revoke" -> x.say(200, "")
                path == "/mcp" -> mcp(x, JSONObject(body))
                else -> x.say(404, "")
            }
        }
        Thread { runCatching { while (true) { val c = server.accept(); Thread { runCatching { serve(Exchange(c)) }.onFailure { it.printStackTrace() } }.start() } } }.apply { isDaemon = true }.start()
    }

    private var wanted = ""
    /** What a person does in the browser. */
    fun browser(url: String, answer: String = "code=c0de", iss: String = base, state: String? = null): Int {
        val q = Http.query(url.substringAfter('?')); wanted = q.getValue("code_challenge")
        assertEquals("S256", q["code_challenge_method"]); assertEquals(this.url, q["resource"]); assertTrue(q.getValue("redirect_uri").startsWith("http://127.0.0.1:"))
        val c = URL(q["redirect_uri"] + "?$answer&state=${state ?: q["state"]}&iss=$iss").openConnection() as HttpURLConnection
        return c.responseCode
    }

    private fun mcp(x: Exchange, o: JSONObject) {
        val method = o.getString("method"); val h = x.heads; synchronized(log) { log += method; heads += h }
        if (!open && h["authorization"] != "Bearer $good") return x.say(401, "", "WWW-Authenticate" to "Bearer resource_metadata=\"$base/.well-known/oauth-protected-resource/mcp\", scope=\"look change\"")
        fun result(r: JSONObject) = JSONObject().put("jsonrpc", "2.0").put("id", o.opt("id")).put("result", r)
        if (old) {
            if (method == "initialize") return x.say(200, result(JSONObject().put("protocolVersion", "2025-03-26")), "Mcp-Session-Id" to session)
            if (h["mcp-session-id"] != session) return x.say(if (h["mcp-session-id"] == null) 400 else 404, "{\"error\":{\"code\":-32000,\"message\":\"no session\"}}")
            if (method.startsWith("notifications/")) return x.say(202, "")
        } else if (h["mcp-protocol-version"] != Mcp.NEW || h["mcp-method"] != method) return x.say(400, "{\"error\":{\"code\":-32020,\"message\":\"header\"}}")
        if (method == "tools/list") {
            val look = JSONObject().put("name", "look").put("description", "Looks\nthings up").put("inputSchema", JSONObject("""{"type":"object","required":["q"],"properties":{"n":{"type":"integer"},"q":{"type":"string","x-mcp-header":"Q"},"kind":{"enum":["a","b"]}}}""")).put("annotations", JSONObject().put("readOnlyHint", true))
            val change = JSONObject().put("name", "change").put("description", "Changes").put("inputSchema", JSONObject("""{"type":"object","properties":{}}"""))
            val bad = JSONObject().put("name", "bad").put("inputSchema", JSONObject("""{"type":"object","properties":{"a":{"type":"string","x-mcp-header":"no good"}}}"""))
            return if (o.getJSONObject("params").has("cursor")) x.say(200, result(JSONObject().put("tools", JSONArray(listOf(change, bad)))))
                else x.say(200, result(JSONObject().put("tools", JSONArray(listOf(look) + more.keys.map { JSONObject().put("name", it).put("description", it).put("inputSchema", JSONObject()).put("annotations", JSONObject().put("readOnlyHint", true)) })).put("nextCursor", "2")))
        }
        val p = o.getJSONObject("params"); last = p
        if (!old && p.getString("name") == "change" && !p.has("inputResponses")) return x.say(200, result(JSONObject().put("resultType", "input_required").put("requestState", "st").put("inputRequests", JSONObject().put("approval_choice",
            JSONObject().put("method", "elicitation/create").put("params", JSONObject().put("mode", "form").put("message", "**To** Ali").put("requestedSchema", JSONObject("""{"type":"object","properties":{"approval_choice":{"type":"string","title":"Allow?","enum":["ALLOW_ONCE","DENY_ONCE"],"enumNames":["Allow once","Don't allow"]}}}""")))))))
        if (p.has("inputResponses")) answers = p.getJSONObject("inputResponses")
        // As a stream, with something else in it first.
        val done = result(JSONObject().put("content", JSONArray(listOf(JSONObject().put("type", "text").put("text", more[p.getString("name")]?.invoke(p.getJSONObject("arguments")) ?: "Found ${p.optJSONObject("arguments")?.optString("q")}")))))
        x.say(200, ": hello\n\nevent: message\ndata: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\"}\n\nevent: message\ndata: ${done}\n\n", "Content-Type" to "text/event-stream; charset=utf-8")
    }

    fun stop() = server.close()
}

class LinksTest {
    private class Box : Store { val all = HashMap<String, String>(); override fun get(name: String) = all[name]?.let(::JSONObject); override fun set(name: String, value: JSONObject?) { if (value == null) all.remove(name) else all[name] = value.toString() }; override fun names() = all.keys.toSet() }
    private val box = Box()
    private val folder: File = Files.createTempDirectory("links").toFile()
    private val links = Links("Test app", "1", box, folder, emptyMap())
    private var fake = Fake()
    private fun use(f: Fake) { fake.stop(); fake = f }
    private fun join(): String { val s = links.add("Mine", fake.url); links.connect(s.id) { url -> Thread { fake.browser(url) }.start() }; return s.id }
    private fun tool(id: String, name: String) = links.tools(id).first { it.name == name }
    private val nobody: (Question) -> String? = { fail("Nothing to ask"); null }
    private fun expire(id: String) = box.set("at.$id", box.get("at.$id")!!.put("until", 1L))
    @After fun end() { fake.stop(); folder.deleteRecursively() }

    @Test fun signsInAndUsesATool() {
        val id = join()
        assertEquals(listOf(id), links.connected.map { it.id })
        assertEquals("native", fake.last.getString("application_type"))
        assertEquals(listOf("look", "change"), links.tools(id).map { it.name })
        assertTrue(tool(id, "look").reads); assertFalse(tool(id, "change").reads); assertTrue(tool(id, "change").destroys)
        tool(id, "look").line().let { assertTrue(it, it.startsWith("look(q: string, ") && "n?: integer" in it && "kind?: a|b" in it && it.endsWith("): Looks things up")) }
        assertEquals("Found café", links.call(tool(id, "look"), JSONObject().put("q", "café"), nobody).text)
        assertEquals("=?base64?Y2Fmw6k=?=", fake.heads.last()["mcp-param-q"]); assertEquals("look", fake.heads.last()["mcp-name"])
        // Another start of the app still knows it.
        assertEquals(2, Links("Test app", "1", box, folder, emptyMap()).tools(id).size)
    }

    private fun day(d: Int, h: Int = 0) = java.time.LocalDate.of(2026, 12, 29).plusDays(d.toLong()).atTime(h, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test fun showsAServiceOnceAnAiKnowsHow() {
        val asked = ArrayList<String>(); val sent = ArrayList<JSONObject>()
        fake.more["boards"] = { """{"boards":[{"id":7,"name":"Ayesha's shop"},{"id":8,"name":"Home"}]}""" }
        fake.more["cards"] = { a -> sent += a; if (a.getString("board") == "8") """{"cards":[]}""" else """Here you go:
            {"cards":[{"uid":"a","label":"Ring **Ayesha Khan**","due":{"on":"2026-12-29"},"at":"17:30","state":"open","with":[{"mail":"ayesha@example.com"}],"page":"https://x.example/a"},
            {"uid":"b","label":"Paid","due":{"on":"2026-12-29"},"state":"closed"},{"uid":"c","label":"Some day","due":null,"state":"open","page":"javascript:alert(1)"},{"uid":"d","label":"Next month","due":{"on":"2027-02-10"},"state":"open"}]}""" }
        val id = join()
        val feed = Feed(links) { q ->
            asked += q
            when (asked.size) {
                1 -> """{"tool":"nothing"}"""
                2 -> "```json\n{\"tool\":\"cards\",\"args\":{\"board\":\"{each}\",\"until\":\"{to_date}\",\"since\":\"{from_ms}\"},\"each\":{\"tool\":\"boards\",\"args\":{}}}\n```"
                3 -> """{"list":"boards","id":"id"}"""
                4 -> """{"kind":"task","list":"cards","title":"nope"}"""
                else -> """{"kind":"task","list":"cards","id":"uid","title":"label","start":["due.on"],"time":"at","done":{"path":"state","values":["closed"]},"people":["with[].mail"],"link":"page"}"""
            }
        }
        assertEquals(Feed.State.NEEDS_AI, feed.state(id)); assertEquals(Feed.State.NEEDS_KEY, Feed(links).state(id))
        feed.show(id)
        assertEquals(Feed.State.ON, feed.state(id)); assertEquals(5, asked.size); assertEquals(listOf(id), feed.shown.map { it.id })
        // Nothing anybody wrote goes to the AI, only what kind of thing is where.
        assertTrue(asked.none { "Ayesha" in it || "Paid" in it || "2026-12-29" in it || "example.com" in it || "17:30" in it })
        assertTrue(asked[3], "\"label\":\"<text>\"" in asked[3] && "\"on\":\"<date>\"" in asked[3] && "\"state\":\"closed\"" in asked[3])
        assertTrue("change" !in asked[0].substringAfter("Tools:"))

        // Without any AI from here on, also after a new start.
        val list = Feed(Links("Test app", "1", box, folder, emptyMap()), { throw AssertionError("asked again") }).items(id, day(0), day(3))
        assertEquals(listOf("Ring Ayesha Khan", "Some day"), list.map { it.title })
        assertEquals(day(0, 17) + 1_800_000, list[0].start); assertFalse(list[0].allDay); assertEquals(listOf("ayesha@example.com"), list[0].people)
        assertEquals("https://x.example/a", list[0].link); assertEquals("", list[1].link); assertNull(list[1].start)
        sent.last().let { assertEquals("2027-01-01", it.getString("until")); assertEquals(day(0), it.getLong("since")) }

        feed.hide(id); assertEquals(Feed.State.NEEDS_AI, feed.state(id))
        asked.clear(); feed.show(id); links.disconnect(id); assertTrue(feed.shown.isEmpty()); assertTrue(box.names().none { it.startsWith("feed") })
    }

    @Test fun saysWhyAServiceCannotBeShown() {
        val id = join()
        fun why(answer: String) = runCatching { Feed(links) { answer }.show(id) }.exceptionOrNull()!!.message!!
        assertEquals("Mine has no events or to-dos to show", why("""{"none":true}"""))
        assertEquals("It answers in sentences, which can't be shown as a list", why("""{"tool":"look","args":{"q":"x"}}"""))
        assertEquals("The AI gave an answer that makes no sense. Try again", why("sorry"))
        assertEquals("The AI couldn't work out how to show Mine", why("""{"tool":"change"}"""))
        assertFalse(box.names().any { it.startsWith("feed") })
    }

    @Test fun anAppThatOnlyLooksCannotChange() {
        val id = join(); val change = tool(id, "change")
        val shy = Links("Test app", "1", box, folder, emptyMap(), listOf(Catalog.GITHUB), true)
        assertEquals(listOf("github", id), shy.all.map { it.id }); assertEquals(listOf("look"), shy.tools(id).map { it.name })
        assertThrows(IllegalStateException::class.java) { shy.call(change, JSONObject(), nobody) }
    }

    @Test fun readsTimes() {
        assertEquals(day(0) to true, Feed.moment("2026-12-29")); assertEquals(day(0) to true, Feed.moment("2026-12-29T00:00:00.000Z"))
        assertEquals(day(0, 9) to false, Feed.moment("2026-12-29T09:00:00")); assertEquals(1798534800000L to false, Feed.moment("2026-12-29T14:00:00+05:00"))
        assertEquals(1798534800000L to false, Feed.moment("1798534800")); assertEquals(1798534800000L to false, Feed.moment("1798534800000"))
        assertNull(Feed.moment("next week")); assertNull(Feed.moment("12"))
    }

    @Test fun asksThePersonAndTakesNoForNo() {
        val id = join(); var seen: Question? = null
        assertTrue(links.call(tool(id, "change"), JSONObject()) { seen = it; "ALLOW_ONCE" }.ok)
        assertEquals(Question("To Ali", "Allow?", listOf(Question.Choice("ALLOW_ONCE", "Allow once"), Question.Choice("DENY_ONCE", "Don't allow"))), seen)
        assertEquals("""{"approval_choice":{"action":"accept","content":{"approval_choice":"ALLOW_ONCE"}}}""", fake.answers.toString().let { JSONObject(it).toString() })
        assertEquals("st", fake.last.getString("requestState"))
        val no = links.call(tool(id, "change"), JSONObject()) { null }
        assertFalse(no.ok); assertEquals(Mcp.DECLINED, no.text); assertEquals("decline", fake.answers.getJSONObject("approval_choice").getString("action"))
    }

    @Test fun onlyLooksWhenToldSo() {
        val id = join(); val change = tool(id, "change")
        links.setReadsOnly(id, true)
        assertEquals(listOf("look"), links.tools(id).map { it.name })
        assertThrows(IllegalStateException::class.java) { links.call(change, JSONObject(), nobody) }
        assertFalse("tools/call" in fake.log)
    }

    @Test fun renewsOnceForAllAndWritesItDown() {
        val id = join(); expire(id)
        val all = (1..6).map { Thread { links.call(tool(id, "look"), JSONObject().put("q", "x"), nobody) }.apply { start() } }; all.forEach { it.join() }
        assertEquals(1, fake.renewals); assertEquals("again-2", box.get("at.$id")!!.getString("refresh"))
        // Refused although it should still be good.
        fake.good = "other"; assertTrue(links.call(tool(id, "look"), JSONObject().put("q", "x"), nobody).ok); assertEquals(2, fake.renewals)
    }

    @Test fun saysWhenTheSignInIsOver() {
        val id = join(); expire(id); fake.broken = true
        // Trouble at their end is not the end of the sign-in.
        assertThrows(java.io.IOException::class.java) { links.call(tool(id, "look"), JSONObject().put("q", "x"), nobody) }; assertFalse(links.isStale(id))
        fake.broken = false; fake.dead = true
        assertThrows(SignedOut::class.java) { links.call(tool(id, "look"), JSONObject().put("q", "x"), nobody) }; assertTrue(links.isStale(id)); assertTrue(links.isConnected(id))
        links.connect(id) { url -> fake.dead = false; Thread { fake.browser(url) }.start() }; assertFalse(links.isStale(id))
    }

    @Test fun signsOutOfWhatIsNoLongerOffered() {
        val box = Box(); box.set("at.notion", JSONObject().put("access", "a")); box.set("at.github", JSONObject().put("access", "b").put("client", "c"))
        val l = Links("Test", "1", box, File(System.getProperty("java.io.tmpdir"), "tidy" + System.nanoTime()).apply { mkdirs() }, emptyMap(), listOf(Catalog.GITHUB))
        l.tidy()
        assertEquals(setOf("at.github"), box.names())
    }

    @Test fun disconnects() {
        val id = join(); assertTrue(links.disconnect(id))
        assertTrue("POST /revoke" in fake.log); assertTrue(links.connected.isEmpty()); assertTrue(links.tools(id).isEmpty()); assertTrue(folder.list()!!.isEmpty())
        links.remove(id); assertNull(links.service(id))
    }

    @Test fun talksToOlderServers() {
        use(Fake(old = true)); val id = join()
        assertEquals("Found x", links.call(tool(id, "look"), JSONObject().put("q", "x"), nobody).text)
        assertEquals("2025-03-26", fake.heads.last()["mcp-protocol-version"])
        fake.session = "s2"; assertTrue(links.call(tool(id, "look"), JSONObject().put("q", "x"), nobody).ok)
    }

    @Test fun someNeedNoSignIn() {
        use(Fake(open = true)); val s = links.add("Open", fake.url); links.connect(s.id) { fail("No browser needed") }
        assertTrue(links.call(tool(s.id, "look"), JSONObject().put("q", "x"), nobody).ok); assertTrue(links.disconnect(s.id))
    }

    @Test fun takesAKey() {
        val s = links.add("Mine", fake.url)
        assertThrows(IllegalStateException::class.java) { links.connectWithKey(s.id, "wrong") }; assertFalse(links.isConnected(s.id))
        assertThrows(IllegalArgumentException::class.java) { links.connectWithKey(s.id, "a\nb") }
        links.connectWithKey(s.id, " key-1 "); assertEquals(2, links.tools(s.id).size)
    }

    @Test fun trustsNobodyElse() {
        val s = links.add("Mine", fake.url)
        fun tries(browse: (String) -> Unit) = assertThrows(Exception::class.java) { links.connect(s.id, emptySet(), browse) }.also { assertFalse(links.isConnected(s.id)) }
        tries { url -> Thread { fake.browser(url, iss = "https://evil.example") }.start() }
        tries { url -> Thread { fake.browser(url, "error=access_denied") }.start() }.let { assertTrue(it is SignIn.Cancelled) }
        // An answer that isn't to our question is left alone, and the real one still counts.
        tries { url -> Thread { assertEquals(404, fake.browser(url, state = "guess")); links.cancel() }.start() }
        fake.issuer = "https://evil.example"; tries { fail("No page for that") }; fake.issuer = ""
        fake.resource = "https://evil.example/mcp"; tries { fail("No page for that") }
        assertThrows(IllegalArgumentException::class.java) { links.add("x", "http://example.com/mcp") }
        assertThrows(IllegalArgumentException::class.java) { links.add("x", "https://a@example.com/mcp") }
    }

    @Test fun anAppWithItsOwnIdsNeedsOneTap() {
        val ready = Links("Test app", "1", box, folder, mapOf("google" to AppId("g.apps.googleusercontent.com", "s"), "github" to AppId("hub", "s")))
        assertTrue(ready.canSignIn("google")); assertTrue(ready.canSignIn("github")); assertTrue(ready.hasOwnId("github")); assertFalse(links.canSignIn("github")); assertFalse(links.canSignIn("google"))
        fun page(id: String): String { var at = ""; assertThrows(SignIn.Cancelled::class.java) { ready.connect(id) { at = it; ready.cancel() } }; return at }
        val hub = page("github"); val q = Http.query(hub.substringAfter('?'))
        assertTrue(hub.startsWith("https://github.com/login/oauth/authorize?")); assertEquals("hub", q["client_id"]); assertEquals("S256", q["code_challenge_method"]); assertTrue("repo" in q.getValue("scope")); assertTrue(q.getValue("redirect_uri").endsWith("/callback"))
        assertFalse("secret" in hub)
        val google = page("google"); assertEquals("select_account consent", Http.query(google.substringAfter('?'))["prompt"]); assertTrue(google.startsWith("https://accounts.google.com/"))
        // The user's own ID goes first.
        ready.setAppId("github", AppId("mine")); assertFalse(ready.canSignIn("github")); assertFalse(ready.hasOwnId("github")); ready.setAppId("github", null)
    }

    @Test fun anAppOnThePhone() {
        val tools = OnPhone.TOOLS.map { Tool.read(it, "spotify", "spotify") }
        assertTrue(tools.all { it.reads }); assertEquals("play(what: string, kind?: song|artist|album|playlist|podcast): Finds a song, artist, album, playlist or podcast by name in its app and says whether it plays or still has to be tapped", tools[0].line())
        assertFalse(links.isThere(Catalog.SPOTIFY)); assertThrows(IllegalStateException::class.java) { links.connect("spotify") {} }; assertFalse(links.isConnected("spotify"))
    }

    @Test fun theListMakesSense() {
        assertEquals(Catalog.ALL.size, Catalog.ALL.map { it.id }.toSet().size)
        assertTrue(Catalog.ALL.filter { it.entry != Entry.APP }.flatMap { it.parts }.all { it.url.startsWith("https://") })
    }

    /** With LINKS_LIVE=1: the real ones, as far as that goes without an account. */
    @Test fun realServers() {
        assumeTrue(System.getenv("LINKS_LIVE") == "1")
        for ((name, url) in listOf("DeepWiki" to "https://mcp.deepwiki.com/mcp", "Microsoft Learn" to "https://learn.microsoft.com/api/mcp")) {
            val s = links.add(name, url); links.connect(s.id) { fail("No browser needed") }
            println("$name: " + links.tools(s.id).joinToString("\n  ") { it.line(60) })
            if (name == "DeepWiki") println(links.call(tool(s.id, "read_wiki_structure"), JSONObject().put("repoName", "square/okhttp"), nobody).also { assertTrue(it.ok) }.text.take(200))
        }
        for (s in Catalog.ALL.filter { it.entry == Entry.BROWSER }) {
            var page = ""
            assertThrows(SignIn.Cancelled::class.java) { links.connect(s.id) { page = it; links.cancel() } }
            println("${s.name}: ${page.substringBefore('?')} ${Http.query(page.substringAfter('?'))["scope"].orEmpty().take(80)}"); assertTrue(page.startsWith("https://"))
        }
        for (p in Catalog.GOOGLE.parts) println("${p.name}: " + Mcp(p.url, "Test", "1").tools(null).let { l -> "${l.size}, look only: ${l.count { Tool.read(it, "google", p.id).reads }}" })
    }
}
