package com.stillm8.openphone

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

interface Model {
    fun ask(prompt: String, jpegBase64: String?): String
}

/** The user's ChatGPT plan, through the public Responses API. */
class PlanModel(private val chatGpt: ChatGpt, private val model: String) : Model {
    override fun ask(prompt: String, jpegBase64: String?): String {
        val content = JSONArray().put(JSONObject().put("type", "input_text").put("text", prompt))
        if (jpegBase64 != null) content.put(
            JSONObject().put("type", "input_image").put("image_url", "data:image/jpeg;base64,$jpegBase64"),
        )
        val body = JSONObject().put("model", model).put("instructions", Protocol.SYSTEM)
            .put("input", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
            .put("store", false).put("stream", true)
            // Screen steps are small decisions; less thinking keeps each step responsive.
            .put("reasoning", JSONObject().put("effort", "low"))
        val c = URL("${OAuth.RESOURCE}/responses").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15_000
            c.readTimeout = 60_000
            c.instanceFollowRedirects = false
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("Authorization", "Bearer ${chatGpt.accessToken()}")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            if (code != 200) {
                val error = c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw IllegalStateException("ChatGPT error $code: ${error.take(200)}")
            }
            return c.inputStream.bufferedReader().useLines { OAuth.readStream(it) }
        } finally {
            c.disconnect()
        }
    }
}

/** Any OpenAI-compatible /chat/completions endpoint: OpenAI, OpenRouter, Gemini, Ollama, ... */
class Provider(private val baseUrl: String, private val model: String, private val apiKey: String) : Model {
    override fun ask(prompt: String, jpegBase64: String?): String {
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
        val c = URL("$baseUrl/chat/completions").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15_000
            c.readTimeout = 60_000
            c.instanceFollowRedirects = false
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            if (apiKey.isNotBlank()) c.setRequestProperty("Authorization", "Bearer $apiKey")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            if (code !in 200..299) {
                val error = c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw IllegalStateException("Provider error $code: ${error.take(200)}")
            }
            val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            return json.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
        } finally {
            c.disconnect()
        }
    }
}
