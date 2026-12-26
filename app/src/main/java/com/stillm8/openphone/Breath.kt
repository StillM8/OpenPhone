package com.stillm8.openphone

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import java.io.File
import kotlin.math.sqrt

/**
 * "Hey Jarvis, open YouTube" without a pause. Handing the microphone to Google takes about half a second, which swallows the first words,
 * so in that case the recording goes on and a model on the phone writes it down. The sound stays in memory and is gone afterwards.
 */
class Breath {
    private val parts = ArrayDeque<FloatArray>()
    private val levels = ArrayDeque<Float>()
    private var floor = 0f
    private var since = -1
    private var spoken = 0
    private var quiet = 0

    enum class State { WAITING, PAUSED, TALKING, DONE }

    /** How loud the last piece was, from 0 to 1. */
    var level = 0f
        private set

    /** Takes a tenth of a second. Before the name is heard it only keeps the last few seconds. */
    fun add(sound: FloatArray): State {
        val loud = sqrt(sound.fold(0f) { a, v -> a + v * v } / sound.size)
        level = (loud * 8).coerceIn(0f, 1f)
        parts += sound
        if (since < 0) {
            levels += loud
            if (parts.size > BEFORE) { parts.removeFirst(); levels.removeFirst() }
            return State.WAITING
        }
        since++
        val speech = loud(loud)
        // The first piece can still be the end of the name.
        if (since > 1 && speech) spoken++
        quiet = if (speech) 0 else quiet + 1
        return when {
            spoken < 3 -> if (since >= 5) State.PAUSED else State.WAITING
            quiet >= 11 || since > 200 -> State.DONE
            else -> State.TALKING
        }
    }

    /** The name was just recognised, which takes a moment: its last sound was [ago] seconds back, and short tasks are nearly over by now. */
    fun named(ago: Float = 0.2f) {
        since = 0
        // The room, going by the quieter moments before and between the words.
        floor = levels.sorted().getOrElse(levels.size / 6) { 0f }
        // The last sound of the name goes on for a while.
        // After long quiet the engine counts from a later moment, so an odd time is replaced by the usual one.
        spoken = levels.takeLast((((if (ago in 0.2f..1f) ago else 0.5f) - 0.25f) * 10).toInt().coerceIn(0, 12)).count(::loud)
    }

    private fun loud(v: Float) = v > maxOf(floor * 2.5f, 0.004f)

    fun sound() = parts.flatMap { it.asList() }.toFloatArray()

    companion object {
        private const val BEFORE = 25

        /** Takes a moment to load, so it starts while the user is still talking. */
        fun writer(at: File) = OfflineRecognizer(OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = Wake.RATE, featureDim = 80),
            modelConfig = OfflineModelConfig(
                moonshine = OfflineMoonshineModelConfig(encoder = "$at/encoder_model.ort", mergedDecoder = "$at/decoder_model_merged.ort"),
                tokens = "$at/tokens.txt", numThreads = 4,
            ),
        ))

        /** Writes [sound] down and lets go of [writer]. */
        fun write(writer: OfflineRecognizer, sound: FloatArray): String {
            try {
                val stream = writer.createStream()
                try { stream.acceptWaveform(sound, Wake.RATE); writer.decode(stream); return writer.getResult(stream).text.trim() } finally { stream.release() }
            } finally { writer.release() }
        }

        /** The task without the name in front of it. Null when nothing but the name was said. */
        fun task(heard: String, name: String): String? {
            val words = heard.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            val want = plain(name)
            // The name can come out as one word or as several, and rarely spelled as the user does.
            val end = (1..minOf(4, words.size)).filter { plain(words.take(it).drop(1).joinToString("")).let { w -> w.isNotEmpty() && AppNames.distance(w, want) <= maxOf(1, want.length / 2) } }
                .minByOrNull { AppNames.distance(plain(words.take(it).drop(1).joinToString("")), want) } ?: 0
            return words.drop(end).joinToString(" ").trim(' ', ',', '.', '!', '?').ifEmpty { null }?.replaceFirstChar(Char::uppercase)
        }

        private fun plain(s: String) = s.lowercase().filter(Char::isLetterOrDigit)
    }
}
