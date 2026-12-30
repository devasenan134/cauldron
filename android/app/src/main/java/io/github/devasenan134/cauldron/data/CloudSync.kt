package io.github.devasenan134.cauldron.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

/** The version of each area of your data; one moves when that area changes, on any device. */
@Serializable data class SyncAreas(val areas: Map<String, String> = emptyMap())

/**
 * Keeps the app up to date with changes made on your other devices, and by your household: asks the
 * server every few seconds (while the app is on screen) what changed, and reloads only that.
 */
class CloudSync(private val api: Api, private val store: Store, private val grocery: GroceryRepo, private val session: Session, private val outbox: Outbox) {
    private val _areas = MutableStateFlow<Map<String, String>>(emptyMap())
    /** For screens that load their own data: reload when your area's version moves. */
    val areas: StateFlow<Map<String, String>> = _areas
    private val _checkedAt = MutableStateFlow<Long?>(null)
    /** When the server last answered (epoch ms). */
    val checkedAt: StateFlow<Long?> = _checkedAt
    private val _failed = MutableStateFlow(false)
    val failed: StateFlow<Boolean> = _failed
    private val lock = Mutex()

    /** Ask once and reload what moved. True if anything did. Never throws for a lost connection. */
    suspend fun check(): Boolean = lock.withLock {
        try {
            // Made offline: send as soon as there's a connection.
            if (outbox.pending.value > 0) outbox.flush()
            if (grocery.pending.value > 0) grocery.sync()
            val now = api.sync().areas
            val before = _areas.value
            // Opened without a connection: everything on screen is from last time.
            val changed = if (before.isEmpty()) (if (_failed.value) now.keys else emptySet()) else now.keys.filterTo(mutableSetOf()) { now[it] != before[it] }
            if ("account" in changed) session.updateMe(api.me())
            if ("grocery" in changed) grocery.sync()
            if ("recipes" in changed || "foods" in changed) store.recipesChanged()
            if ("plan" in changed || "recipes" in changed || "foods" in changed) store.refreshPlans()
            // Only once it's all in: if the connection drops halfway, the next check does it again.
            _areas.value = now
            _checkedAt.value = System.currentTimeMillis()
            _failed.value = false
            store.keepPlanned()
            changed.isNotEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            // An older self-hosted server has no sync: the app works as it did before.
            _failed.value = e.code != 404
            false
        } catch (_: Exception) {
            _failed.value = true
            false
        }
    }

    fun clear() { _areas.value = emptyMap(); _checkedAt.value = null; _failed.value = false }

    companion object { const val EVERY_MS = 10_000L }
}
