package com.stillm8.openphone

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** The sound of the cursor's drop bursting: two small bubbles, the second one higher. Silent when the phone is. */
object Pop {
    private const val RATE = 44_100
    const val MS = 260

    /** A bubble's tone runs up quickly while it dies away. */
    fun wave(): ShortArray {
        val out = FloatArray(RATE * MS / 1000)
        fun bubble(at: Double, from: Double, to: Double, loud: Double) {
            var turn = 0.0
            for (i in (at * RATE).toInt() until out.size) {
                val t = i / RATE.toDouble() - at
                turn += 2 * PI * (from + (to - from) * (1 - exp(-t * 28))) / RATE
                // The first moment fades in, or it would crackle.
                out[i] += (sin(turn) * exp(-t * 34) * minOf(1.0, t * 700) * loud).toFloat()
            }
        }
        bubble(0.0, 330.0, 900.0, 0.55); bubble(0.095, 520.0, 1500.0, 0.75)
        return ShortArray(out.size) { (out[it].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort() }
    }

    fun play() {
        runCatching {
            val wave = wave()
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(wave.size * 2).build()
            track.write(wave, 0, wave.size)
            track.play()
            Handler(Looper.getMainLooper()).postDelayed({ runCatching { track.release() } }, MS + 400L)
        }.onFailure { Log.w("OpenPhone", "No sound: ${it.javaClass.simpleName}") }
    }
}
