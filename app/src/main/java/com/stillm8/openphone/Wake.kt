package com.stillm8.openphone

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.k2fsa.sherpa.onnx.KeywordSpotter
import java.util.concurrent.FutureTask

/**
 * Waits for "Hey OpenPhone" with a small model on the phone. Sound is checked in memory and thrown away:
 * nothing is saved or sent. [wanted] says whether it may listen right now; the microphone is let go as soon as it can't. Until then it sleeps
 * for up to [rest] milliseconds, or until [look] wakes it.
 */
class Wake(private val context: Context, private val wanted: () -> Boolean, private val rest: () -> Long, private val events: Events) {
    interface Events {
        fun onName()
        /** The user went on talking, so this keeps listening. */
        fun onBreath()
        fun onLevel(level: Float)
        /** Null when it could not be understood. */
        fun onBreathText(text: String?)
    }

    @Volatile private var alive = true
    private val thread = Thread({ guard() }, "wake").apply { priority = Thread.MIN_PRIORITY + 1; start() }

    private val change = Object()
    private var changed = false

    /** Something changed, such as the screen being unlocked, so see again whether it may listen. */
    fun look() = synchronized(change) { changed = true; change.notifyAll() }

    private fun rest(ms: Long) = synchronized(change) { if (!changed) change.wait(ms); changed = false }

    fun stop() { alive = false; thread.interrupt() }

    /** Keeps going after a problem, such as a microphone another app is holding on to. */
    private fun guard() {
        var wait = 2000L
        while (alive) try { listen() } catch (e: InterruptedException) { if (!alive) return } catch (e: Throwable) {
            Log.w("OpenPhone", "Wake phrase had a problem: ${e.javaClass.simpleName} ${e.message}")
            try { Thread.sleep(wait) } catch (e: InterruptedException) { return }
            wait = minOf(wait * 2, 60_000)
        }
    }

    @SuppressLint("MissingPermission")
    private fun listen() {
        val spotter = WakeModel.open(context)
        try {
            while (alive) {
                if (!wanted() || context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    rest(rest()); continue
                }
                if (hear(spotter)) Thread.sleep(1500)
            }
        } finally { spotter.release() }
    }

    /** True when the phrase was said and passed on; false when it had to stop listening. */
    @SuppressLint("MissingPermission")
    private fun hear(spotter: KeywordSpotter): Boolean {
        val least = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(least, RATE))
        val stream = spotter.createStream("")
        try {
            if (mic.state != AudioRecord.STATE_INITIALIZED) { Thread.sleep(3000); return false }
            mic.startRecording()
            Log.i("OpenPhone", "Wake phrase: listening")
            val chunk = ShortArray(RATE / 10)
            var count = 0
            var fed = 0L
            val hush = Hush()
            val breath = if (WakeModel.writes(context)) Breath() else null
            while (alive && wanted()) {
                val n = mic.read(chunk, 0, chunk.size)
                if (n <= 0) { Thread.sleep(1000); return false }
                // Every five seconds: Android can mute an app at any time, and doesn't say so.
                if (count++ % 50 == 0) {
                    val now = mic.activeRecordingConfiguration?.isClientSilenced == true
                    if (now != muted) Log.w("OpenPhone", "Wake phrase: muted by the phone=$now")
                    muted = now
                }
                val sound = FloatArray(n) { chunk[it] / 32768f }
                breath?.add(sound)
                val heard = hush.add(sound)
                if (heard.isEmpty()) continue
                heard.forEach { stream.acceptWaveform(it, RATE); fed += it.size }
                while (spotter.isReady(stream)) {
                    spotter.decode(stream)
                    val found = spotter.getResult(stream)
                    if (found.keyword.isNotEmpty()) {
                        Log.i("OpenPhone", "Wake phrase: heard")
                        // A call can have come in since it last asked.
                        if (!wanted()) return false
                        if (breath == null || !goOn(mic, chunk, breath, fed.toFloat() / RATE - (found.timestamps.lastOrNull() ?: 0f))) { mic.stop(); events.onName() }
                        return true
                    }
                }
            }
            return false
        } finally {
            runCatching { mic.stop() }
            mic.release()
            stream.release()
        }
    }

    /** True when the task came in the same breath and was dealt with here. */
    private fun goOn(mic: AudioRecord, chunk: ShortArray, breath: Breath, ago: Float): Boolean {
        breath.named(ago)
        var talking = false
        val writer = FutureTask { Writer(context) }
        while (alive) {
            val n = mic.read(chunk, 0, chunk.size)
            if (n <= 0) break
            when (breath.add(FloatArray(n) { chunk[it] / 32768f })) {
                Breath.State.PAUSED -> return false
                Breath.State.TALKING -> { if (!talking) { talking = true; Thread(writer, "writer").start(); Log.i("OpenPhone", "Voice: same breath"); events.onBreath() }; events.onLevel(breath.level) }
                Breath.State.DONE -> break
                Breath.State.WAITING -> Unit
            }
        }
        if (!talking) return false
        mic.stop()
        val began = System.currentTimeMillis()
        val text = runCatching { Breath.task(writer.get().write(breath.sound()), Config(context).name) }
            .onFailure { Log.w("OpenPhone", "Writing it down failed: ${it.javaClass.simpleName} ${it.message}") }.getOrNull()
        Log.i("OpenPhone", "Voice: written on the phone in ${System.currentTimeMillis() - began} ms, words: ${text != null}")
        events.onBreathText(text)
        return true
    }

    companion object {
        const val RATE = 16000

        /** True when the phone lets it "listen" but only hands over silence. */
        @Volatile var muted = false
    }
}
