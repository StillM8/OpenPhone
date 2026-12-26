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

/**
 * Waits for "Hey OpenPhone" with a small model on the phone. Sound is checked in memory and thrown away:
 * nothing is saved or sent. [wanted] says whether it may listen right now; the microphone is let go as soon as it can't.
 */
class Wake(private val context: Context, private val wanted: () -> Boolean, private val heard: () -> Unit) {
    @Volatile private var alive = true
    private val thread = Thread({ guard() }, "wake").apply { priority = Thread.MIN_PRIORITY + 1; start() }

    fun stop() { alive = false; thread.interrupt() }

    private fun guard() = try { listen() } catch (e: InterruptedException) { Unit } catch (e: Throwable) {
        Log.w("OpenPhone", "Wake phrase stopped: ${e.javaClass.simpleName} ${e.message}")
    }

    @SuppressLint("MissingPermission")
    private fun listen() {
        val spotter = WakeModel.open(context)
        try {
            while (alive) {
                if (!wanted() || context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    Thread.sleep(400); continue
                }
                if (hear(spotter)) { heard(); Thread.sleep(1500) }
            }
        } finally { spotter.release() }
    }

    /** True when the phrase was said; false when it had to stop listening. */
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
            while (alive && wanted()) {
                val n = mic.read(chunk, 0, chunk.size)
                if (n <= 0) { Thread.sleep(1000); return false }
                stream.acceptWaveform(FloatArray(n) { chunk[it] / 32768f }, RATE)
                while (spotter.isReady(stream)) {
                    spotter.decode(stream)
                    if (spotter.getResult(stream).keyword.isNotEmpty()) { Log.i("OpenPhone", "Wake phrase: heard"); return true }
                }
            }
            return false
        } finally {
            runCatching { mic.stop() }
            mic.release()
            stream.release()
        }
    }

    companion object { const val RATE = 16000 }
}
