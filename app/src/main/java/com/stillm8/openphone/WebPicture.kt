package com.stillm8.openphone

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** A picture found on the web: the file itself, a small version of it, and the [page] it is on. */
data class WebPicture(val url: String, val thumb: String, val page: String, val caption: String) {
    @Transient var image: Bitmap? = null

    companion object {
        const val MOST = 6
        private const val SMALL = 4_000_000L
        private const val PAGE = 600_000L
        private const val AGENT = "Mozilla/5.0 (Linux; Android 12) OpenPhone/1.0 (https://github.com/StillM8/OpenPhone)"
        private const val LARGE = 25_000_000L

        /** Every picture found, as OpenAI and Perplexity write them. Only https, each once. */
        fun found(json: Any?): List<WebPicture> = all(json).filter { it.url.startsWith("https://") }.distinctBy { it.url }

        private fun all(json: Any?): List<WebPicture> = when (json) {
            is JSONObject -> {
                val url = json.optString("image_url")
                (if (url.isNotEmpty()) listOf(WebPicture(url, json.optString("thumbnail_url"), json.optString("source_website_url").ifEmpty { json.optString("origin_url") }, json.optString("caption").ifEmpty { json.optString("title") }.replace('\n', ' ').trim().take(160))) else emptyList()) +
                    json.keys().asSequence().toList().flatMap { all(json.opt(it)) }
            }
            is JSONArray -> (0 until json.length()).flatMap { all(json.opt(it)) }
            else -> emptyList()
        }

        /** The pages among the raw results of a search. */
        fun pages(json: Any?): List<Web.Source> = when (json) {
            is JSONObject -> (if (json.optString("type") == "text_result" && json.optString("url").startsWith("https://")) listOf(Web.Source(json.optString("title"), json.optString("url"))) else emptyList()) +
                json.keys().asSequence().toList().flatMap { pages(json.opt(it)) }
            is JSONArray -> (0 until json.length()).flatMap { pages(json.opt(it)) }
            else -> emptyList()
        }

        private val META = Regex("<meta\\s[^>]{1,2000}>", RegexOption.IGNORE_CASE)
        private val MAIN = Regex("(?:property|name)\\s*=\\s*[\"'](?:og:image(?::secure_url|:url)?|twitter:image(?::src)?)[\"']", RegexOption.IGNORE_CASE)
        private val VALUE = Regex("content\\s*=\\s*(?:\"([^\"]+)\"|'([^']+)')", RegexOption.IGNORE_CASE)

        /** The picture a page names as its own, for when it is shared. */
        fun main(html: String, page: String): String? = META.findAll(html).firstOrNull { MAIN.containsMatchIn(it.value) }?.let { VALUE.find(it.value) }
            ?.let { it.groupValues[1] + it.groupValues[2] }?.replace("&amp;", "&")?.trim()
            ?.let { runCatching { java.net.URI(page).resolve(it.replace(" ", "%20")).toString() }.getOrNull() }?.replace(Regex("^http://"), "https://")?.takeIf { it.startsWith("https://") }

        /** What Wikimedia Commons has on [what]. Free to use, and without a key. */
        internal fun commons(what: String): List<WebPicture> = runCatching {
            val url = "https://commons.wikimedia.org/w/api.php?action=query&generator=search&gsrnamespace=6&gsrlimit=6&prop=imageinfo&iiprop=url%7Cmime&iiurlwidth=500&format=json&formatversion=2&gsrsearch=" + java.net.URLEncoder.encode("$what filetype:bitmap", "UTF-8")
            val list = JSONObject(text(url) ?: return emptyList()).getJSONObject("query").getJSONArray("pages")
            (0 until list.length()).map(list::getJSONObject).sortedBy { it.optInt("index") }.map { p -> p.getJSONArray("imageinfo").getJSONObject(0).let {
                WebPicture(it.getString("url"), it.optString("thumburl"), it.optString("descriptionurl"), p.optString("title").removePrefix("File:").substringBeforeLast('.').replace('_', ' ').take(160)) } }
        }.getOrDefault(emptyList())

        /** One page of every site first, then the second of each, so a site that is slow or blocked doesn't leave the user with nothing. */
        fun spread(pages: List<Web.Source>): List<Web.Source> = pages.distinctBy { it.url.substringBefore('?') }.groupBy { it.host }.values.let { sites -> (0 until 2).flatMap { n -> sites.mapNotNull { it.getOrNull(n) } } }

        /** Finds pictures of [what] without a search for images: the main one of each of the [pages], filled up from Wikimedia. */
        fun gather(what: String, pages: List<Web.Source>): List<WebPicture> {
            val pool = Executors.newFixedThreadPool(18)
            val done = ExecutorCompletionService<List<WebPicture>>(pool)
            return try {
                val from = spread(pages).take(14)
                from.forEach { s -> done.submit { load(listOfNotNull(text(s.url)?.let { main(it, s.url) }?.let { WebPicture(it, "", s.url, s.title.trim().take(160)) })) } }
                done.submit { load(commons(what)) }
                // Slow and blocked sites aren't waited for once there is enough to see.
                val began = System.nanoTime(); val out = ArrayList<WebPicture>()
                fun spent() = (System.nanoTime() - began) / 1_000_000
                for (n in 0..from.size) {
                    val most = if (out.size >= 3) 2500 else 6000
                    val next = done.poll(maxOf(0, most - spent()), TimeUnit.MILLISECONDS) ?: if (out.size >= 3 || spent() >= 6000) break else continue
                    out += runCatching { next.get() }.getOrDefault(emptyList())
                    if (out.distinctBy { it.url }.size >= MOST) break
                }
                Log.i("OpenPhone", "Pages: ${from.size}, pictures: ${out.size} in ${spent()} ms")
                out.distinctBy { it.url }.take(MOST)
            } finally { pool.shutdownNow() }
        }

        /** The beginning of a page, where it says what it is. */
        internal fun text(url: String): String? = runCatching {
            if (!url.startsWith("https://")) return null
            client.newCall(Request.Builder().url(url).header("Accept", "text/html,application/json").header("User-Agent", AGENT).build()).execute().use { r ->
                val kind = r.header("Content-Type").orEmpty().lowercase()
                if (!r.isSuccessful || "html" !in kind && "json" !in kind) return null
                val source = r.body.source(); source.request(PAGE); source.buffer.readUtf8(minOf(PAGE, source.buffer.size))
            }
        }.getOrNull()

        /** An address on the internet, and not one inside the user's own network. */
        fun outside(a: InetAddress) = !(a.isLoopbackAddress || a.isAnyLocalAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress || a.address.let { it.size == 16 && it[0].toInt() and 0xFE == 0xFC })

        private val client: OkHttpClient by lazy {
            Net.http.newBuilder().followRedirects(true).followSslRedirects(false).callTimeout(12, TimeUnit.SECONDS)
                .dns { host -> Dns.SYSTEM.lookup(host).filter(::outside).ifEmpty { throw UnknownHostException(host) } }
                // An address made of numbers isn't looked up, so the connection itself is checked too.
                .addNetworkInterceptor { c -> if (c.connection()?.route()?.socketAddress?.address?.let(::outside) != true) throw UnknownHostException("not outside"); c.proceed(c.request()) }.build()
        }

        private fun fetch(url: String, most: Long): Pair<ByteArray, String>? = runCatching {
            if (!url.startsWith("https://")) return null
            client.newCall(Request.Builder().url(url).header("Accept", "image/*").header("User-Agent", AGENT).build()).execute().use { r ->
                val kind = r.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase()
                if (!r.isSuccessful || !kind.startsWith("image/") || "svg" in kind || r.body.contentLength() > most) return null
                val source = r.body.source()
                if (source.request(most + 1)) return null
                source.readByteArray() to kind
            }
        }.getOrNull()

        /** No larger than needed, however large the file is. */
        private fun decode(bytes: ByteArray, side: Int): Bitmap? = runCatching {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            if (o.outWidth < 100 || o.outHeight < 100) return null
            o.inSampleSize = 1; while (maxOf(o.outWidth, o.outHeight) / (o.inSampleSize * 2) >= side) o.inSampleSize *= 2
            o.inJustDecodeBounds = false
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        }.getOrNull()

        /** Loads small versions, all at once. What doesn't load is left out. */
        fun load(all: List<WebPicture>): List<WebPicture> {
            if (all.isEmpty()) return all
            val pool = Executors.newFixedThreadPool(6)
            return try {
                pool.invokeAll(all.take(MOST * 2).map { p -> Callable { p.also { it.image = fetch(p.thumb, SMALL)?.let { f -> decode(f.first, 512) } ?: fetch(p.url, SMALL * 2)?.let { f -> decode(f.first, 512) } } } }, 8, TimeUnit.SECONDS)
                all.filter { it.image != null }.take(MOST)
            } finally { pool.shutdownNow() }
        }

        /** A sharper version of one, for the whole screen. */
        fun large(p: WebPicture): Bitmap? = fetch(p.url, LARGE)?.let { decode(it.first, 2048) }

        /** All of them in one picture, numbered from 1, for the AI. */
        fun sheet(all: List<WebPicture>): String = Scene.sheet(all.mapNotNull { p -> p.image?.let { i ->
            val by = 360f / maxOf(i.width, i.height)
            Scene(Bitmap.createScaledBitmap(i, maxOf(1, (i.width * by).toInt()), maxOf(1, (i.height * by).toInt()), true), 1f)
        } }, 1)

        /** Puts the full picture in the gallery. Null when it can't be had. */
        fun save(context: Context, p: WebPicture): Uri? {
            val (bytes, kind) = fetch(p.url, LARGE) ?: fetch(p.thumb, SMALL) ?: return null
            if (decode(bytes, 64) == null) return null
            val end = when (kind) { "image/png" -> "png"; "image/webp" -> "webp"; "image/gif" -> "gif"; else -> "jpg" }
            val name = p.caption.replace(Regex("[^\\p{L}\\p{N} ]"), "").trim().take(40).ifEmpty { "Picture" }
            val r = context.contentResolver
            val uri = r.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.$end"); put(MediaStore.MediaColumns.MIME_TYPE, if (end == "jpg") "image/jpeg" else kind)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/OpenPhone"); put(MediaStore.MediaColumns.IS_PENDING, 1)
            }) ?: return null
            return runCatching {
                r.openOutputStream(uri)!!.use { it.write(bytes) }
                r.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null); uri
            }.getOrElse { r.delete(uri, null, null); null }
        }
    }
}
