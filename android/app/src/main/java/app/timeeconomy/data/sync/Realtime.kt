package app.timeeconomy.data.sync

import android.util.Log
import app.timeeconomy.BuildConfig
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject

/**
 * Live updates from Supabase Realtime: a websocket that hears about every change to the synced
 * tables (row-level security limits it to the signed-in user) and calls [onChange], which runs
 * the normal incremental pull. Reconnects with backoff; the 30-second poll stays as the backup.
 */
@Singleton
class Realtime @Inject constructor(
    private val api: SupabaseApi,
    private val appScope: CoroutineScope,
) {
    private val http = OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).build()
    private var job: Job? = null

    fun start(onChange: () -> Unit) {
        if (job != null) return
        job = appScope.launch {
            var backoff = 1_000L
            while (true) {
                api.account.filterNotNull().first() // only while signed in
                val connected = runCatching { session(onChange) }.onFailure { Log.i(TAG, "Realtime: ${it.message}") }.getOrDefault(false)
                // A session that got going resets the backoff; repeated failures wait up to a minute.
                backoff = if (connected) 1_000L else (backoff * 2).coerceAtMost(60_000L)
                delay(backoff)
            }
        }
    }

    /** One connection, until it closes or fails. Returns whether it joined. */
    private suspend fun session(onChange: () -> Unit): Boolean {
        var token = api.realtimeToken()
        val closed = Channel<Unit>(Channel.CONFLATED)
        var joined = false
        var ref = 0
        fun next() = (++ref).toString()
        val url = BuildConfig.SUPABASE_URL.trimEnd('/').replaceFirst("https://", "wss://") +
            "/realtime/v1/websocket?apikey=${BuildConfig.SUPABASE_KEY}&vsn=1.0.0"
        val socket = http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (msg.optString("event")) {
                    "postgres_changes" -> onChange()
                    "phx_reply" -> if (msg.optString("topic") == TOPIC) {
                        val status = msg.optJSONObject("payload")?.optString("status")
                        if (status == "ok" && !joined) {
                            joined = true
                            Log.i(TAG, "Realtime joined")
                            onChange() // catch up on anything missed while disconnected
                        } else if (status != "ok") {
                            Log.w(TAG, "Realtime refused: $text")
                            webSocket.close(1000, null)
                        }
                    }
                    "phx_error", "phx_close" -> webSocket.close(1000, null)
                }
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { closed.trySend(Unit) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.i(TAG, "Realtime dropped: ${t.message}")
                closed.trySend(Unit)
            }
        })
        socket.send(JSONObject()
            .put("topic", TOPIC).put("event", "phx_join").put("ref", next()).put("join_ref", "1")
            .put("payload", JSONObject()
                .put("config", JSONObject().put("postgres_changes", JSONArray(TABLES.map {
                    JSONObject().put("event", "*").put("schema", "public").put("table", it)
                })))
                .put("access_token", token))
            .toString())
        try {
            while (true) {
                if (withTimeoutOrNull(HEARTBEAT_MS) { closed.receive() } != null) return joined
                if (api.account.value == null) return joined // signed out
                socket.send(JSONObject().put("topic", "phoenix").put("event", "heartbeat").put("payload", JSONObject()).put("ref", next()).toString())
                // Tokens last an hour; hand the socket the new one when it's refreshed.
                val fresh = api.realtimeToken()
                if (fresh != token) {
                    token = fresh
                    socket.send(JSONObject().put("topic", TOPIC).put("event", "access_token").put("ref", next())
                        .put("payload", JSONObject().put("access_token", fresh)).toString())
                }
            }
        } finally {
            socket.cancel()
        }
    }

    private companion object {
        const val TAG = "Realtime"
        const val TOPIC = "realtime:sync"
        const val HEARTBEAT_MS = 25_000L
        val TABLES = listOf("activities", "rewards", "grants", "windows", "rules", "sessions")
    }
}
