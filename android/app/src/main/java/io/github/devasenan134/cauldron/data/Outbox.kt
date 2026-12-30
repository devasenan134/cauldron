package io.github.devasenan134.cauldron.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Changes to the plan, the fridge and favorites on their way to the server. Each is saved to a file
 * first and then sent, in order, so nothing is lost without a connection or when the app is closed.
 * (The grocery list has its own queue: [GroceryRepo].)
 *
 * Something added offline has a negative id until the server gives it a real one; changes made to it
 * meanwhile are pointed at the real one before they're sent.
 */
class Outbox(private val scope: CoroutineScope, dir: File, private val send: suspend (Op) -> String) {
    @Serializable
    data class Op(
        /** Sent along with an add: a repeat of one that did arrive (its answer got lost) isn't added twice. */ val key: String,
        val method: String, val path: String, val body: JsonObject? = null,
        /** What it's about, for when the server refuses it later. */ val what: String = "",
        val tempId: Int? = null,
        /** How often the server broke on it. */ val tries: Int = 0,
    )

    @Serializable
    private data class State(val ops: List<Op> = emptyList(), val ids: Map<Int, Int> = emptyMap(), val lastTemp: Int = 0)

    private val file = File(dir, "outbox.json")
    // Two locks: saving a change never waits for the network; sending is one at a time.
    private val stateLock = Mutex()
    private val sendLock = Mutex()
    private var state = file.readJson<State>() ?: State()
    /** Whoever made a change and is still waiting to hear how it went. */
    private val callers = ConcurrentHashMap<String, CompletableDeferred<Result<String?>>>()
    @Volatile private var failedAt: Long? = null

    private val _pending = MutableStateFlow(state.ops.size)
    val pending: StateFlow<Int> = _pending
    private val _held = MutableStateFlow(state.ops.isNotEmpty())
    /** There are changes that couldn't be sent: no connection. */
    val held: StateFlow<Boolean> = _held
    private val _refused = MutableSharedFlow<String>(extraBufferCapacity = 16)
    /** Changes the server turned down after whoever made them had moved on. */
    val refused: SharedFlow<String> = _refused

    /** An id for something being added. */
    suspend fun tempId(): Int = stateLock.withLock { state = state.copy(lastTemp = state.lastTemp - 1); state.lastTemp }

    /**
     * Make a change. Returns the server's answer, or null when it's kept to send later.
     * Throws [ApiException] when the server refuses it.
     */
    suspend fun submit(method: String, path: String, body: JsonObject? = null, what: String = "", tempId: Int? = null): String? {
        val key = UUID.randomUUID().toString()
        val answer = CompletableDeferred<Result<String?>>()
        callers[key] = answer
        try {
            stateLock.withLock {
                val whole = if (tempId != null) JsonObject(body.orEmpty() + ("once" to JsonPrimitive(key))) else body
                save(state.copy(ops = state.ops + Op(key, method, path, whole, what, tempId).pointed(state.ids)))
            }
            val since = System.nanoTime()
            scope.launch { try { flush(since) } catch (_: IOException) { /* kept */ } }
            // A connection that hangs shouldn't hold up the screen: it carries on in the background.
            return withTimeoutOrNull(WAIT_MS) { answer.await() }?.getOrThrow()
        } finally { callers.remove(key) }
    }

    /**
     * Send what's waiting. Throws IOException when there's no connection.
     * [since]: an attempt that failed after this moment counts as this one's.
     */
    suspend fun flush(since: Long = System.nanoTime()): Unit = sendLock.withLock {
        failedAt?.let { if (it - since >= 0 && _pending.value > 0) { giveUp(); throw IOException("offline") } }
        try {
            while (true) {
                val op = stateLock.withLock { state.ops.firstOrNull() } ?: break
                sendOne(op)
            }
            failedAt = null
            _held.value = false
        } catch (e: IOException) {
            failedAt = System.nanoTime()
            giveUp()
            throw e
        }
    }

    /** Whether everything is sent, so what the server says is up to date. Tries to send it if not. */
    suspend fun ready(): Boolean {
        if (_pending.value > 0) try { flush(System.nanoTime() - RETRY_NS) } catch (_: IOException) { }
        return _pending.value == 0
    }

    /** Forget everything (on sign-out). */
    suspend fun clear() = stateLock.withLock {
        state = State(); _pending.value = 0; _held.value = false
        file.delete()
        Unit
    }

    private fun giveUp() {
        _held.value = _pending.value > 0
        callers.values.forEach { it.complete(Result.success(null)) }
    }

    private suspend fun sendOne(op: Op) {
        if (op.unresolved()) return done(op, Result.success(null)) // what it changes was never added
        val answer = try {
            Result.success(send(op))
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            when {
                // Busy, restarting, or the tunnel to it is down: the same as no connection.
                e.code in BUSY -> throw e
                // It breaks on this one: a few more tries, so it can't hold up the rest forever.
                e.code >= 500 && op.tries + 1 < MAX_TRIES -> {
                    stateLock.withLock { save(state.copy(ops = state.ops.map { if (it.key == op.key) it.copy(tries = it.tries + 1) else it })) }
                    throw e
                }
                // Gone on the server already, on another device say: nothing left to change.
                e.code == 404 && op.tempId == null -> Result.success(null)
                else -> Result.failure(e)
            }
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        done(op, answer)
    }

    private suspend fun done(op: Op, answer: Result<String?>) {
        stateLock.withLock {
            if (state.ops.none { it.key == op.key }) return@withLock // signed out meanwhile
            val real = op.tempId?.let { answer.getOrNull() }?.let {
                runCatching { Api.json.parseToJsonElement(it).jsonObject["id"]?.jsonPrimitive?.intOrNull }.getOrNull()
            }
            val ids = if (real != null) state.ids + (op.tempId to real) else state.ids
            save(state.copy(ops = state.ops.filter { it.key != op.key }.map { it.pointed(ids) }, ids = ids))
        }
        val caller = callers[op.key]
        if (caller != null) caller.complete(answer)
        else answer.exceptionOrNull()?.let { _refused.tryEmit(listOf(op.what, it.message ?: "The server refused it").filter(String::isNotEmpty).joinToString(": ")) }
    }

    private fun save(new: State) {
        state = new
        _pending.value = new.ops.size
        file.writeJson(new)
    }

    companion object {
        private const val WAIT_MS = 4_000L
        private const val RETRY_NS = 5_000_000_000L
        private const val MAX_TRIES = 5
        private val BUSY = setOf(408, 429, 502, 503, 504) + (520..530)
        private val TEMP = Regex("/(-\\d+)(?=/|$)")
        /** The one field that points at something else you may have added offline. */
        private const val LEFTOVER_OF = "leftover_of"

        private fun Op.leftoverOf() = (body?.get(LEFTOVER_OF) as? JsonPrimitive)?.intOrNull

        private fun Op.unresolved() = TEMP.containsMatchIn(path) || (leftoverOf() ?: 0) < 0

        private fun Op.pointed(ids: Map<Int, Int>): Op {
            val batch = leftoverOf()?.let { ids[it] }
            return copy(path = TEMP.replace(path) { m -> ids[m.groupValues[1].toInt()]?.let { "/$it" } ?: m.value },
                body = if (batch != null) JsonObject(body!! + (LEFTOVER_OF to JsonPrimitive(batch))) else body)
        }
    }
}
