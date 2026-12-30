package com.stillm8.openphone

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** NeuTTS Mini, which speaks on the phone. The library comes with its download. See native/voice.c: it has built-in voices and no way to copy one. */
object Mouth {
    fun interface To { /** False when that was enough. */ fun onSound(sound: FloatArray): Boolean }

    @JvmStatic external fun open(folder: ByteArray, backbone: ByteArray, decoder: ByteArray, voice: ByteArray, said: ByteArray, language: ByteArray): Long
    @JvmStatic external fun say(at: Long, text: ByteArray, language: ByteArray, to: To)
    @JvmStatic external fun close(at: Long)

    const val MB = 90
    private const val FROM = "https://github.com/StillM8/OpenPhone/releases/download/speech-2"
    private val ENGINES = mapOf("arm64-v8a" to "@mouth-arm64-v8a@", "x86_64" to "@mouth-x86_64@")
    private val MODELS = mapOf(
        "neutts-backbone-q8_0.gguf" to "03385d49ed39ff33cb560cb996b4d687c2bd504d9f9cc4bc1e829ee6deb7c119",
        "neutts-decoder-q8_0.gguf" to "3d08dd4dc9ba827b15aa14dc6e3f84bf5fee78d72f4e70ceb204090025bdc72d",
    )

    /** A built-in voice, and what is said in the recording it was made from, which the model wants to know. */
    data class Voice(val name: String, val language: String, val woman: Boolean, val said: String)
    val VOICES = listOf(
        Voice("arthur", "en", false, "People look, but no one ever finds it."),
        Voice("nora", "en", true, "The cell is the basic unit of all living things, and all organisms are"),
    )

    private fun folder(context: Context) = File(context.filesDir, "voice-1")
    fun can() = ENGINES[Build.SUPPORTED_ABIS.firstOrNull()]?.length == 64
    fun ready(context: Context) = File(folder(context), "engine").isDirectory && MODELS.keys.all { File(folder(context), it).isFile }

    @Synchronized
    fun download(context: Context) {
        val kind = Build.SUPPORTED_ABIS.firstOrNull(); val sum = ENGINES[kind] ?: throw IOException("This voice needs a newer phone.")
        folder(context).mkdirs()
        val engine = File(folder(context), "engine")
        if (!engine.isDirectory) WakeModel.packed(context, "$FROM/mouth-$kind.zip", sum) { f -> WakeModel.unpack(f, engine) }
        for ((name, s) in MODELS) if (!File(folder(context), name).isFile) WakeModel.packed(context, "$FROM/$name", s) { f ->
            val new = File(folder(context), "$name.new"); f.copyTo(new, overwrite = true); new.setReadOnly()
            if (!new.renameTo(File(folder(context), name))) throw IOException("Couldn’t save it. Check your free storage.")
        }
    }

    private var loaded = false

    @Synchronized
    @SuppressLint("UnsafeDynamicallyLoadedCode")
    fun open(context: Context, voice: Voice): Long {
        val engine = File(folder(context), "engine")
        if (!loaded) { System.load(File(engine, "libneutts.so").path); System.load(File(engine, "libmouth.so").path); loaded = true }
        fun at(f: File) = f.path.toByteArray()
        return open(at(File(engine, "neutts-data")), at(File(folder(context), "neutts-backbone-q8_0.gguf")), at(File(folder(context), "neutts-decoder-q8_0.gguf")), at(File(engine, "${voice.name}.mtv")), voice.said.toByteArray(), voice.language.toByteArray())
    }

    /** What is read out of an answer: no addresses, marks or lists of sources, and not a whole article. */
    fun plain(text: String): String {
        val t = text.replace(Regex("\\[([^]]+)]\\([^)]*\\)"), "$1").replace(Regex("https?://\\S+"), "").replace(Regex("[*_`#>|]+"), "")
            .lines().map { it.trim().trimStart('-', '•', '–').trim() }.filter { it.isNotEmpty() }.joinToString(" ") { if (it.last() in ".!?:,;۔।。…") it else "$it." }.replace(Regex("\\s+"), " ").trim()
        if (t.length <= LONGEST) return t
        val end = t.take(LONGEST).indexOfLast { it in ".!?۔।。" }
        return if (end > LONGEST / 3) t.take(end + 1) else t.take(LONGEST).substringBeforeLast(' ') + "."
    }

    /** What it is written in, going by the letters alone. Null for Latin letters. */
    fun script(text: String): String? = text.filter(Char::isLetter).groupingBy {
        when (Character.UnicodeScript.of(it.code)) {
            Character.UnicodeScript.LATIN -> ""
            Character.UnicodeScript.ARABIC -> if (text.any { c -> c in "ٹڈڑںےپچگ" }) "ur" else "ar"
            Character.UnicodeScript.DEVANAGARI -> "hi"; Character.UnicodeScript.GURMUKHI -> "pa"; Character.UnicodeScript.BENGALI -> "bn"; Character.UnicodeScript.CYRILLIC -> "ru"
            Character.UnicodeScript.HAN -> "zh"; Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> "ja"; Character.UnicodeScript.HANGUL -> "ko"
            else -> "?"
        }
    }.eachCount().maxByOrNull { it.value }?.key?.ifEmpty { null }

    private const val LONGEST = 900
}

/** Reads answers out, with the small model for English and with the phone's own voice for everything else. */
class Talker(private val context: Context) {
    private val line = Executors.newSingleThreadScheduledExecutor { Thread(it, "talker") }
    @Volatile private var turn = 0
    private var at = 0L
    private var voice: Mouth.Voice? = null
    private var phone: TextToSpeech? = null
    private var phoneWorks = false

    fun stop() { turn++; runCatching { phone?.stop() } }

    /** Gets the voice ready while the user is still asking. */
    fun prepare() { val mine = turn; line.execute { if (mine == turn) runCatching { open() }; rest() } }

    fun say(answer: String) {
        val text = Mouth.plain(answer); if (text.isEmpty()) return
        stop(); val mine = turn
        line.execute {
            if (mine != turn) return@execute
            val audio = context.getSystemService(AudioManager::class.java)
            val how = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(how).build()
            audio.requestAudioFocus(focus)
            try {
                val other = Mouth.script(text) ?: Locale.getDefault().language.takeIf { it in OTHERS }
                val spoke = other == null && runCatching { small(text, how, mine) }.onFailure { Log.w("OpenPhone", "Voice out: ${it.javaClass.simpleName} ${it.message}") }.getOrDefault(false)
                if (!spoke && mine == turn) usual(text, other ?: "en", how, mine)
            } finally { audio.abandonAudioFocusRequest(focus); rest() }
        }
    }

    /** The model takes about 200 MB, so it doesn't stay for long. */
    private fun rest() { val mine = turn; line.schedule({ if (mine == turn) close() else rest() }, 60, TimeUnit.SECONDS) }
    private fun close() { if (at != 0L) Mouth.close(at); at = 0L; voice = null }

    private fun open(): Boolean {
        val which = Config(context).voiceOut
        if (which == Config.Voice.PHONE || !Mouth.ready(context)) return false
        val want = Mouth.VOICES.first { it.woman == (which == Config.Voice.WOMAN) }
        if (voice != want) { close(); at = Mouth.open(context, want); voice = want }
        return true
    }

    private fun small(text: String, how: AudioAttributes, mine: Int): Boolean {
        val began = System.currentTimeMillis()
        if (!open()) return false
        val form = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val least = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val track = AudioTrack.Builder().setAudioAttributes(how).setAudioFormat(form).setBufferSizeInBytes(maxOf(least, RATE * 2)).setTransferMode(AudioTrack.MODE_STREAM).build()
        var sent = 0
        try {
            Mouth.say(at, text.toByteArray(), "en".toByteArray()) { sound ->
                if (sent == 0) { track.play(); Log.i("OpenPhone", "Voice out: first sound after ${System.currentTimeMillis() - began} ms") }
                // In small parts, so it goes quiet at once when it should.
                var i = 0
                while (i < sound.size && mine == turn) { val n = track.write(sound, i, minOf(RATE / 10, sound.size - i), AudioTrack.WRITE_BLOCKING); if (n <= 0) break; i += n; sent += n }
                mine == turn
            }
            if (sent > 0) { track.stop(); while (mine == turn && track.playbackHeadPosition < sent && track.playState != AudioTrack.PLAYSTATE_PAUSED) { val was = track.playbackHeadPosition; Thread.sleep(60); if (track.playbackHeadPosition == was) break } }
        } finally { runCatching { track.pause(); track.flush() }; track.release() }
        Log.i("OpenPhone", "Voice out: ${sent / RATE} s of sound in ${System.currentTimeMillis() - began} ms")
        return sent > 0
    }

    /** The voice the phone came with. It stays quiet when that doesn't speak the language. */
    private fun usual(text: String, language: String, how: AudioAttributes, mine: Int) {
        if (phone == null) {
            val up = CountDownLatch(1)
            phone = TextToSpeech(context) { phoneWorks = it == TextToSpeech.SUCCESS; up.countDown() }
            up.await(5, TimeUnit.SECONDS)
        }
        val t = phone ?: return
        if (!phoneWorks) { t.shutdown(); phone = null; return }
        if (t.setLanguage(Locale(language)) < TextToSpeech.LANG_AVAILABLE) { Log.i("OpenPhone", "Voice out: the phone has no voice for $language"); return }
        t.setAudioAttributes(how)
        val done = CountDownLatch(1)
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) = done.countDown()
            @Deprecated("Deprecated in Java") override fun onError(id: String?) = done.countDown()
            override fun onStop(id: String?, interrupted: Boolean) = done.countDown()
        })
        if (mine == turn && t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "answer") == TextToSpeech.SUCCESS) done.await(3, TimeUnit.MINUTES)
    }

    fun end() { stop(); line.execute { close(); phone?.shutdown(); phone = null }; line.shutdown() }

    private companion object {
        const val RATE = 24_000
        /** Latin letters, but not English. */
        val OTHERS = setOf("fr", "de", "es", "pt", "it", "tr", "id", "in", "ms", "vi", "pl", "nl", "sv", "da", "nb", "fi", "ro", "cs", "hu")
    }
}
