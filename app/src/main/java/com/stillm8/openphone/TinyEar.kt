package com.stillm8.openphone

import android.content.Context
import org.json.JSONArray

/** TinyASR, which writes speech down on the phone. The library comes with its download. See native/ear.c. */
object TinyEar {
    @JvmStatic external fun open(model: String, quiet: String): Long
    @JvmStatic external fun write(at: Long, sound: FloatArray, language: String): ByteArray
    @JvmStatic external fun close(at: Long)

    /** Which download knows a language. Each knows a few, and is asked for one at a time. */
    val PACKS = listOf(
        "en-ru-uk", "en-es-it-pt", "hi-mr-ur", "ar", "fr-de", "tr-az", "fa", "bn", "gu-bn-pa-si-or-as", "ta-te-kn-ml", "id-ms", "zh", "yue", "ja", "ko", "vi", "pl-cs-sk", "nl-sv-no-da-is-af",
        "ro-sq", "hu-fi-et", "el", "he", "bg-sr-hr-bs-sl-mk", "lt-lv", "ka-hy", "kk-ky", "uz", "tg", "tk", "mn", "my", "th-lo", "en-km", "am", "be", "ku", "tt-ba",
    )

    /** The language as the model calls it: "ur-PK" is "ur". Null when it knows no such language. */
    fun language(tag: String): String? {
        val parts = tag.lowercase().split('-', '_')
        val l = when (parts[0]) { "nb", "nn" -> "no"; "iw" -> "he"; "in" -> "id"; "zh" -> if ("hk" in parts || "mo" in parts) "yue" else "zh"; else -> parts[0] }
        return l.takeIf { pack(it) != null }
    }

    fun pack(language: String) = PACKS.firstOrNull { language in it.split('-') }

    /** The words of what the library answers: a list of pieces on each line. */
    fun words(answer: String) = answer.lines().filter { it.isNotBlank() }.flatMap { l -> JSONArray(l).let { a -> (0 until a.length()).map { a.getJSONObject(it).optString("text").trim() } } }
        .filter { it.isNotEmpty() }.joinToString(" ").replace(Regex("\\s+"), " ").trim()
}

/** Ready to write down one recording. Loading takes a moment, so it starts while the user is still talking. */
class Writer(context: Context) {
    private val language: String
    private var at: Long

    init {
        val config = Config(context)
        language = TinyEar.language(Speech.language(context, config)) ?: error("No model for this language")
        at = SpeechModel.open(context, language)
    }

    /** Writes [sound] down and lets go of the model. A little silence on both sides keeps it from losing the first word. */
    fun write(sound: FloatArray): String = try {
        TinyEar.words(TinyEar.write(at, FloatArray(EDGE) + sound + FloatArray(EDGE), language).toString(Charsets.UTF_8))
    } finally { release() }

    fun release() { if (at != 0L) TinyEar.close(at); at = 0L }

    private companion object { const val EDGE = Wake.RATE * 3 / 10 }
}
