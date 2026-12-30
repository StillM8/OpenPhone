package com.stillm8.openphone

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** For the tests only: writes down a recording with the files the app has downloaded, as an emulator has nothing to hear. Folder, model, language, recording. */
object EarCheck {
    @JvmStatic fun main(a: Array<String>) {
        System.load("${a[0]}/engine/libear.so")
        val b = ByteBuffer.wrap(File(a[3]).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); val sound = FloatArray(b.remaining()).also(b::get)
        val began = System.currentTimeMillis()
        val at = TinyEar.open("${a[0]}/${a[1]}.tzf", "${a[0]}/engine/silero_vad.onnx"); val open = System.currentTimeMillis() - began
        println("WORDS " + TinyEar.words(TinyEar.write(at, FloatArray(4800) + sound + FloatArray(4800), a[2]).toString(Charsets.UTF_8)))
        println("TIME open $open ms, all ${System.currentTimeMillis() - began} ms for ${sound.size / 16} ms"); TinyEar.close(at)
        runCatching { TinyEar.open("/nothing", "/nothing") }.onSuccess { println("BAD") }.onFailure { println("REFUSED ${it.javaClass.simpleName}") }
    }
}
