package com.stillm8.openphone

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** An answer other than "OK" from the AI. */
class Refused(val code: Int, val body: String) : IllegalStateException("AI provider error $code: ${body.take(200)}")

abstract class Model {
    private val active: MutableSet<Call> = ConcurrentHashMap.newKeySet()
    @Volatile private var cancelled = false

    /** Called when an answer is late and the question goes out again. */
    @Volatile var onSlow: () -> Unit = {}

    /** [onText] gets everything written so far, each time more arrives. */
    abstract fun ask(prompt: String, pictures: List<String> = emptyList(), system: String = Protocol.SYSTEM, onText: (String) -> Unit = {}): String

    /** Whether it can look things up on the internet, see [search]. */
    open val searches: Boolean get() = false

    /** Looks up [question] on the internet. */
    open fun search(question: String, country: String, pictures: Boolean = false): Web.Answer = throw Web.None("this AI has no search")

    /** Asks for a streamed answer of the Responses API, with search switched on. */
    protected fun searchOpenAi(url: String, model: String, effort: String, token: String, question: String, country: String, pictures: Boolean, priority: Boolean = false, images: Boolean = true): Web.Answer {
        if (!pictures) return searched(url, model, effort, token, asked(question), Web.tool(country), Web.PROMPT, false, priority)
        return searched(url, model, effort, token, question, Web.tool(country, images), Web.PICTURES, true, priority)
    }

    private fun searched(url: String, model: String, effort: String, token: String, question: String, tool: JSONObject, system: String, pictures: Boolean, priority: Boolean): Web.Answer {
        val body = JSONObject().put("model", model).put("instructions", system)
            .put("input", JSONArray().put(JSONObject().put("role", "user").put("content", JSONArray().put(JSONObject().put("type", "input_text").put("text", question)))))
            .put("store", false).put("stream", true).put("reasoning", JSONObject().put("effort", effort)).put("tools", JSONArray().put(tool))
        if (pictures) body.put("include", JSONArray(listOf("web_search_call.results"))).put("tool_choice", "required")
        if (priority) body.put("service_tier", "priority")
        val cited = ArrayList<Web.Source>(); val seen = ArrayList<WebPicture>(); val pages = ArrayList<Web.Source>()
        val text = post("$url/responses", body, token, 45_000, "text/event-stream") { c ->
            c.bufferedReader().useLines { lines -> OAuth.readStream(lines.onEach { l ->
                if (pictures && l.startsWith("data:") && "_result\"" in l) runCatching { JSONObject(l.removePrefix("data:").trim()).let { seen += WebPicture.found(it); pages += WebPicture.pages(it) } }
                if ("url_citation" in l) runCatching { cited += Web.cites(JSONObject(l.removePrefix("data:").trim())) }
            }) }
        }
        return Web.clean(if (pictures) text.trim().substringBefore('\n') else text, cited).copy(pictures = seen.distinctBy { it.url }, pages = (cited + pages).distinctBy { it.url })
    }

    protected fun asked(question: String) = "Now: ${Web.now()}\n$question"

    /** Opens the connection ahead of time. */
    open fun warmUp() = Unit

    /** Drops the request in flight. Call off the main thread. */
    fun cancel() {
        cancelled = true
        active.forEach { it.cancel() }
    }

    /** Sends JSON and hands the open response to [read]. Logs timings only, never content. */
    protected fun post(url: String, body: JSONObject, token: String, timeoutMs: Int, accept: String, read: (InputStream) -> String): String {
        val bytes = body.toString().toByteArray()
        val request = Request.Builder().url(url).post(bytes.toRequestBody("application/json".toMediaType())).header("Accept", accept)
            // Compressed event streams can be held back until a block fills up.
            .header("Accept-Encoding", "identity")
        if (token.isNotBlank()) request.header("Authorization", "Bearer $token")
        // A streamed answer starts within a second or two, so a longer silence is the connection and not the AI thinking.
        val main = Net.http
        val clients = if (accept == "text/event-stream") listOf(main, Net.fresh(old = true), Net.fresh(old = false)) else listOf(main)
        val calls = clients.mapIndexed { i, it -> it.newBuilder().eventListener(Trace(i + 1)).readTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS).build().newCall(request.build()) }
        active.addAll(calls)
        try {
            check(!cancelled) { "Cancelled" }
            val start = System.currentTimeMillis()
            val won = Race.run(calls.map { call -> { call.execute() } }, SLOW_MS, { it.close() }) {
                if (cancelled) throw IOException("Cancelled")
                Log.w("OpenPhone", "No answer after ${System.currentTimeMillis() - start} ms, asking over connection ${it + 1}")
                onSlow()
            }
            calls.forEachIndexed { i, call -> if (i != won.at) call.cancel() }
            if (won.at > 0) Net.keep(clients[won.at])
            // Closing the answer keeps the connection, so the next step skips the handshake.
            return won.value.use { answer ->
                Log.i("OpenPhone", "HTTP ${answer.code}: sent ${bytes.size / 1024} KB, answered after ${System.currentTimeMillis() - start} ms, connection ${won.at + 1}")
                if (!answer.isSuccessful) throw Refused(answer.code, answer.body.string().take(2000))
                read(answer.body.byteStream())
            }
        } finally { active.removeAll(calls.toSet()) }
    }

    private companion object { const val SLOW_MS = 4000L }
}

/** The user's ChatGPT plan, through the public Responses API. */
class PlanModel(
    private val chatGpt: ChatGpt, private val model: String, private val effort: String,
    @Volatile private var fast: Boolean = false, private val onNoFast: () -> Unit = {},
) : Model() {
    /** The lane OpenAI says it used for the last answer. */
    @Volatile var lane = ""
        private set

    override fun warmUp() {
        chatGpt.accessToken()
        val now = System.currentTimeMillis()
        if (now - warmed < 35_000) return
        warmed = now
        chatGpt.models()
    }

    override val searches get() = true

    /** Little thinking is enough to read a few results, and quick. With this sign-in OpenAI's own search for images is accepted, but always comes back empty. */
    override fun search(question: String, country: String, pictures: Boolean): Web.Answer {
        fun go(quick: Boolean) = searchOpenAi(OAuth.RESOURCE, model, "low", chatGpt.accessToken(), question, country, pictures, quick, images = false)
        return try { go(fast) } catch (e: Refused) {
            if (!fast || !OAuth.refusesFast(e.code, e.body)) throw e
            fast = false; onNoFast(); go(false)
        }
    }

    /** Not every model or plan has the fast lane. Then it goes on at normal speed instead of failing. */
    override fun ask(prompt: String, pictures: List<String>, system: String, onText: (String) -> Unit): String = try { send(prompt, pictures, system, onText) } catch (e: Refused) {
        if (!fast || !OAuth.refusesFast(e.code, e.body)) throw e
        Log.w("OpenPhone", "Fast mode refused for $model: ${OAuth.reason(e.body)}")
        fast = false; onNoFast()
        send(prompt, pictures, system, onText)
    }

    private fun send(prompt: String, pictures: List<String>, system: String, onText: (String) -> Unit): String {
        val content = JSONArray().put(JSONObject().put("type", "input_text").put("text", prompt))
        for (p in pictures) content.put(JSONObject().put("type", "input_image").put("image_url", "data:image/jpeg;base64,$p"))
        val body = JSONObject().put("model", model).put("instructions", system)
            .put("input", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
            .put("store", false).put("stream", true)
            .put("reasoning", JSONObject().put("effort", effort))
        // Fast mode under its older name. With a ChatGPT sign-in OpenAI turns down the newer one, "fast".
        if (fast) body.put("service_tier", "priority")
        return post("${OAuth.RESOURCE}/responses", body, chatGpt.accessToken(), Thinking.timeoutMs(effort), "text/event-stream") { c ->
            val opened = System.currentTimeMillis()
            var first = true
            c.bufferedReader().useLines { lines ->
                OAuth.readStream(lines.onEach {
                    if ("response.completed" in it) { lane = OAuth.lane(it); Log.i("OpenPhone", "Lane: $lane") }
                    if (first && "output_text.delta" in it) {
                        first = false
                        Log.i("OpenPhone", "First words after ${System.currentTimeMillis() - opened} ms")
                    }
                }, onText)
            }
        }
    }
}

/** When the connection to OpenAI was last opened ahead of time. */
@Volatile private var warmed = 0L

/** Any OpenAI-compatible /chat/completions endpoint: OpenAI, OpenRouter, Gemini, Ollama, ... */
class Provider(
    private val baseUrl: String,
    private val model: String,
    private val apiKey: String,
    private val effort: String?,
) : Model() {
    private val way = Web.way(baseUrl)
    override val searches get() = way != Web.Way.NONE

    override fun search(question: String, country: String, pictures: Boolean): Web.Answer {
        require(Policy.endpointAllowed(baseUrl)) { "Use an https address (http only for local models)" }
        if (way == Web.Way.NONE) return super.search(question, country, pictures)
        if (way == Web.Way.OPENAI) return searchOpenAi(baseUrl, model, "low", apiKey, question, country, pictures)
        val body = JSONObject().put("model", model).put("messages", JSONArray().put(JSONObject().put("role", "system").put("content", Web.PROMPT)).put(JSONObject().put("role", "user").put("content", asked(question))))
        if (way == Web.Way.OPENROUTER) body.put("plugins", JSONArray().put(JSONObject().put("id", "web").put("max_results", 5)))
        if (pictures && way == Web.Way.ALWAYS) body.put("return_images", true)
        var cited = emptyList<Web.Source>(); var seen = emptyList<WebPicture>()
        val text = post("$baseUrl/chat/completions", body, apiKey, 60_000, "application/json") { c ->
            val o = JSONObject(c.bufferedReader().use { it.readText() }); if (pictures) seen = WebPicture.found(o)
            val m = o.getJSONArray("choices").getJSONObject(0).getJSONObject("message")
            cited = Web.cites(m.optJSONArray("annotations")); m.getString("content")
        }
        return Web.clean(text, cited).copy(pictures = seen, pages = cited)
    }

    override fun ask(prompt: String, pictures: List<String>, system: String, onText: (String) -> Unit): String {
        require(Policy.endpointAllowed(baseUrl)) { "Use an https address (http only for local models)" }
        val content = JSONArray().put(JSONObject().put("type", "text").put("text", prompt))
        for (p in pictures) content.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$p")))
        val body = JSONObject().put("model", model).put(
            "messages",
            JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", content)),
        )
        if (effort != null) body.put("reasoning_effort", effort)
        return post("$baseUrl/chat/completions", body, apiKey, Thinking.timeoutMs(effort ?: "medium"), "application/json") { c ->
            JSONObject(c.bufferedReader().use { it.readText() })
                .getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
        }
    }
}
