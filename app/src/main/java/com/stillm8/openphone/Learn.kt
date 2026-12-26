package com.stillm8.openphone

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import java.io.File
import kotlin.math.sqrt

/**
 * Learns how the user says the name. The spelling gives likely versions, the engine writes down what it hears in a few takes,
 * and only versions that fit the takes are kept. The sound stays in memory and is gone afterwards; the versions are kept.
 */
object Learn {
    const val TAKES = 3

    /** True while a take is recorded, so the wake phrase leaves the microphone alone. */
    @Volatile var recording = false

    /** Records one "Hey …", from just before the first sound until it is quiet again. Null when nothing was said or [go] turned false. */
    @SuppressLint("MissingPermission")
    fun take(go: () -> Boolean, onLevel: (Float) -> Unit): FloatArray? {
        val part = Wake.RATE / 20
        val least = AudioRecord.getMinBufferSize(Wake.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Wake.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(least, Wake.RATE))
        try {
            if (mic.state != AudioRecord.STATE_INITIALIZED) return null
            mic.startRecording()
            val cut = Cut()
            val chunk = ShortArray(part)
            while (go()) {
                val n = mic.read(chunk, 0, part)
                if (n <= 0) return null
                val sound = FloatArray(n) { chunk[it] / 32768f }
                onLevel(cut.add(sound))
                if (cut.done) return cut.result()
            }
            return null
        } finally { runCatching { mic.stop() }; mic.release() }
    }

    /** Finds one phrase in sound that comes in pieces of a twentieth of a second. */
    class Cut {
        private val parts = ArrayList<FloatArray>()
        private var floor = -1f
        private var began = -1
        private var quiet = 0
        var done = false
            private set

        /** Returns how loud the piece is, from 0 to 1. */
        fun add(sound: FloatArray): Float {
            parts += sound
            val loud = sqrt(sound.fold(0f) { a, v -> a + v * v } / sound.size)
            // What the room sounds like: it follows quiet at once and noise slowly.
            floor = if (floor < 0 || loud < floor) loud else floor + (loud - floor) * 0.01f
            val speech = loud > maxOf(floor * 3, 0.006f)
            if (began < 0) { if (speech && parts.size > 3) began = parts.size - 1 else if (parts.size > 8 * 20) done = true }
            else {
                quiet = if (speech) 0 else quiet + 1
                if (quiet >= 14 || parts.size - began > 4 * 20) {
                    // A click or a cough is not a phrase.
                    if (parts.size - began - quiet < 6) { began = -1; quiet = 0 } else done = true
                }
            }
            return (loud * 8).coerceIn(0f, 1f)
        }

        fun result(): FloatArray? {
            if (began < 0) return null
            val from = maxOf(0, began - 6)
            return parts.subList(from, parts.size).flatMap { it.asList() }.toFloatArray()
        }
    }

    /** The lines for the engine, or null when the takes don't fit together. [spelled] are the lines that come from the spelling. */
    fun learn(at: File, spelled: String, takes: List<FloatArray>): String? {
        val sounds = File(at, "tokens.txt").readLines().map { it.substringBefore(' ') }.toSet()
        val likely = spelled.lines().filter { it.isNotEmpty() }.map { it.substringBefore(" :") }
        val recognizer = WakeModel.recognizer(at)
        val heard = try { takes.flatMap { versions(hear(recognizer, it), sounds) } } finally { recognizer.release() }
        // The versions to try come one by one, so it starts with a phrase nobody says.
        val spotter = WakeModel.open(at, "Z ZH OY2 OY2 Z ZH :0.1 #0.99 @NONE\n", "learn.txt")
        try {
            return pick(likely, heard, takes.size) { version, take, level -> fires(spotter, version + level, takes[take]) }
        } finally { spotter.release() }
    }

    /** What was heard, and the same with a clear "Hey", which is often misheard. */
    fun versions(heard: List<String>, sounds: Set<String>): List<String> {
        if (heard.size < 4 || heard.any { it !in sounds }) return emptyList()
        val hey = heard[0] in setOf("HH", "P", "K", "DH") && heard[1] in setOf("EY1", "IY1", "EH1", "IH1")
        return listOfNotNull(heard.joinToString(" "), if (hey) "HH EY1 " + heard.drop(2).joinToString(" ") else null)
    }

    /**
     * Keeps every [likely] version that fits most takes, and adds as few others as it takes to cover the rest: each one more is
     * also one more way to go off by accident. The second level is easier to set off, for when the first doesn't cover them all.
     */
    fun pick(likely: List<String>, heard: List<String>, takes: Int, fits: (String, Int, String) -> Boolean): String? {
        for (level in LEVELS) {
            val hits = (likely + heard).distinct().associateWith { v -> (0 until takes).filter { fits(v, it, level) }.toSet() }
            val good = likely.filter { hits.getValue(it).size >= 2 }.toMutableList()
            val covered = good.flatMap { hits.getValue(it) }.toMutableSet()
            while (covered.size < takes) {
                val next = hits.entries.maxByOrNull { (it.value - covered).size }?.takeIf { (it.value - covered).isNotEmpty() } ?: break
                good += next.key; covered += next.value
            }
            // What was only heard can sound like everyday speech, so it has to match more closely wherever the takes allow it.
            if (covered.size == takes) return good.joinToString("") { v ->
                "$v${if (v !in likely && hits.getValue(v).all { fits(v, it, STRICT) }) STRICT else level}\n"
            }
        }
        return null
    }

    private const val STRICT = " :2 #0.15 @HEY"
    private val LEVELS = listOf(" :3 #0.05 @HEY", " :4 #0.03 @HEY")

    /** With quiet around it, as in real use. */
    private fun padded(sound: FloatArray) = FloatArray(6400) + sound + FloatArray(16000)

    private fun hear(recognizer: OnlineRecognizer, sound: FloatArray): List<String> {
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(padded(sound), Wake.RATE)
            while (recognizer.isReady(stream)) recognizer.decode(stream)
            return recognizer.getResult(stream).tokens.toList()
        } finally { stream.release() }
    }

    private fun fires(spotter: KeywordSpotter, line: String, sound: FloatArray): Boolean {
        val stream = spotter.createStream(line)
        try {
            stream.acceptWaveform(padded(sound), Wake.RATE)
            while (spotter.isReady(stream)) {
                spotter.decode(stream)
                if (spotter.getResult(stream).keyword.isNotEmpty()) return true
            }
            return false
        } finally { stream.release() }
    }
}
