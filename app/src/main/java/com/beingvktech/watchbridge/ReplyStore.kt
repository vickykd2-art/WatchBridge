package com.beingvktech.watchbridge

import android.app.Notification

/** Remembers recent notifications so a button tap on the watch can trigger the right reply/action on the Samsung. */
data class Entry(
    val label: String,
    val reply: Notification.Action?,
    val actions: List<Notification.Action>,
)

object ReplyStore {
    // Random per-run prefix so buttons from before an app restart can't hit the wrong notification.
    private val session = Prefs.randomId(3)
    private var counter = 0
    private var lastReplyable: String? = null

    private val map = object : LinkedHashMap<String, Entry>(64, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean = size > 300
    }

    @Synchronized
    fun put(e: Entry): String {
        counter = (counter + 1) % 1_000_000
        val id = session + counter.toString(36)
        map[id] = e
        if (e.reply != null) lastReplyable = id
        return id
    }

    /** "last" = the most recent notification that can be replied to. */
    @Synchronized
    fun get(id: String): Entry? = if (id == "last") lastReplyable?.let { map[it] } else map[id]
}
