package com.stillm8.openphone

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File
import java.io.IOException
import java.io.InputStream
import okhttp3.Request
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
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

    /** How English words are said. Only fetched when someone picks another name. */
    private const val WORDS = "names-1.txt.gz"
    private const val WORDS_SUM = "07bc85383b428e0f547dbe01fbc8d8f545ead6e386e475bf212893f17c8e57f6"

    /** Works out the sounds of [name]. Without a connection it goes by the spelling alone. */
    @Synchronized
    fun sounds(context: Context, name: String): String {
        if (name == Names.DEFAULT) return Names.phrases(name)
        val latin = if (name.all { it.code < 128 }) name else android.icu.text.Transliterator.getInstance("Any-Latin; Latin-ASCII").transliterate(name)
        val words = File(context.filesDir, WORDS)
        if (!words.exists()) runCatching {
            val new = File(context.cacheDir, WORDS)
            if (fetch("$FROM/$WORDS", new) != WORDS_SUM || !new.renameTo(words)) throw IOException("Damaged")
        }.onFailure { Log.w("OpenPhone", "No pronunciations: ${it.javaClass.simpleName}") }
        val wanted = Names.parts(latin)
        val known = if (!words.exists()) emptyMap() else GZIPInputStream(words.inputStream()).bufferedReader().useLines { lines ->
            lines.filter { it.substringBefore(' ') in wanted }.associate { it.substringBefore(' ') to it.substringAfter(' ') }
        }
        return Names.phrases(latin, known)
    }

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
    private fun fetch(url: String, to: File, most: Long = MOST): String {
        Net.http.newBuilder().followRedirects(true).build().newCall(Request.Builder().url(url).build()).execute().use { answer ->
            if (!answer.isSuccessful) throw IOException("HTTP ${answer.code}")
            val digest = MessageDigest.getInstance("SHA-256")
            var size = 0L
            answer.body.byteStream().use { from -> to.outputStream().use { out ->
                val part = ByteArray(64 * 1024)
                while (true) {
                    val n = from.read(part)
                    if (n < 0) break
                    size += n
                    if (size > most) throw IOException("Too large")
                    digest.update(part, 0, n); out.write(part, 0, n)
                }
            } }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }

    /** Moves everything into place last, so a half-finished download is never used. */
    fun install(packed: InputStream, folder: File, files: List<String> = FILES) {
        val temp = File(folder.path + ".new").apply { deleteRecursively(); mkdirs() }
        ZipInputStream(packed.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                // Only the names we know, so nothing can be written anywhere else.
                if (entry.name in files) File(temp, entry.name).apply { outputStream().use { zip.copyTo(it) }; setReadOnly() }
            }
        }
        if (files.any { !File(temp, it).isFile }) { temp.deleteRecursively(); throw IOException("The download was incomplete. Try again.") }
        folder.deleteRecursively()
        if (!temp.renameTo(folder)) throw IOException("Couldn’t save it. Check your free storage.")
    }

    /** Writes down what was said in the same breath as the name. English only, and only downloaded when someone turns that on. */
    private const val SPEECH_SUM = "591072417567296ab91ef3075fc98c8c0317745f71488139559786a408c825c9"
    const val SPEECH_MB = 107
    private val SPEECH = listOf("encoder_model.ort", "decoder_model_merged.ort", "tokens.txt")
    private fun speech(context: Context) = File(context.filesDir, "speech-1")
    fun speechReady(context: Context) = speech(context).isDirectory
    fun writes(context: Context) = Config(context).let { it.oneBreath && speechReady(context) && Speech.language(context, it).startsWith("en") }

    /** Whether it can also listen without Google, with what is on the phone already. */
    fun hears(context: Context) = speechReady(context) && ready(context) && Speech.language(context, Config(context)).startsWith("en")

    @Synchronized
    fun downloadSpeech(context: Context) {
        if (speechReady(context)) return
        val packed = File(context.cacheDir, "speech.zip")
        try {
            val found = try { fetch("$FROM/speech-1.zip", packed, 200_000_000L) } catch (e: IOException) {
                throw IOException("Couldn’t download it. Check your connection and try again.", e)
            }
            if (found != SPEECH_SUM) throw IOException("The download was damaged. Try again.")
            packed.inputStream().use { install(it, speech(context), SPEECH) }
        } finally { packed.delete() }
    }

    fun writer(context: Context): OfflineRecognizer { load(folder(context)); return Breath.writer(speech(context)) }
    fun write(context: Context, writer: OfflineRecognizer, sound: FloatArray): String? = Breath.task(Breath.write(writer, sound), Config(context).name)

    private var loaded = false

    @Synchronized
    fun open(context: Context): KeywordSpotter = open(folder(context), Config(context).phrases)

    /** Works out how [takes] sound together with the spelling. Null when they don't fit together. */
    fun learn(context: Context, name: String, takes: List<FloatArray>): String? = Learn.learn(folder(context), sounds(context, name), takes)

    @Synchronized
    @SuppressLint("UnsafeDynamicallyLoadedCode")
    private fun load(at: File) { if (!loaded) { System.load(File(at, ENGINE).path); loaded = true } }

    private fun hearing(at: File) = OnlineModelConfig(
        transducer = OnlineTransducerModelConfig("$at/encoder.onnx", "$at/decoder.onnx", "$at/joiner.onnx"),
        tokens = "$at/tokens.txt", numThreads = 1,
    )

    /** Writes down the sounds in a recording. It is the same model that waits for the phrase. */
    fun recognizer(at: File): OnlineRecognizer {
        load(at)
        return OnlineRecognizer(OnlineRecognizerConfig(featConfig = FeatureConfig(sampleRate = Wake.RATE, featureDim = 80), modelConfig = hearing(at)))
    }

    fun open(at: File, phrases: String = Names.phrases(Names.DEFAULT), file: String = "keywords.txt"): KeywordSpotter {
        load(at)
        // Written fresh, as the name can change.
        val list = File(at, file).apply { writeText(phrases) }
        return KeywordSpotter(KeywordSpotterConfig(
            featConfig = FeatureConfig(sampleRate = Wake.RATE, featureDim = 80), modelConfig = hearing(at), keywordsFile = list.path,
            // With the usual 4 it missed three out of four clear tries.
            maxActivePaths = 16,
        ))
    }
}
