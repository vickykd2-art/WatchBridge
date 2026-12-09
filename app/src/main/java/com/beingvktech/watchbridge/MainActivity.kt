package com.beingvktech.watchbridge

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray

/** Settings screen. Built in code (no layout files) to keep the project small. */
class MainActivity : Activity() {

    private lateinit var p: Prefs
    private lateinit var status: TextView
    private lateinit var enabled: Switch
    private lateinit var includeText: Switch
    private lateinit var screenOff: Switch
    private lateinit var server: EditText
    private lateinit var topic: EditText
    private lateinit var token: EditText
    private lateinit var replies: EditText
    private lateinit var lowBat: EditText
    private lateinit var iphoneInfo: TextView
    private lateinit var shortcutInfo: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        p = Prefs(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(32))
        }
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(root) })

        header(root, "Status")
        status = text(root, "")
        button(root, "1 · Allow notification access") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        button(root, "2 · Allow running in background (battery)") { requestBatteryExemption() }

        header(root, "Forwarding")
        enabled = toggle(root, "Forwarding on", p.enabled)
        includeText = toggle(root, "Include message text (off = only app + sender)", p.includeText)
        screenOff = toggle(root, "Only forward when the Samsung screen is off", p.onlyWhenScreenOff)
        button(root, "📱 Choose apps to forward") { startActivity(Intent(this, AppsActivity::class.java)) }

        header(root, "Watch buttons & alerts")
        replies = field(root, "Quick replies (comma separated, max 3)", p.quickRepliesRaw)
        lowBat = field(root, "Low-battery alert at % (0 = off)", p.lowBattery.toString(), number = true)

        header(root, "ntfy connection")
        server = field(root, "Server", p.server)
        topic = field(root, "Topic (keep it secret: it works like a password)", p.topic)
        button(root, "🎲 New random topic") { topic.setText("wb-" + Prefs.randomId(20)) }
        token = field(root, "Access token (optional, only if you use an ntfy account)", p.token)

        button(root, "💾 Save") { save(); toast("Saved") }
        button(root, "📤 Save + send test to watch") { save(); sendTest() }

        header(root, "iPhone setup")
        iphoneInfo = text(root, "")
        button(root, "Copy topic") { copy(p.topic) }

        header(root, "Apple Watch Shortcuts (optional)")
        shortcutInfo = text(root, "")
        button(root, "Copy 'Ring my Samsung' URL") { copy(p.commandUrl("ring")) }
        button(root, "Copy 'Battery status' URL") { copy(p.commandUrl("status")) }
        button(root, "Copy 'Reply to last message' URL (add text at end)") { copy(p.commandUrl("r|last|")) }

        refreshInfo()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    // ---------------------------------------------------------------- actions

    private fun save() {
        p.enabled = enabled.isChecked
        p.includeText = includeText.isChecked
        p.onlyWhenScreenOff = screenOff.isChecked
        p.server = server.text.toString().trim().ifEmpty { Prefs.DEFAULT_SERVER }
        val t = topic.text.toString().trim().filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(64)
        if (t.length >= 8) p.topic = t else toast("Topic too short, kept the old one")
        p.token = token.text.toString()
        p.quickRepliesRaw = replies.text.toString()
        p.lowBattery = lowBat.text.toString().toIntOrNull()?.coerceIn(0, 100) ?: 15
        topic.setText(p.topic)
        ForwarderService.instance?.restartReplyListener()
        refreshInfo()
        refreshStatus()
    }

    private fun sendTest() {
        val buttons = JSONArray()
            .put(Ntfy.commandButton(p, "📳 Ring phone", "ring"))
            .put(Ntfy.commandButton(p, "🔋 Battery", "status"))
        Ntfy.publish(
            this, "Watch Bridge ✅", "It works! Tap a button to test the way back to your Samsung.",
            listOf("watch"), 4, buttons,
        ) { ok, info ->
            runOnUiThread { toast(if (ok) "Sent ✓ Check your iPhone / watch" else "Failed: $info") }
        }
    }

    private fun requestBatteryExemption() {
        try {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            )
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun refreshStatus() {
        val cn = ComponentName(this, ForwarderService::class.java).flattenToString()
        val access = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")?.contains(cn) == true
        val battery = (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
        val running = ForwarderService.instance != null
        status.text = buildString {
            append("Notification access: ").append(if (access) "✅" else "❌ tap step 1").append('\n')
            append("Background allowed: ").append(if (battery) "✅" else "⚠️ tap step 2").append('\n')
            append("Listener running: ").append(if (running) "✅" else if (access) "⏳ (toggle access off/on if stuck)" else "❌")
        }
    }

    private fun refreshInfo() {
        val custom = p.server != Prefs.DEFAULT_SERVER
        iphoneInfo.text = buildString {
            append("1. On the iPhone, install \"ntfy\" from the App Store and allow notifications.\n")
            append("2. Tap + and enter topic:\n    ${p.topic}\n")
            if (custom) append("   Turn on \"Use another server\" and enter:\n    ${p.server}\n")
            append("3. Tap Subscribe.\n")
            append("4. iPhone → Watch app → Notifications → ntfy → Mirror iPhone Alerts.\n")
            append("5. Come back here and tap \"Save + send test\".")
        }
        shortcutInfo.text = buildString {
            append("In the iPhone Shortcuts app, make a shortcut with one action, \"Get Contents of URL\", ")
            append("and paste one of these URLs. Turn on \"Show on Apple Watch\". ")
            append("For replies: add \"Dictate Text\", then \"URL Encode\", and put the encoded text at the end of the reply URL.")
            if (p.token.isNotBlank()) append("\n(With an access token these URLs also need ntfy's auth parameter.)")
        }
    }

    // ---------------------------------------------------------------- tiny UI helpers

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun header(root: LinearLayout, t: String) = TextView(this).apply {
        text = t
        textSize = 18f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(20), 0, dp(6))
        root.addView(this)
    }

    private fun text(root: LinearLayout, t: String) = TextView(this).apply {
        text = t
        textSize = 14f
        setTextIsSelectable(true)
        root.addView(this)
    }

    private fun button(root: LinearLayout, t: String, onClick: () -> Unit) = Button(this).apply {
        text = t
        isAllCaps = false
        setOnClickListener { onClick() }
        root.addView(this)
    }

    private fun toggle(root: LinearLayout, t: String, v: Boolean) = Switch(this).apply {
        text = t
        isChecked = v
        textSize = 15f
        setPadding(0, dp(8), 0, dp(8))
        root.addView(this)
    }

    private fun field(root: LinearLayout, label: String, value: String, number: Boolean = false): EditText {
        TextView(this).apply {
            text = label
            textSize = 13f
            setPadding(0, dp(8), 0, 0)
            root.addView(this)
        }
        return EditText(this).apply {
            setText(value)
            isSingleLine = true
            inputType = if (number) InputType.TYPE_CLASS_NUMBER
            else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            root.addView(this)
        }
    }

    private fun copy(s: String) {
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Watch Bridge", s))
        toast("Copied")
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
