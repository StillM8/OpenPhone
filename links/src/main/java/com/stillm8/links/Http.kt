package com.stillm8.links

import java.io.BufferedReader
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder

/** Just enough of the web, with what Android has. Never follows a redirect, so a key can't end up elsewhere. */
internal object Http {
    private const val MOST = 6_000_000

    class Answer(val code: Int, private val headers: Map<String, List<String>>, val text: String) {
        val ok get() = code in 200..299
        fun header(name: String) = headers.entries.firstOrNull { it.key.equals(name, true) }?.value?.joinToString(", ").orEmpty()
    }

    /** With [stream], an answer that comes in pieces is read until that returns true. */
    fun send(method: String, url: String, headers: Map<String, String> = emptyMap(), body: String? = null, wait: Int = 30_000, stream: ((String) -> Boolean)? = null): Answer {
        require(allowed(url)) { "Only addresses that start with https" }
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method; c.instanceFollowRedirects = false; c.connectTimeout = 15_000; c.readTimeout = wait; c.useCaches = false
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (body != null) { c.doOutput = true; val bytes = body.toByteArray(); c.setFixedLengthStreamingMode(bytes.size); c.outputStream.use { it.write(bytes) } }
            val code = c.responseCode
            val all = c.headerFields.filterKeys { it != null }.mapKeys { it.key!! }
            val source = if (code < 400) c.inputStream else c.errorStream
            val text = source?.bufferedReader()?.use { r -> if (stream != null && code < 400 && c.contentType.orEmpty().startsWith("text/event-stream")) events(r, stream) else all(r) }.orEmpty()
            return Answer(code, all, text)
        } finally { c.disconnect() }
    }

    private fun all(r: BufferedReader): String {
        val out = StringBuilder(); val part = CharArray(8192)
        while (true) { val n = r.read(part); if (n < 0) return out.toString(); out.append(part, 0, n); if (out.length > MOST) throw IOException("The answer is too long") }
    }

    /** Hands each event to [take] and returns the one it was waiting for. */
    internal fun events(r: BufferedReader, take: (String) -> Boolean): String {
        val data = StringBuilder(); var total = 0
        while (true) {
            val line = r.readLine()
            if (line == null || line.isEmpty()) {
                if (data.isNotEmpty()) { val event = data.toString(); data.setLength(0); if (take(event)) return event }
                if (line == null) throw IOException("The answer was cut off")
            } else if (line.startsWith("data:")) {
                total += line.length; if (total > MOST) throw IOException("The answer is too long")
                if (data.isNotEmpty()) data.append('\n')
                data.append(line.removePrefix("data:").removePrefix(" "))
            }
        }
    }

    fun form(values: Map<String, String>) = values.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    fun query(q: String): Map<String, String> = q.split('&').filter { '=' in it }.associate { dec(it.substringBefore('=')) to dec(it.substringAfter('=')) }
    private fun dec(s: String) = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault("")

    /** https anywhere; plain http only for this phone and the network at home. */
    fun allowed(url: String): Boolean {
        val u = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        val host = u.host ?: return false
        if (u.userInfo != null) return false
        if (u.scheme == "https") return true
        if (u.scheme != "http") return false
        if (host == "localhost") return true
        val p = host.split('.').map { it.toIntOrNull() ?: return false }
        if (p.size != 4 || p.any { it !in 0..255 }) return false
        return p[0] == 10 || p[0] == 127 || p[0] == 192 && p[1] == 168 || p[0] == 172 && p[1] in 16..31
    }

    /** Only the beginning and the host, such as https://example.com. */
    fun origin(url: String) = URI(url).let { "${it.scheme}://${it.rawAuthority}" }
}
