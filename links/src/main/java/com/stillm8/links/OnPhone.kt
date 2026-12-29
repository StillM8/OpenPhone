package com.stillm8.links

import android.app.SearchManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.KeyEvent
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Services that are used through their own app on this phone, with what Android offers every app. There is nothing to sign in to.
 * Spotify is one: its rules don't let an assistant use its sign-in, and this needs none.
 */
internal class OnPhone(private val context: Context) {
    fun has(app: String) = context.packageManager.getLaunchIntentForPackage(app) != null

    fun call(service: Service, name: String, args: JSONObject): Outcome {
        if (!has(service.app)) return Outcome("${service.name} isn't on this phone any more", false)
        return when (name) {
            "play" -> play(service, args.optString("what").trim(), args.optString("kind"))
            "find" -> {
                val what = args.optString("what").trim()
                open(Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:" + Uri.encode(what))).setPackage(service.app))
                Outcome("${service.name} is open and shows what it found for \"$what\"", true)
            }
            in KEYS -> { press(KEYS.getValue(name)); Outcome("Done", true) }
            else -> Outcome("It can't do that", false)
        }
    }

    private fun play(service: Service, what: String, kind: String): Outcome {
        if (what.isEmpty()) { press(KeyEvent.KEYCODE_MEDIA_PLAY); return Outcome("Done", true) }
        // First without opening anything, by the controls it gives cars, watches and the like.
        player(service)?.let { (browser, c) ->
            try { playing(c, what)?.let { return Outcome("${service.name} plays $it", true, JSONObject().put("playing", true)) } } finally { main.post { browser.disconnect() } }
        }
        val i = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).setPackage(service.app).putExtra(SearchManager.QUERY, what)
        when (kind) {
            "artist" -> i.putExtra(MediaStore.EXTRA_MEDIA_FOCUS, MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE).putExtra(MediaStore.EXTRA_MEDIA_ARTIST, what)
            "album" -> i.putExtra(MediaStore.EXTRA_MEDIA_FOCUS, MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE).putExtra(MediaStore.EXTRA_MEDIA_ALBUM, what)
            else -> i.putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
        }
        val audio = context.getSystemService(AudioManager::class.java)
        val before = audio.isMusicActive
        open(i)
        // Spotify starts some things by itself and only shows what it found for others. The caller gets to know which.
        val until = SystemClock.elapsedRealtime() + 3000
        while (!before && !audio.isMusicActive && SystemClock.elapsedRealtime() < until) Thread.sleep(100)
        return if (!before && audio.isMusicActive) Outcome("${service.name} plays \"$what\" now", true, JSONObject().put("playing", true))
        else Outcome("${service.name} is open and shows what it found for \"$what\", but hasn't started it. Tap the one that fits on the screen, then see that it plays", true)
    }

    /** The app's player, from its media service. Null when it doesn't let this app in. Not for the main thread, which has to answer meanwhile. */
    private fun player(service: Service): Pair<MediaBrowser, MediaController>? {
        if (Looper.myLooper() == Looper.getMainLooper()) return null
        return context.packageManager.queryIntentServices(Intent("android.media.browse.MediaBrowserService").setPackage(service.app), 0).firstNotNullOfOrNull { player(service, it.serviceInfo) }
    }

    private fun player(service: Service, s: ServiceInfo): Pair<MediaBrowser, MediaController>? {
        val answered = CountDownLatch(1)
        var browser: MediaBrowser? = null
        var found: MediaController? = null
        main.post {
            try {
                browser = MediaBrowser(context, ComponentName(s.packageName, s.name), object : MediaBrowser.ConnectionCallback() {
                    override fun onConnected() { found = browser?.let { MediaController(context, it.sessionToken) }; answered.countDown() }
                    override fun onConnectionFailed() { Log.i("Links", "${service.name} doesn't let this app use its player: ${s.name.substringAfterLast('.')}"); answered.countDown() }
                }, null).also { it.connect() }
            } catch (e: RuntimeException) { Log.w("Links", "No player: ${e.javaClass.simpleName}"); answered.countDown() }
        }
        answered.await(4, TimeUnit.SECONDS)
        val b = browser; val c = found
        if (b != null && c != null) return b to c
        main.post { b?.disconnect() }
        return null
    }

    /** Has it look for [what] and play it. Gives what plays then, or null when nothing new started. */
    private fun playing(c: MediaController, what: String): String? {
        fun name() = c.metadata?.let { m -> listOfNotNull(m.getString(MediaMetadata.METADATA_KEY_TITLE), m.getString(MediaMetadata.METADATA_KEY_ARTIST)).joinToString(" by ") }.orEmpty()
        fun runs() = c.playbackState?.state == PlaybackState.STATE_PLAYING
        val before = name(); val ran = runs()
        Log.i("Links", "Asks its player, takes searches: ${(c.playbackState?.actions ?: 0) and PlaybackState.ACTION_PLAY_FROM_SEARCH != 0L}")
        c.transportControls.playFromSearch(what, Bundle())
        val until = SystemClock.elapsedRealtime() + 6000
        while (SystemClock.elapsedRealtime() < until) {
            Thread.sleep(100)
            if (runs() && name().isNotEmpty() && (name() != before || !ran)) { Log.i("Links", "Its player started"); return name() }
        }
        Log.i("Links", "Its player didn't start anything")
        return null
    }

    private val main = Handler(Looper.getMainLooper())

    private fun open(i: Intent) = context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    /** Goes to whatever played last, as the buttons on headphones do. */
    private fun press(key: Int) = context.getSystemService(AudioManager::class.java).let {
        it.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key)); it.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
    }

    companion object {
        private val KEYS = mapOf("pause" to KeyEvent.KEYCODE_MEDIA_PAUSE, "resume" to KeyEvent.KEYCODE_MEDIA_PLAY, "next" to KeyEvent.KEYCODE_MEDIA_NEXT, "previous" to KeyEvent.KEYCODE_MEDIA_PREVIOUS)

        /** In the same words as a service on the web. None of it changes anything that lasts, so it counts as looking. */
        val TOOLS: List<JSONObject> = listOf(
            tool("play", "Play something", "Finds a song, artist, album, playlist or podcast by name in its app and says whether it plays or still has to be tapped", "what" to "string", "kind" to "song|artist|album|playlist|podcast"),
            tool("find", "Show in Spotify", "Opens the search of Spotify, for when the user wants to choose", "what" to "string"),
            tool("pause", "Pause", "Pauses what plays"), tool("resume", "Go on", "Goes on with what was paused"),
            tool("next", "Next", "Skips to the next one"), tool("previous", "Previous", "Goes back to the one before"),
        )

        private fun tool(name: String, title: String, about: String, vararg takes: Pair<String, String>) = JSONObject().put("name", name).put("title", title).put("description", about)
            .put("annotations", JSONObject().put("readOnlyHint", true))
            .put("inputSchema", JSONObject().put("type", "object").put("required", JSONArray(takes.map { it.first }.filter { it == "what" })).put("properties", JSONObject().apply {
                takes.forEach { (n, t) -> put(n, if ('|' in t) JSONObject().put("type", "string").put("enum", JSONArray(t.split('|'))) else JSONObject().put("type", t)) }
            }))
    }
}
