package io.github.devasenan134.cauldron.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

/** The plan and the fridge with no server to reach. */
class OfflineTest {
    @get:Rule val dir = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val api = Api("http://127.0.0.1:9", { "t" }, {})
    private val day = "2026-12-30"
    private val today: LocalDate = LocalDate.parse(day)
    private val week = "2026-12-28"
    private fun outbox() = Outbox(scope, dir.root, api::send)
    private fun plan(o: Outbox) = Store(api, o, dir.root).apply { restore() }

    @After fun stop() = scope.cancel()

    private fun lastTime() {
        File(dir.root, "store.json").writeText("""{"recipes":[{"id":4,"title":"Dal","kcal_per_serving":300.0},{"id":5,"title":"Rice","is_prep":true}],
            "plans":{"$week":{"days":{"$day":[{"id":1,"day":"$day","recipe_id":9,"title":"Curry","servings":1.0,"cook_portions":4.0,"portions_left":3.0,"kcal_per_serving":500.0}]},"queue":[]},
                     "2026-01-05":{"days":{},"queue":[]}},
            "batches":[{"id":1,"day":"$day","recipe_id":9,"title":"Curry","cook_portions":4.0,"portions_left":3.0,"kcal_per_serving":500.0}]}""")
    }

    @Test fun `adds show at once and are still there next time`() = runBlocking {
        lastTime()
        val store = plan(outbox())
        assertNull(store.addEntry(buildJsonObject { put("day", day); put("meal", "lunch"); put("recipe_id", 4); put("servings", 2.0) }))
        assertNull(store.addEntry(buildJsonObject { put("day", day); put("leftover_of", 1); put("servings", 1.0) }))
        assertNull(store.addEntry(buildJsonObject { put("day", JsonNull); put("recipe_id", 5) }))
        store.refreshPlans() // offline: leaves them be
        store.save(today)

        val o = outbox()
        val again = plan(o)
        val entries = again.plans.value.getValue(week).days.getValue(day)
        assertEquals(listOf("Curry", "Dal", "Curry"), entries.map { it.title })
        assertEquals(listOf("lunch", 600.0), entries[1].let { listOf(it.meal, it.kcal) })
        assertEquals(2.0, entries[0].portionsLeft!!, 0.0)
        assertEquals(1, entries[2].leftoverOf)
        assertTrue(again.plans.value.getValue(week).queue.single().isPrep)
        assertEquals(2.0, again.batches.value!!.single().portionsLeft!!, 0.0)
        assertEquals(setOf(week), again.plans.value.keys) // old weeks aren't kept
        assertEquals(3, o.pending.value)
        assertEquals(listOf("Dal"), again.search("da").map { it.title })
        again.loadRecipes(RecipeFilter(q = "ric"))
        assertEquals(listOf("Rice"), again.recipes.value.getValue(again.recipesKey(RecipeFilter(q = "ric"))).map { it.title })
    }

    @Test fun `the fridge list takes changes`() = runBlocking {
        val o = outbox()
        val grocery = GroceryRepo(api, dir.root)
        val kitchen = Kitchen(api, grocery, o, dir.root)
        kitchen.save(InventoryItem(name = "Milk", stockedOn = day))
        kitchen.save(InventoryItem(name = "Eggs", stockedOn = day))
        val milk = kitchen.inventory.value!!.first()
        kitchen.save(milk.copy(quantity = 2.0))
        kitchen.remove(kitchen.inventory.value!!.last().id)
        kitchen.save()
        val again = Kitchen(api, grocery, outbox(), dir.root).apply { restore() }
        assertEquals(listOf("Milk" to 2.0), again.inventory.value!!.map { it.name to it.quantity })
        assertEquals(4, o.pending.value)
    }
}
