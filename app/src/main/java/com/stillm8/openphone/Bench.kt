package com.stillm8.openphone

import android.content.Context
import android.util.Base64
import java.io.File

/**
 * Writes down everything about a run, to find out afterwards why it went as it did: what the AI was shown and answered, and what each step
 * and script came to. Off unless the folder "bench" exists in the app's private storage, which only a developer can make over a cable.
 */
object Bench {
    private var began = 0L
    private var shots = 0
    private fun dir(c: Context) = File(c.filesDir, "bench").takeIf { it.isDirectory }

    /** For trying out what happens without Google's speech service. */
    fun cutOff(c: Context) = dir(c)?.let { File(it, "no-google").exists() } == true

    @Synchronized fun note(c: Context, kind: String, text: () -> String) {
        val d = dir(c) ?: return
        val now = System.currentTimeMillis()
        if (kind == "TASK" || began == 0L) began = now
        runCatching { File(d, "log.txt").appendText("\n[%.1f] %s %s\n".format((now - began) / 1000f, kind, text())) }
    }

    @Synchronized fun pictures(c: Context, all: List<String>) {
        val d = dir(c) ?: return
        for (p in all) runCatching { File(d, "%04d.jpg".format(++shots)).writeBytes(Base64.decode(p, Base64.DEFAULT)); note(c, "PICTURE") { "$shots" } }
    }
}
