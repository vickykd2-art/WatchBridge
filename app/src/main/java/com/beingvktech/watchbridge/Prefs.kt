package com.beingvktech.watchbridge

import android.content.Context
import java.security.SecureRandom

/** All app settings, stored privately on the phone. */
class Prefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("watchbridge", Context.MODE_PRIVATE)

    init {
        // First launch: create a random private topic and a secret used to sign commands from the watch.
        if (!sp.contains("topic")) {
            sp.edit()
                .putString("topic", "wb-" + randomId(20))
                .putString("secret", randomId(12))
                .apply()
        }
    }

    var enabled: Boolean
        get() = sp.getBoolean("enabled", true)
        set(v) = sp.edit().putBoolean("enabled", v).apply()

    var server: String
        get() = (sp.getString("server", DEFAULT_SERVER) ?: DEFAULT_SERVER).trim().trimEnd('/')
        set(v) = sp.edit().putString("server", v.trim().trimEnd('/')).apply()

    var topic: String
        get() = sp.getString("topic", "") ?: ""
        set(v) = sp.edit().putString("topic", v).apply()

    /** Topic the watch/iPhone writes back to (replies, ring, status). */
    val replyTopic: String get() = "$topic-reply"

    var token: String
        get() = sp.getString("token", "") ?: ""
        set(v) = sp.edit().putString("token", v.trim()).apply()

    val secret: String get() = sp.getString("secret", "") ?: ""

    var quickRepliesRaw: String
        get() = sp.getString("quickReplies", "OK, On my way, Call you later") ?: ""
        set(v) = sp.edit().putString("quickReplies", v).apply()

    val quickReplies: List<String>
        get() = quickRepliesRaw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(3)

    var includeText: Boolean
        get() = sp.getBoolean("includeText", true)
        set(v) = sp.edit().putBoolean("includeText", v).apply()

    var onlyWhenScreenOff: Boolean
        get() = sp.getBoolean("onlyScreenOff", false)
        set(v) = sp.edit().putBoolean("onlyScreenOff", v).apply()

    var lowBattery: Int
        get() = sp.getInt("lowBattery", 15)
        set(v) = sp.edit().putInt("lowBattery", v).apply()

    /** Packages that are NOT forwarded. */
    val blocked: Set<String>
        get() = HashSet(sp.getStringSet("blocked", DEFAULT_BLOCKED) ?: DEFAULT_BLOCKED)

    fun setBlocked(pkg: String, block: Boolean) {
        val s = blocked.toMutableSet()
        if (block) s.add(pkg) else s.remove(pkg)
        sp.edit().putStringSet("blocked", s).apply()
    }

    /** Packages that have posted notifications (shown first in the app list). */
    val seen: Set<String>
        get() = HashSet(sp.getStringSet("seen", emptySet()) ?: emptySet())

    fun markSeen(pkg: String) {
        val s = seen.toMutableSet()
        if (s.add(pkg)) sp.edit().putStringSet("seen", s).apply()
    }

    /** URL that publishes a command to the reply topic with a simple GET (for iPhone/Watch Shortcuts). */
    fun commandUrl(command: String): String =
        "$server/$replyTopic/publish?message=" + java.net.URLEncoder.encode("$secret|$command", "UTF-8")

    companion object {
        const val DEFAULT_SERVER = "https://ntfy.sh"
        val DEFAULT_BLOCKED = setOf("android", "com.android.systemui")

        private val rnd = SecureRandom()
        private const val CHARS = "abcdefghijkmnpqrstuvwxyz23456789"
        fun randomId(n: Int): String = (1..n).map { CHARS[rnd.nextInt(CHARS.length)] }.joinToString("")
    }
}
