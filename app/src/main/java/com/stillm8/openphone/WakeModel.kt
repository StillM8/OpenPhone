package com.stillm8.openphone

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** The listening engine and its small model. They are only downloaded when someone turns on "Hey OpenPhone". */
object WakeModel {
    private const val FROM = "https://github.com/StillM8/OpenPhone/releases/download/wake-1"
    private const val MOST = 30_000_000L
    private const val ENGINE = "libsherpa-onnx-jni.so"
    val FILES = listOf("encoder.onnx", "decoder.onnx", "joiner.onnx", "tokens.txt", ENGINE)

    /** What each kind of phone downloads. The app only ever runs exactly these files. */
    private val SUMS = mapOf(
        "arm64-v8a" to "ef9c3ff9d765cc672b275fca2e9fc3422b547b515bc6926e5e5d3fd140a801a7",
        "armeabi-v7a" to "9a7638ab572e4b9ba7feab711faad811b792415e177a52907f1a6eb68e0a1327",
    )

    /** The phrase as sounds, how much to favour it, and how sure the model has to be. */
    private const val PHRASE = "HH EY1 OW1 P AH0 N F OW1 N :2 #0.15 @HEY_OPENPHONE\n"

    private fun folder(context: Context) = File(context.filesDir, "wake-1")
    fun ready(context: Context) = folder(context).isDirectory

    @Synchronized
    fun download(context: Context) {
        if (ready(context)) return
        val kind = Build.SUPPORTED_ABIS.firstOrNull()
        val sum = SUMS[kind] ?: throw IOException("This phone’s processor isn’t supported for “Hey OpenPhone”.")
        val packed = File(context.cacheDir, "wake.zip")
        try {
            val found = try { fetch("$FROM/wake-$kind.zip", packed) } catch (e: IOException) {
                throw IOException("Couldn’t download it. Check your connection and try again.", e)
            }
            if (found != sum) throw IOException("The download was damaged. Try again.")
            packed.inputStream().use { install(it, folder(context)) }
        } finally { packed.delete() }
    }

    /** Saves [url] and returns its SHA-256. */
    private fun fetch(url: String, to: File): String {
        val c = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 15_000; readTimeout = 30_000 }
        try {
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            val digest = MessageDigest.getInstance("SHA-256")
            var size = 0L
            c.inputStream.use { from -> to.outputStream().use { out ->
                val part = ByteArray(64 * 1024)
                while (true) {
                    val n = from.read(part)
                    if (n < 0) break
                    size += n
                    if (size > MOST) throw IOException("Too large")
                    digest.update(part, 0, n); out.write(part, 0, n)
                }
            } }
            return digest.digest().joinToString("") { "%02x".format(it) }
        } finally { c.disconnect() }
    }

    /** Moves everything into place last, so a half-finished download is never used. */
    fun install(packed: InputStream, folder: File) {
        val temp = File(folder.path + ".new").apply { deleteRecursively(); mkdirs() }
        ZipInputStream(packed.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                // Only the names we know, so nothing can be written anywhere else.
                if (entry.name in FILES) File(temp, entry.name).apply { outputStream().use { zip.copyTo(it) }; setReadOnly() }
            }
        }
        if (FILES.any { !File(temp, it).isFile }) { temp.deleteRecursively(); throw IOException("The download was incomplete. Try again.") }
        folder.deleteRecursively()
        if (!temp.renameTo(folder)) throw IOException("Couldn’t save it. Check your free storage.")
    }

    private var loaded = false

    @Synchronized
    fun open(context: Context): KeywordSpotter = open(folder(context))

    @SuppressLint("UnsafeDynamicallyLoadedCode")
    fun open(at: File): KeywordSpotter {
        if (!loaded) { System.load(File(at, ENGINE).path); loaded = true }
        // Written fresh, so an app update can change it.
        val phrases = File(at, "keywords.txt").apply { writeText(PHRASE) }
        return KeywordSpotter(KeywordSpotterConfig(
            featConfig = FeatureConfig(sampleRate = Wake.RATE, featureDim = 80),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig("$at/encoder.onnx", "$at/decoder.onnx", "$at/joiner.onnx"),
                tokens = "$at/tokens.txt", numThreads = 1,
            ),
            keywordsFile = phrases.path,
            // With the usual 4 it missed three out of four clear tries.
            maxActivePaths = 16,
        ))
    }
}
