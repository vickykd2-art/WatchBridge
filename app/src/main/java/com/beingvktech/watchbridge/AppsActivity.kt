package com.beingvktech.watchbridge

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Tick the apps whose notifications should go to the watch. */
class AppsActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val p = Prefs(this)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad * 2)
        }
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(root) })

        TextView(this).apply {
            text = "Ticked apps are forwarded to the watch. Apps marked • have sent notifications recently.\n" +
                "Tip: untick banking/OTP apps if you'd rather keep them off the internet relay."
            textSize = 14f
            setPadding(0, 0, 0, pad)
            root.addView(this)
        }
        val loading = TextView(this).apply { text = "Loading apps…"; root.addView(this) }

        Thread {
            val pm = packageManager
            val launchable = pm.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
            ).map { it.activityInfo.packageName }
            val seen = p.seen
            val items = (launchable + seen).toSet()
                .filter { it != packageName }
                .map { pkg ->
                    val label = try {
                        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                    } catch (e: Exception) {
                        pkg
                    }
                    Triple(pkg, label, pkg in seen)
                }
                .sortedWith(compareByDescending<Triple<String, String, Boolean>> { it.third }.thenBy { it.second.lowercase() })

            runOnUiThread {
                root.removeView(loading)
                val blocked = p.blocked
                items.forEach { (pkg, label, wasSeen) ->
                    CheckBox(this).apply {
                        text = if (wasSeen) "$label  •" else label
                        textSize = 15f
                        isChecked = pkg !in blocked
                        setOnCheckedChangeListener { _, checked -> p.setBlocked(pkg, !checked) }
                        root.addView(this)
                    }
                }
            }
        }.start()
    }
}
