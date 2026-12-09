package com.beingvktech.watchbridge

import android.app.Notification
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * The heart of the app.
 *  - Reads every Samsung notification and forwards it to ntfy -> iPhone -> Apple Watch.
 *  - Listens on the reply topic for commands coming back from the watch (reply, action, ring, status).
 *  - Sends a low-battery alert.
 */
class ForwarderService : NotificationListenerService() {

    companion object {
        private const val TAG = "WatchBridge"
        @Volatile var instance: ForwarderService? = null
            private set
    }

    private val main = Handler(Looper.getMainLooper())
    private val recent = HashMap<String, Long>()
    private var listener: ReplyListener? = null
    private var batteryRegistered = false
    private var lowBatteryAlerted = false
    private var player: MediaPlayer? = null
    private val stopRingRunnable = Runnable { stopRing() }

    // ---------------------------------------------------------------- lifecycle

    override fun onListenerConnected() {
        instance = this
        startReplyListener()
        registerBattery()
        Log.i(TAG, "listener connected")
    }

    override fun onListenerDisconnected() {
        cleanup()
        // Ask Android to reconnect us (helps after app updates / Samsung killing the service).
        requestRebind(ComponentName(this, ForwarderService::class.java))
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun cleanup() {
        stopReplyListener()
        unregisterBattery()
        stopRing()
        if (instance === this) instance = null
    }

    fun restartReplyListener() {
        stopReplyListener()
        startReplyListener()
    }

    private fun startReplyListener() {
        if (listener != null) return
        listener = ReplyListener().also { it.start() }
    }

    private fun stopReplyListener() {
        listener?.shutdown()
        listener = null
    }

    // ---------------------------------------------------------------- forwarding

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        try {
            forward(sbn)
        } catch (e: Exception) {
            Log.e(TAG, "forward failed", e)
        }
    }

    private fun forward(sbn: StatusBarNotification) {
        val p = Prefs(this)
        if (!p.enabled) return
        val pkg = sbn.packageName
        if (pkg == packageName) return
        p.markSeen(pkg)
        if (pkg in p.blocked) return

        val n = sbn.notification
        val isCall = n.category == Notification.CATEGORY_CALL
        // Only the ringing (incoming) call notification has a full-screen intent; skip the ongoing-call one.
        if (isCall && n.fullScreenIntent == null) return
        if (!isCall) {
            if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) return
            if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
            if (n.flags and Notification.FLAG_FOREGROUND_SERVICE != 0) return
            if (n.category == Notification.CATEGORY_PROGRESS ||
                n.category == Notification.CATEGORY_TRANSPORT ||
                n.category == Notification.CATEGORY_SERVICE
            ) return
        }
        if (p.onlyWhenScreenOff && (getSystemService(POWER_SERVICE) as PowerManager).isInteractive) return

        val ex = n.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        var text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            text = ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString("\n").orEmpty()
        }
        if (title.isEmpty() && text.isEmpty()) return

        // Apps often re-post the same notification; ignore repeats for 30 s (60 s for calls).
        val now = SystemClock.elapsedRealtime()
        val dedupKey = if (isCall) "$pkg|call|$title" else "$pkg|$title|$text"
        synchronized(recent) {
            val last = recent[dedupKey]
            if (last != null && now - last < (if (isCall) 60_000 else 30_000)) return
            recent[dedupKey] = now
            if (recent.size > 300) recent.entries.removeIf { now - it.value > 120_000 }
        }

        val appName = appLabel(pkg)
        val ownActions = n.actions?.toList() ?: emptyList()
        val allActions = ownActions + Notification.WearableExtender(n).actions
        val replyAction = allActions.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }
        val id = ReplyStore.put(Entry(if (title.isNotEmpty()) "$appName · $title" else appName, replyAction, ownActions))

        val buttons = JSONArray()
        if (isCall) {
            ownActions.take(3).forEachIndexed { i, a ->
                buttons.put(Ntfy.commandButton(p, a.title?.toString() ?: "Action ${i + 1}", "a|$id|$i"))
            }
        } else {
            val markRead = ownActions.indexOfFirst {
                (it.title?.toString()?.trim()?.lowercase() ?: "") in setOf("mark as read", "mark read", "read")
            }
            if (replyAction != null) {
                val max = if (markRead >= 0) 2 else 3
                p.quickReplies.take(max).forEach { r -> buttons.put(Ntfy.commandButton(p, "↩ $r", "r|$id|$r")) }
            }
            if (markRead >= 0) buttons.put(Ntfy.commandButton(p, "✓ Mark read", "a|$id|$markRead"))
        }

        val msgTitle = if (title.isNotEmpty()) "$appName · $title" else appName
        val msgBody = when {
            !p.includeText -> if (isCall) "Incoming call" else "New notification"
            isCall -> "📞 Incoming call" + if (text.isNotEmpty()) " — $text" else ""
            text.isNotEmpty() -> text
            else -> title
        }
        Ntfy.publish(
            this, msgTitle, msgBody,
            tags = listOf(if (isCall) "telephone_receiver" else "speech_balloon"),
            priority = if (isCall) 5 else 3,
            actions = buttons,
        )
    }

    private fun appLabel(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        pkg.substringAfterLast('.')
    }

    // ---------------------------------------------------------------- commands from the watch

    /** Command format: "<secret>|r|<id>|<text>", "<secret>|a|<id>|<index>", "<secret>|ring", "<secret>|stop", "<secret>|status". */
    private fun handleCommand(raw: String) {
        val parts = raw.trim().split("|", limit = 4)
        val p = Prefs(this)
        if (parts.size < 2 || parts[0] != p.secret) return // not ours / wrong secret: ignore
        when (parts[1].trim().lowercase()) {
            "r" -> if (parts.size == 4) doReply(parts[2], parts[3])
            "a" -> if (parts.size == 4) doAction(parts[2], parts[3].toIntOrNull() ?: -1)
            "ring" -> ring()
            "stop" -> stopRing()
            "status" -> sendStatus()
        }
    }

    private fun doReply(id: String, text: String) {
        val e = ReplyStore.get(id)
        val a = e?.reply
        if (e == null || a == null) {
            Ntfy.publish(this, "Watch Bridge", "⚠️ That message can't be replied to anymore. Reply on the phone.", listOf("warning"), 2)
            return
        }
        try {
            val inputs = a.remoteInputs
            val results = Bundle()
            inputs.forEach { if (it.allowFreeFormInput) results.putCharSequence(it.resultKey, text) }
            val intent = Intent()
            RemoteInput.addResultsToIntent(inputs, intent, results)
            a.actionIntent.send(this, 0, intent)
            Ntfy.publish(this, "✓ Reply sent", "${e.label}\n↩ $text", listOf("white_check_mark"), 2)
        } catch (ex: Exception) {
            Log.e(TAG, "reply failed", ex)
            Ntfy.publish(this, "Watch Bridge", "⚠️ Reply failed: ${ex.javaClass.simpleName}", listOf("warning"), 3)
        }
    }

    private fun doAction(id: String, index: Int) {
        val e = ReplyStore.get(id)
        val a = e?.actions?.getOrNull(index)
        if (e == null || a == null) {
            Ntfy.publish(this, "Watch Bridge", "⚠️ That action expired.", listOf("warning"), 2)
            return
        }
        try {
            a.actionIntent.send()
            Ntfy.publish(this, "✓ Done", "${e.label}: ${a.title}", listOf("white_check_mark"), 2)
        } catch (ex: Exception) {
            Ntfy.publish(this, "Watch Bridge", "⚠️ Action failed: ${ex.javaClass.simpleName}", listOf("warning"), 3)
        }
    }

    private fun ring() {
        stopRing()
        try {
            val uri = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            val am = getSystemService(AUDIO_SERVICE) as AudioManager
            try {
                am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
            } catch (_: Exception) { }
            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setDataSource(this@ForwarderService, uri)
                isLooping = true
                prepare()
                start()
            }
            main.postDelayed(stopRingRunnable, 30_000)
            Ntfy.publish(this, "📳 ${deviceName()} is ringing", "Rings for 30 seconds.", listOf("loud_sound"), 2,
                JSONArray().put(Ntfy.commandButton(Prefs(this), "Stop ringing", "stop")))
        } catch (e: Exception) {
            Log.e(TAG, "ring failed", e)
        }
    }

    private fun stopRing() {
        main.removeCallbacks(stopRingRunnable)
        try { player?.stop() } catch (_: Exception) { }
        try { player?.release() } catch (_: Exception) { }
        player = null
    }

    private fun sendStatus() {
        val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val pct = batteryPct(i)
        val charging = (i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        Ntfy.publish(this, "🔋 ${deviceName()}", "Battery $pct%" + if (charging) " (charging)" else "", listOf("battery"), 3)
    }

    private fun deviceName(): String =
        Settings.Global.getString(contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL

    // ---------------------------------------------------------------- battery alert

    private fun batteryPct(i: Intent?): Int {
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        return if (level < 0 || scale <= 0) -1 else level * 100 / scale
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, i: Intent) {
            val th = Prefs(ctx).lowBattery
            if (th <= 0) return
            val pct = batteryPct(i)
            if (pct < 0) return
            val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            if (!plugged && pct <= th && !lowBatteryAlerted) {
                lowBatteryAlerted = true
                Ntfy.publish(ctx, "🪫 ${deviceName()} battery low", "$pct% left", listOf("battery"), 4)
            }
            if (plugged || pct > th + 5) lowBatteryAlerted = false
        }
    }

    private fun registerBattery() {
        if (batteryRegistered) return
        val f = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(batteryReceiver, f, RECEIVER_NOT_EXPORTED)
        else registerReceiver(batteryReceiver, f)
        batteryRegistered = true
    }

    private fun unregisterBattery() {
        if (!batteryRegistered) return
        try { unregisterReceiver(batteryReceiver) } catch (_: Exception) { }
        batteryRegistered = false
    }

    // ---------------------------------------------------------------- reply topic listener

    /** Keeps a streaming connection to <server>/<topic>-reply/json and runs each command that arrives. */
    private inner class ReplyListener : Thread("ntfy-reply") {
        @Volatile private var running = true
        @Volatile private var conn: HttpURLConnection? = null

        fun shutdown() {
            running = false
            interrupt()
            try { conn?.disconnect() } catch (_: Exception) { }
        }

        override fun run() {
            var backoff = 2_000L
            var since: String? = null
            var topicUsed = ""
            while (running) {
                try {
                    val p = Prefs(this@ForwarderService)
                    if (p.replyTopic != topicUsed) { since = null; topicUsed = p.replyTopic }
                    val url = "${p.server}/${p.replyTopic}/json" + (since?.let { "?since=$it" } ?: "")
                    val c = URL(url).openConnection() as HttpURLConnection
                    conn = c
                    c.connectTimeout = 15_000
                    c.readTimeout = 120_000 // ntfy sends a keepalive about every 45 s
                    if (p.token.isNotBlank()) c.setRequestProperty("Authorization", "Bearer ${p.token}")
                    c.inputStream.bufferedReader().use { r ->
                        backoff = 2_000L
                        while (running) {
                            val line = r.readLine() ?: break
                            if (line.isBlank()) continue
                            val o = JSONObject(line)
                            if (o.optString("event") != "message") continue
                            since = o.optString("id")
                            // Ignore stale commands (e.g. phone was offline for a while).
                            val ageSec = System.currentTimeMillis() / 1000 - o.optLong("time", 0)
                            if (ageSec > 600) continue
                            val msg = o.optString("message")
                            main.post { handleCommand(msg) }
                        }
                    }
                } catch (e: Exception) {
                    if (!running) break
                    Log.w(TAG, "reply stream: ${e.message}")
                }
                if (!running) break
                try { sleep(backoff) } catch (_: InterruptedException) { }
                backoff = (backoff * 2).coerceAtMost(60_000L)
            }
        }
    }
}
