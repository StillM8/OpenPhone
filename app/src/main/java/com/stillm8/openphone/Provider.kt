package com.stillm8.openphone

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

abstract class Model {
    private val active: MutableSet<HttpURLConnection> = ConcurrentHashMap.newKeySet()
    @Volatile private var cancelled = false

    /** [onText] gets everything written so far, each time more arrives. */
    abstract fun ask(prompt: String, jpegBase64: String?, onText: (String) -> Unit = {}): String

    /** Opens the connection ahead of time. */
    open fun warmUp() = Unit

    /** Drops the request in flight. Call off the main thread. */
    fun cancel() {
        cancelled = true
        active.forEach { it.disconnect() }
    }

    /** Sends JSON and hands the open response to [read]. Logs timings only, never content. */
    protected fun post(url: String, body: JSONObject, token: String, timeoutMs: Int, accept: String, read: (HttpURLConnection) -> String): String {
        val bytes = body.toString().toByteArray()
        val c = URL(url).openConnection() as HttpURLConnection
        active.add(c)
        try {
            check(!cancelled) { "Cancelled" }
            c.requestMethod = "POST"
            c.connectTimeout = 15_000
            c.readTimeout = timeoutMs
            c.instanceFollowRedirects = false
            c.doOutput = true
            c.setFixedLengthStreamingMode(bytes.size)
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("Accept", accept)
            // Compressed event streams can be held back until a block fills up.
            c.setRequestProperty("Accept-Encoding", "identity")
            if (token.isNotBlank()) c.setRequestProperty("Authorization", "Bearer $token")
            val start = System.currentTimeMillis()
            c.outputStream.use { it.write(bytes) }
            val sent = System.currentTimeMillis()
            val code = c.responseCode
            Log.i("OpenPhone", "HTTP $code: sent ${bytes.size / 1024} KB in ${sent - start} ms, answered after ${System.currentTimeMillis() - sent} ms")
            if (code !in 200..299) {
                val error = c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw IllegalStateException("AI provider error $code: ${error.take(200)}")
            }
            // The stream is closed but the connection is kept, so the next step skips the handshake.
            return read(c)
        } catch (e: Exception) {
            c.disconnect()
            throw e
        } finally {
            active.remove(c)
        }
    }
}

/** The user's ChatGPT plan, through the public Responses API. */
class PlanModel(private val chatGpt: ChatGpt, private val model: String, private val effort: String) : Model() {
    override fun warmUp() {
        chatGpt.accessToken()
        val now = System.currentTimeMillis()
        if (now - warmed < 60_000) return
        warmed = now
        chatGpt.models()
    }

    override fun ask(prompt: String, jpegBase64: String?, onText: (String) -> Unit): String {
        val content = JSONArray().put(JSONObject().put("type", "input_text").put("text", prompt))
        if (jpegBase64 != null) content.put(
            JSONObject().put("type", "input_image").put("image_url", "data:image/jpeg;base64,$jpegBase64"),
        )
        val body = JSONObject().put("model", model).put("instructions", Protocol.SYSTEM)
            .put("input", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
            .put("store", false).put("stream", true)
            .put("reasoning", JSONObject().put("effort", effort))
        return post("${OAuth.RESOURCE}/responses", body, chatGpt.accessToken(), Thinking.timeoutMs(effort), "text/event-stream") { c ->
            val opened = System.currentTimeMillis()
            var first = true
            c.inputStream.bufferedReader().useLines { lines ->
                OAuth.readStream(lines.onEach {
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
    override fun ask(prompt: String, jpegBase64: String?, onText: (String) -> Unit): String {
        require(Policy.endpointAllowed(baseUrl)) { "Use an https address (http only for local models)" }
        val content = JSONArray().put(JSONObject().put("type", "text").put("text", prompt))
        if (jpegBase64 != null) content.put(
            JSONObject().put("type", "image_url")
                .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$jpegBase64")),
        )
        val body = JSONObject().put("model", model).put(
            "messages",
            JSONArray()
                .put(JSONObject().put("role", "system").put("content", Protocol.SYSTEM))
                .put(JSONObject().put("role", "user").put("content", content)),
        )
        if (effort != null) body.put("reasoning_effort", effort)
        return post("$baseUrl/chat/completions", body, apiKey, Thinking.timeoutMs(effort ?: "medium"), "application/json") { c ->
            JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                .getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
        }
    }
}
