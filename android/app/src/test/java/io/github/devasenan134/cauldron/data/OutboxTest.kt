package io.github.devasenan134.cauldron.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class OutboxTest {
    @get:Rule val dir = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sent = mutableListOf<String>()
    private val bodies = mutableListOf<JsonObject?>()
    private var answer: suspend (Outbox.Op) -> String = { throw IOException("offline") }
    private fun outbox() = Outbox(scope, dir.root) { op -> val a = answer(op); sent += "${op.method} ${op.path}"; bodies += op.body; a }
    private fun note(text: String = "Soup") = buildJsonObject { put("title", text) }
    private fun online(id: Int = 70) { var next = id; answer = { if (it.method == "POST") """{"id":${next++}}""" else "{}" } }

    @After fun stop() = scope.cancel()

    @Test fun `online it goes straight through`() = runBlocking {
        online()
        val o = outbox()
        assertEquals("""{"id":70}""", o.submit("POST", "/plan", note(), "Soup", o.tempId()))
        assertEquals(0, o.pending.value)
        assertFalse(o.held.value)
        assertEquals("Soup", bodies[0]!!["title"]!!.jsonPrimitive.content)
        assertTrue("once" in bodies[0]!!)
    }

    @Test fun `offline changes survive a restart and go out in order with real ids`() = runBlocking {
        val o = outbox()
        val temp = o.tempId()
        assertNull(o.submit("POST", "/plan", note(), "Soup", temp))
        assertNull(o.submit("PATCH", "/plan/$temp", note("Stew")))
        assertNull(o.submit("POST", "/plan", buildJsonObject { put("leftover_of", temp) }, "Leftovers", o.tempId()))
        assertNull(o.submit("DELETE", "/plan/12"))
        assertTrue(o.held.value)
        assertFalse(o.ready())

        val again = outbox()
        assertEquals(4, again.pending.value)
        assertTrue(again.held.value)
        assertTrue(again.tempId() < temp - 1) // never one that's in use
        online()
        again.flush()
        assertEquals(listOf("POST /plan", "PATCH /plan/70", "POST /plan", "DELETE /plan/12"), sent)
        assertEquals("70", bodies[2]!!["leftover_of"]!!.jsonPrimitive.content)
        assertTrue(again.ready())
        assertFalse(again.held.value)
        // The screen may still show the temporary one.
        again.submit("DELETE", "/plan/$temp")
        assertEquals("DELETE /plan/70", sent.last())
    }

    @Test fun `a lost answer is sent again under the same name`() = runBlocking {
        val names = mutableListOf<String>()
        answer = { names += it.body!!["once"]!!.jsonPrimitive.content; if (names.size == 1) throw IOException("reset") else """{"id":5}""" }
        val o = outbox()
        assertNull(o.submit("POST", "/plan", note(), "Soup", o.tempId()))
        o.flush()
        assertEquals(2, names.size)
        assertEquals(1, names.toSet().size)
    }

    @Test fun `a refusal reaches whoever made the change`() {
        answer = { throw ApiException(400, "no such recipe") }
        val o = outbox()
        val e = assertThrows(ApiException::class.java) { runBlocking { o.submit("POST", "/plan", note(), "Soup", o.tempId()) } }
        assertEquals("no such recipe", e.message)
        assertEquals(0, o.pending.value)
    }

    @Test fun `refused later it's reported, and what hung on it is dropped`() = runBlocking {
        val o = outbox()
        val temp = o.tempId()
        o.submit("POST", "/plan", note(), "Soup", temp)
        o.submit("PATCH", "/plan/$temp", note("Stew"), "Soup")
        o.submit("DELETE", "/favorites/3")
        answer = { if (it.method == "POST") throw ApiException(404, "recipe not found") else "{}" }
        val heard = async(Dispatchers.Default) { o.refused.first() }
        delay(200)
        o.flush()
        assertEquals("Soup: recipe not found", withTimeout(2000) { heard.await() })
        assertEquals(listOf("DELETE /favorites/3"), sent)
        assertEquals(0, o.pending.value)
    }

    @Test fun `gone on the server is fine`() = runBlocking {
        answer = { throw ApiException(404, "plan entry not found") }
        val o = outbox()
        assertNull(o.submit("DELETE", "/plan/12"))
        assertEquals(0, o.pending.value)
    }

    @Test fun `a busy server is waited for, a broken change is given up`() = runBlocking {
        var code = 503
        answer = { if (it.path == "/plan/1") throw ApiException(code, "broken") else "{}" }
        val o = outbox()
        o.submit("PATCH", "/plan/1", note())
        o.submit("PATCH", "/plan/2", note())
        repeat(8) { runCatching { o.flush() } }
        assertEquals(2, o.pending.value)
        code = 500
        repeat(4) { assertThrows(IOException::class.java) { runBlocking { o.flush() } } }
        o.flush()
        assertEquals(listOf("PATCH /plan/2"), sent)
    }

    @Test fun `a hanging connection doesn't hold up the screen`() = runBlocking {
        val release = CompletableDeferred<Unit>()
        answer = { release.await(); "{}" }
        val o = outbox()
        val start = System.nanoTime()
        assertNull(o.submit("PATCH", "/plan/1", note()))
        assertTrue((System.nanoTime() - start) / 1_000_000 in 3500..6000)
        assertEquals(1, o.pending.value)
        release.complete(Unit)
        withTimeout(2000) { o.pending.first { it == 0 } }
        Unit
    }

    @Test fun `signing out forgets, even what's on its way`() = runBlocking {
        val release = CompletableDeferred<Unit>()
        answer = { release.await(); """{"id":9}""" }
        val o = outbox()
        val change = async(Dispatchers.Default) { o.submit("POST", "/plan", note(), "Soup", o.tempId()) }
        o.pending.first { it == 1 }
        o.clear()
        release.complete(Unit)
        change.await()
        assertEquals(0, o.pending.value)
        assertEquals(0, outbox().pending.value)
    }
}
