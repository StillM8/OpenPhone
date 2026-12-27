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
        if (now - warmed < 60_000) return
        warmed = now
        chatGpt.models()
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
