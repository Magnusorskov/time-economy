package app.timeeconomy.data

import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Records what happens, for stats later. Sessions (earning, spending, buying) are already kept
 * and synced, so points over time can be rebuilt from them; this log adds what only the device
 * sees. Events are pushed to the server's `events` table by [app.timeeconomy.data.sync.SyncManager].
 */
@Singleton
class EventLog @Inject constructor(
    private val dao: EventDao,
    private val clock: Clock,
    private val appScope: CoroutineScope,
) {
    object Type {
        /** A reward app or blocked site was covered by the lock screen. detail: kind, package, host. */
        const val BLOCKED = "BLOCKED"
        /** A settings screen that could switch the blocker off was covered (strict mode). */
        const val TAMPER_BLOCKED = "TAMPER_BLOCKED"
        /** A button on the lock screen was used. detail: action, minutes. */
        const val LOCK_ACTION = "LOCK_ACTION"
        /** Time spent with an app in front. subject: package; detail: seconds, host (browsers). */
        const val APP_USAGE = "APP_USAGE"
        /** Emergency unlock and strict mode. detail: action. */
        const val PROTECTION = "PROTECTION"
        /** Unlock rules saved. detail: the rules. */
        const val RULES_CHANGED = "RULES_CHANGED"
    }

    fun log(type: String, subject: String? = null, detail: Map<String, Any?> = emptyMap(), atMillis: Long = clock.now().toEpochMilli()) {
        val json = JSONObject()
        detail.forEach { (k, v) -> if (v != null) json.put(k, v) }
        val event = EventEntity(UUID.randomUUID().toString(), atMillis, type, subject, json.toString())
        appScope.launch { dao.insert(event) }
    }
}
