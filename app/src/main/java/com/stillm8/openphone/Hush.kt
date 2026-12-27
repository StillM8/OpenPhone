package com.stillm8.openphone

import kotlin.math.sqrt

/**
 * Keeps silence away from the model that waits for the name, as working through it is what costs battery. It takes tenths of a second and
 * hands them on only around a sound, along with the moment before, so the start of the name isn't cut off.
 */
class Hush {
    private val before = ArrayDeque<FloatArray>()
    private var room = -1f
    private var left = 0

    /** What the model should hear now: nothing, this piece, or this piece with the ones before it. */
    fun add(sound: FloatArray): List<FloatArray> {
        val loud = sqrt(sound.fold(0f) { a, v -> a + v * v } / sound.size)
        // The room's own noise: down at once, up slowly, so a fan is soon ignored and talking isn't.
        room = if (room < 0 || loud < room) loud else room + (loud - room) * 0.02f
        if (loud > maxOf(room * 1.6f, LEAST)) left = AFTER
        if (left == 0) { before += sound; if (before.size > BEFORE) before.removeFirst(); return emptyList() }
        left--
        return (before + listOf(sound)).also { before.clear() }
    }

    companion object {
        private const val LEAST = 0.0012f
        private const val BEFORE = 8
        /** The model needs to hear a little past the end to be sure. */
        private const val AFTER = 15
    }
}
