package com.stillm8.openphone

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import java.util.concurrent.FutureTask

/**
 * Listens once and writes it down on the phone, for when Google's speech service can't be reached. [onText] comes from another thread:
 * what was said, an empty text when nobody spoke, or null when it didn't work. The sound stays in memory and is gone afterwards.
 */
class Ear(private val context: Context, private val wanted: () -> Boolean, private val onLevel: (Float) -> Unit, private val onText: (String?) -> Unit) {
    @Volatile private var alive = true
    init { Thread({ val text = runCatching { listen() }.onFailure { Log.w("OpenPhone", "Voice: own ear, ${it.javaClass.simpleName} ${it.message}") }.getOrNull(); if (alive) onText(text) }, "ear").start() }

    fun stop() { alive = false }

    @SuppressLint("MissingPermission")
    private fun listen(): String? {
        val least = AudioRecord.getMinBufferSize(Wake.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Wake.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(least, Wake.RATE))
        val breath = Breath(); val writer = FutureTask { Writer(context) }
        try {
            if (mic.state != AudioRecord.STATE_INITIALIZED) return null
            mic.startRecording()
            val chunk = ShortArray(Wake.RATE / 10)
            var talking = false; var pieces = 0; var loudest = 0f
            while (alive && wanted()) {
                val n = mic.read(chunk, 0, chunk.size)
                if (n <= 0) return null
                val state = breath.add(FloatArray(n) { chunk[it] / 32768f })
                loudest = maxOf(loudest, breath.level); onLevel(breath.level)
                // The first moments tell how loud the room is.
                if (++pieces == 3) breath.named()
                if (state == Breath.State.TALKING && !talking) { talking = true; Thread(writer, "writer").start() }
                if (state == Breath.State.DONE) break
                // Nothing but zeros is a microphone the phone keeps from us, and not a quiet room.
                if (!talking && pieces > 70) return if (loudest == 0f) null else ""
            }
            if (!alive || !wanted() || !talking) { if (talking) runCatching { writer.get().release() }; return "" }
        } finally { runCatching { mic.stop() }; mic.release() }
        val began = System.currentTimeMillis()
        return Breath.task(writer.get().write(breath.sound()), Config(context).name).orEmpty().also { Log.i("OpenPhone", "Voice: own ear, written in ${System.currentTimeMillis() - began} ms, words: ${it.isNotEmpty()}") }
    }

    companion object {
        /** When Google's speech service last couldn't be reached. Trying it again right after only makes the user wait. */
        @Volatile private var failed = 0L
        fun failed() { failed = System.currentTimeMillis() }
        fun worked() { failed = 0L }
        fun cutOff(context: Context) = Bench.cutOff(context) || System.currentTimeMillis() - failed in 0..5 * 60_000L
    }
}
