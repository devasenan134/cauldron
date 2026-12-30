package io.github.devasenan134.cauldron.data

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File

/** What's in the fridge, and what's worked out from it: what to cook, and what to buy for the plan. */
class Kitchen(private val api: Api, private val grocery: GroceryRepo, private val outbox: Outbox, dir: File) {
    @Serializable
    private data class Saved(val inventory: List<InventoryItem>? = null, val ideas: List<CookIdea> = emptyList(), val alerts: ShoppingAlerts? = null)

    private val file = File(dir, "kitchen.json")
    private val _inventory = MutableStateFlow<List<InventoryItem>?>(null)
    val inventory: StateFlow<List<InventoryItem>?> = _inventory
    private val _ideas = MutableStateFlow<List<CookIdea>>(emptyList())
    val ideas: StateFlow<List<CookIdea>> = _ideas
    private val _alerts = MutableStateFlow<ShoppingAlerts?>(null)
    /** Null until loaded, and on a server from before shopping alerts: what depends on them stays hidden. */
    val alerts: StateFlow<ShoppingAlerts?> = _alerts
    private val _failed = MutableStateFlow(false)
    val failed: StateFlow<Boolean> = _failed

    /** Never throws: what couldn't load stays as it was. */
    suspend fun load() = coroutineScope {
        // While changes wait to be sent, the server's version lacks them: keep showing ours.
        if (!outbox.ready()) return@coroutineScope
        val inventory = async { runCatching { api.inventory() } }
        val ideas = async { runCatching { api.cookIdeas() } }
        val alerts = async { runCatching { api.shoppingAlerts() } }
        inventory.await().onSuccess { _inventory.value = it; _failed.value = false }.onFailure { _failed.value = true }
        ideas.await().onSuccess { _ideas.value = it }
        alerts.await().onSuccess { _alerts.value = it }
        Unit
    }

    /** Kept on the phone and sent later when offline, like [remove]. */
    suspend fun save(item: InventoryItem) {
        val body = JsonObject(Api.json.encodeToJsonElement(InventoryItem.serializer(), item).jsonObject - "id")
        val before = _inventory.value
        try {
            if (item.id == 0) {
                val temp = outbox.tempId()
                if (outbox.submit("POST", "/inventory", body, item.name, temp) == null) _inventory.update { it.orEmpty() + item.copy(id = temp) }
            } else {
                _inventory.update { list -> list?.map { if (it.id == item.id) item else it } }
                outbox.submit("PUT", "/inventory/${item.id}", body, item.name)
            }
        } catch (e: ApiException) { _inventory.value = before; throw e }
        load()
    }

    suspend fun remove(id: Int) {
        val before = _inventory.value
        _inventory.update { list -> list?.filter { it.id != id } }
        try { outbox.submit("DELETE", "/inventory/$id", what = before?.firstOrNull { it.id == id }?.name.orEmpty()) }
        catch (e: ApiException) { _inventory.value = before; throw e }
        load()
    }

    /** To the grocery list; kept on the phone and sent later when offline. */
    suspend fun toGrocery(names: List<String>) { names.forEach { grocery.add(it, "") }; load() }

    /** What an idea lacks: the missing ingredients, and the rest of what there isn't enough of. */
    suspend fun toGrocery(idea: CookIdea) {
        idea.missing.forEach { grocery.add(it, "") }
        idea.short.forEach { grocery.add(it.name, it.buy) }
        load()
    }

    suspend fun addNeeded() { outbox.flush(); _alerts.value = api.addNeeded(); grocery.sync(); load() }

    /** Bought: from the grocery list to the fridge (null: everything ticked off). */
    suspend fun stock(items: List<GroceryItem>?) {
        outbox.flush()
        grocery.sync() // ticks and items made offline must be on the server first
        // An item added a moment ago got its real id in that sync: find it again by name.
        val ids = items?.mapNotNull { i -> grocery.items.value.find { it.id == i.id || (i.id < 0 && it.name == i.name && it.checked) }?.id }
        api.toFridge(ids)
        grocery.sync()
        load()
    }

    /** Moves whenever there's something new to save. */
    val changes: Flow<Unit> = combine(_inventory, _ideas, _alerts) { _, _, _ -> }
    fun save() = file.writeJson(Saved(_inventory.value, _ideas.value, _alerts.value))
    /** What was on the phone when the app was last open. */
    fun restore() { file.readJson<Saved>()?.let { _inventory.value = it.inventory; _ideas.value = it.ideas; _alerts.value = it.alerts } }

    fun clear() { file.delete(); _inventory.value = null; _ideas.value = emptyList(); _alerts.value = null; _failed.value = false }
}
