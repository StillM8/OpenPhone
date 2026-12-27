package com.stillm8.openphone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews

/** Ways to open OpenPhone other than the bubble. They all go through [VoiceActivity], which checks that the phone is unlocked. */
object Ways {
    const val TALK = "talk"
    const val TYPE = "type"
    const val CONTROLS = "controls"
    private const val CHANNEL = "open"
    const val NOTE = 1

    /** [how] is one of the names above, or null to start the way the user last did. */
    fun intent(context: Context, how: String?): Intent = Intent(context, VoiceActivity::class.java)
        .setAction("com.stillm8.openphone.OPEN.${how ?: "last"}").putExtra(VoiceActivity.HOW, how)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)

    fun pending(context: Context, how: String?): PendingIntent =
        PendingIntent.getActivity(context, 0, intent(context, how), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun channel(context: Context) =
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, "Open OpenPhone", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })

    /** What Android asks for in return for priority during a task. */
    fun working(context: Context, config: Config): Notification {
        channel(context)
        return Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_mark).setColor(Tone.SKY)
            .setContentTitle("${config.name} is working").setContentIntent(pending(context, null))
            .setOngoing(true).setShowWhen(false).setLocalOnly(true).setVisibility(Notification.VISIBILITY_SECRET).build()
    }

    /** The quiet notification, or null when the settings don't ask for one. */
    fun notification(context: Context, config: Config): Notification? {
        if (!config.notification) return null
        channel(context)
        fun action(name: String, how: String) = Notification.Action.Builder(null as Icon?, name, pending(context, how)).build()
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_mark).setColor(Tone.SKY)
            .setContentTitle(if (config.wake) "Say “Hey ${config.name}”" else "OpenPhone")
            .setContentText(if (config.wake) "Listening on this phone while the screen is on" else "Tap to give it a task")
            .setContentIntent(pending(context, null))
            .addAction(action("Talk", TALK)).addAction(action("Type", TYPE)).addAction(action("Open", CONTROLS))
            .setOngoing(true).setShowWhen(false).setLocalOnly(true).setVisibility(Notification.VISIBILITY_SECRET).build()
    }

    fun clear(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(NOTE)
}

/** The button in the panel that drops down from the top. */
class OpenTile : TileService() {
    override fun onStartListening() {
        qsTile?.apply { 
            val on = AgentService.running != null
            state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            subtitle = if (on) "Tap to ask" else "Needs See and tap"
            updateTile()
        }
    }

    override fun onClick() {
        if (isLocked) unlockAndRun { open() } else open()
    }

    @Suppress("DEPRECATION")
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    private fun open() {
        AgentService.running?.let { return it.onPanel() }
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(Ways.pending(this, null)) else startActivityAndCollapse(Ways.intent(this, null))
    }
}

/** The search-style bar for the home screen. */
class OpenBar : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val views = RemoteViews(context.packageName, R.layout.bar).apply {
            val name = Config(context).name
            setTextViewText(R.id.ask, "Ask $name…")
            setContentDescription(R.id.bar, "Type a task for $name")
            setContentDescription(R.id.mic, "Talk to $name")
            setOnClickPendingIntent(R.id.bar, Ways.pending(context, Ways.TYPE))
            setOnClickPendingIntent(R.id.mic, Ways.pending(context, Ways.TALK))
        }
        ids.forEach { manager.updateAppWidget(it, views) }
    }

    companion object {
        /** Puts a changed name on the bars that are out already. */
        fun refresh(context: Context) {
            runCatching {
                val manager = AppWidgetManager.getInstance(context)
                OpenBar().onUpdate(context, manager, manager.getAppWidgetIds(android.content.ComponentName(context, OpenBar::class.java)))
            }
        }
    }
}
