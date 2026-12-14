package app.timeeconomy.watch

import android.content.Context
import android.util.Log
import app.timeeconomy.core.SessionKind
import app.timeeconomy.data.EconomyRepository
import app.timeeconomy.formatMinutes
import app.timeeconomy.service.SessionController
import com.garmin.android.connectiq.ConnectIQ
import com.garmin.android.connectiq.IQApp
import com.garmin.android.connectiq.IQDevice
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Link to the Time Economy app on a Garmin watch, through Garmin Connect on the phone.
 *
 * The phone is the source of truth. The watch sends start and stop events (each start carries
 * the watch's own session UUID and start time); the phone applies them with the normal rules and
 * sends back a snapshot of the balance, the running session and the lists to pick from.
 * Does nothing when Garmin Connect isn't installed.
 */
@Singleton
class GarminBridge @Inject constructor(
    @ApplicationContext private val context: Context,
    private val economy: EconomyRepository,
    private val controller: SessionController,
    private val appScope: CoroutineScope,
) {
    private var connectIQ: ConnectIQ? = null
    private val app = IQApp(WATCH_APP_ID)
    private val devices = mutableSetOf<IQDevice>()

    @Volatile private var lastSnapshot: Map<String, Any>? = null

    fun start() {
        val ciq = ConnectIQ.getInstance(context, ConnectIQ.IQConnectType.WIRELESS)
        connectIQ = ciq
        runCatching {
            // autoUI = false: never pop dialogs from the background; the app works without a watch.
            ciq.initialize(context, false, object : ConnectIQ.ConnectIQListener {
                override fun onSdkReady() = registerDevices()
                override fun onInitializeError(status: ConnectIQ.IQSdkErrorStatus?) {
                    Log.i(TAG, "Connect IQ unavailable: $status")
                }
                override fun onSdkShutDown() = Unit
            })
        }.onFailure { Log.i(TAG, "Connect IQ init failed", it) }
        pushSnapshots()
    }

    private fun registerDevices() {
        val ciq = connectIQ ?: return
        val known = runCatching { ciq.knownDevices.orEmpty() }.getOrElse {
            Log.i(TAG, "No Garmin devices", it)
            return
        }
        known.forEach { device ->
            runCatching {
                ciq.registerForDeviceEvents(device) { d, status ->
                    // When the watch reconnects, give it the current state straight away.
                    if (status == IQDevice.IQDeviceStatus.CONNECTED) lastSnapshot?.let { send(d, it) }
                }
                ciq.registerForAppEvents(device, app) { d, _, messages, status ->
                    if (status == ConnectIQ.IQMessageStatus.SUCCESS) messages.forEach { onMessage(d, it) }
                }
                synchronized(devices) { devices += device }
            }.onFailure { Log.w(TAG, "Couldn't register ${device.friendlyName}", it) }
        }
        lastSnapshot?.let(::broadcast)
    }

    private fun onMessage(device: IQDevice, raw: Any?) {
        val msg = raw as? Map<*, *> ?: return
        // The watch stamps "sent" when it transmits. If its clock still differs from ours by more
        // than delivery lag, shift its times onto our clock (never into the future).
        val receivedAt = Instant.now()
        val sent = (msg["sent"] as? Number)?.toLong()
        val skew = if (sent != null && kotlin.math.abs(receivedAt.epochSecond - sent) > MAX_LAG_SECONDS) receivedAt.epochSecond - sent else 0L
        fun watchTime(key: String): Instant =
            (msg[key] as? Number)?.let { minOf(Instant.ofEpochSecond(it.toLong() + skew), receivedAt) } ?: receivedAt
        appScope.launch {
            when (msg["t"]) {
                "start" -> {
                    val id = msg["id"] as? String ?: return@launch
                    val kind = runCatching { SessionKind.valueOf(msg["kind"] as String) }.getOrNull() ?: return@launch
                    val target = msg["target"] as? String ?: return@launch
                    val at = watchTime("at")
                    controller.startFromWatch(id, kind, target, at)
                }
                "buy" -> {
                    val id = msg["id"] as? String ?: return@launch
                    val target = msg["target"] as? String ?: return@launch
                    val minutes = (msg["minutes"] as? Number)?.toInt() ?: return@launch
                    val at = watchTime("at")
                    controller.buyFromWatch(id, target, minutes, at)
                }
                "stop" -> {
                    val at = watchTime("at")
                    controller.stopFromWatch(at)
                }
                "pause" -> controller.pause(watchTime("at"))
                "resume" -> controller.resume(watchTime("at"))
            }
            // Always answer, so the watch replaces its optimistic state with the real one,
            // including when a reward was refused.
            delay(300)
            snapshotNow()?.let { send(device, it) }
        }
    }

    /** Sends a new snapshot whenever something the watch shows changes (at minute resolution). */
    private fun pushSnapshots() {
        appScope.launch {
            economy.live.filterNotNull()
                .map { snapshot(it) }
                .distinctUntilChanged { a, b -> a.signature() == b.signature() }
                .collect { snap ->
                    lastSnapshot = snap
                    broadcast(snap)
                }
        }
    }

    private fun snapshotNow(): Map<String, Any>? = economy.live.value?.let(::snapshot)?.also { lastSnapshot = it }

    private fun snapshot(live: EconomyRepository.Live): Map<String, Any> {
        val (eco, snap) = live
        val config = eco.config
        val out = mutableMapOf<String, Any>(
            "t" to "snap",
            "pts" to (snap.points / 1000).toInt(),
            "acts" to config.activities.filterNot { it.archived }.map { listOf(it.id, it.name) },
            "rews" to config.rewards.filterNot { it.archived }.map {
                // Seconds of bought (or free) time left, and whole minutes that can be bought now.
                listOf(it.id, it.name, (eco.spendable(it.id, snap) / 1000).toInt(), (eco.buyable(it.id, snap) / 60_000).toInt())
            },
        )
        snap.active?.let { active ->
            val s = active.session
            val name = when (s.kind) {
                SessionKind.ACTIVITY, SessionKind.LOGGED_WORK -> config.activity(s.targetId)?.name
                SessionKind.REWARD, SessionKind.PURCHASE -> config.reward(s.targetId)?.name
                SessionKind.BREAK -> "Break"
                SessionKind.BONUS -> "Test points"
                SessionKind.DAY_OFF -> "Day off"
            } ?: "?"
            out["act"] = buildMap<String, Any> {
                put("kind", s.kind.name)
                put("name", name)
                // The watch counts up from "start", so pauses are shifted out of it; while paused,
                // "paused" holds the frozen running time in seconds.
                put("start", (s.start.toEpochMilli() + s.pausedMillis).div(1000).toInt())
                if (s.paused) put("paused", (active.soFar.durationMillis / 1000).toInt())
                active.mustStopAt?.let { put("stop", it.epochSecond.toInt()) }
            }
        }
        snap.blackout?.let { out["bed"] = it.end.epochSecond.toInt() }
        val u = snap.unlock
        if (!u.unlocked && snap.focus.isEmpty()) {
            out["lock"] = buildList {
                if (!u.workMet) add("${formatMinutes(u.workLeftMillis)} work")
                if (!u.productiveMet) add("${formatMinutes(u.productiveLeftMillis)} productive")
            }.joinToString(" + ")
        }
        return out
    }

    /** What the watch would draw differently: reward time to the minute, everything else exactly. */
    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any>.signature(): List<Any?> = listOf(
        this["pts"],
        this["acts"],
        (this["rews"] as List<List<Any>>).map { listOf(it[0], it[1], (it[2] as Int) / 60, it[3]) },
        (this["act"] as? Map<String, Any>)?.let { listOf(it["kind"], it["name"], it["start"], it["stop"], it["paused"]) },
        this["bed"],
        this["lock"],
    )

    private fun broadcast(snap: Map<String, Any>) {
        val targets = synchronized(devices) { devices.toList() }
        targets.forEach { send(it, snap) }
    }

    private fun send(device: IQDevice, snap: Map<String, Any>) {
        val ciq = connectIQ ?: return
        appScope.launch(Dispatchers.Main) {
            runCatching {
                if (ciq.getDeviceStatus(device) != IQDevice.IQDeviceStatus.CONNECTED) return@runCatching
                // Stamp our clock at send time, so the watch can line its clock up with the phone's.
                ciq.sendMessage(device, app, snap + ("now" to Instant.now().epochSecond.toInt())) { _, _, status ->
                    if (status != ConnectIQ.IQMessageStatus.SUCCESS) Log.d(TAG, "Snapshot not delivered: $status")
                }
            }.onFailure { Log.d(TAG, "Send failed", it) }
        }
    }

    companion object {
        private const val TAG = "GarminBridge"
        /** Watch times within this many seconds of ours count as the same clock. */
        private const val MAX_LAG_SECONDS = 3L
        /** Must match the id in garmin/manifest.xml. */
        const val WATCH_APP_ID = "ddc1af88b617448595d52fc3c9a7a8dc"
    }
}
