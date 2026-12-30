package io.github.devasenan134.cauldron.data

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What's in the fridge, and what's worked out from it: what to cook, and what to buy for the plan. */
class Kitchen(private val api: Api, private val grocery: GroceryRepo) {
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
        val inventory = async { runCatching { api.inventory() } }
        val ideas = async { runCatching { api.cookIdeas() } }
        val alerts = async { runCatching { api.shoppingAlerts() } }
        inventory.await().onSuccess { _inventory.value = it; _failed.value = false }.onFailure { _failed.value = true }
        ideas.await().onSuccess { _ideas.value = it }
        alerts.await().onSuccess { _alerts.value = it }
        Unit
    }

    suspend fun save(item: InventoryItem) { api.saveInventory(item); load() }
    suspend fun remove(id: Int) { api.deleteInventory(id); load() }

    /** To the grocery list; kept on the phone and sent later when offline. */
    suspend fun toGrocery(names: List<String>) { names.forEach { grocery.add(it, "") }; load() }

    /** What an idea lacks: the missing ingredients, and the rest of what there isn't enough of. */
    suspend fun toGrocery(idea: CookIdea) {
        idea.missing.forEach { grocery.add(it, "") }
        idea.short.forEach { grocery.add(it.name, it.buy) }
        load()
    }

    suspend fun addNeeded() { _alerts.value = api.addNeeded(); grocery.sync(); load() }

    /** Bought: from the grocery list to the fridge (null: everything ticked off). */
    suspend fun stock(items: List<GroceryItem>?) {
        grocery.sync() // ticks and items made offline must be on the server first
        // An item added a moment ago got its real id in that sync: find it again by name.
        val ids = items?.mapNotNull { i -> grocery.items.value.find { it.id == i.id || (i.id < 0 && it.name == i.name && it.checked) }?.id }
        api.toFridge(ids)
        grocery.sync()
        load()
    }

    fun clear() { _inventory.value = null; _ideas.value = emptyList(); _alerts.value = null; _failed.value = false }
}
