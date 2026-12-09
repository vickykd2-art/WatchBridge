package com.beingvktech.watchbridge

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Sends messages to an ntfy server (ntfy.sh by default). The ntfy iPhone app shows them, and the watch mirrors them. */
object Ntfy {
    private const val TAG = "WatchBridge"
    private val executor = Executors.newSingleThreadExecutor()

    fun publish(
        ctx: Context,
        title: String,
        message: String,
        tags: List<String> = emptyList(),
        priority: Int = 3,
        actions: JSONArray? = null,
        onResult: ((Boolean, String) -> Unit)? = null,
    ) {
        val p = Prefs(ctx)
        val body = JSONObject().apply {
            put("topic", p.topic)
            put("title", title.take(250))
            put("message", message.ifBlank { " " }.take(3500))
            put("priority", priority.coerceIn(1, 5))
            if (tags.isNotEmpty()) put("tags", JSONArray(tags))
            if (actions != null && actions.length() > 0) put("actions", actions)
        }.toString()
        val server = p.server
        val token = p.token

        executor.execute {
            var ok = false
            var info = ""
            for (attempt in 1..2) {
                try {
                    val c = URL(server).openConnection() as HttpURLConnection
                    c.requestMethod = "POST"
                    c.doOutput = true
                    c.connectTimeout = 10_000
                    c.readTimeout = 15_000
                    c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    if (token.isNotBlank()) c.setRequestProperty("Authorization", "Bearer $token")
                    c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    val code = c.responseCode
                    ok = code in 200..299
                    info = "HTTP $code"
                    if (!ok) info += " " + (c.errorStream?.bufferedReader()?.use { it.readText() }?.take(200) ?: "")
                    c.disconnect()
                } catch (e: Exception) {
                    info = e.javaClass.simpleName + ": " + (e.message ?: "")
                }
                if (ok) break
                Log.w(TAG, "publish failed (attempt $attempt): $info")
                try { Thread.sleep(3000) } catch (_: InterruptedException) { }
            }
            onResult?.invoke(ok, info)
        }
    }

    /** An ntfy "http" action button: tapping it on iPhone/Watch posts [command] to the reply topic. */
    fun commandButton(p: Prefs, label: String, command: String): JSONObject =
        JSONObject().apply {
            put("action", "http")
            put("label", label.take(40))
            put("url", "${p.server}/${p.replyTopic}")
            put("method", "POST")
            put("body", "${p.secret}|$command")
            put("clear", true)
            if (p.token.isNotBlank()) put("headers", JSONObject().put("Authorization", "Bearer ${p.token}"))
        }
}
