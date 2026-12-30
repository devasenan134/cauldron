package io.github.devasenan134.cauldron.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.io.File
import java.io.IOException
import java.time.LocalDate

/**
 * What the screens last loaded: a tab shows it at once and refreshes quietly behind it. Planner
 * edits change the cached plan first (so the screen reacts instantly) and the server's answer
 * replaces it after. A copy is kept on the phone, so the app opens without a connection too.
 */
class Store(private val api: Api, private val outbox: Outbox, dir: File) {
    @Serializable
    private data class Saved(
        val recipes: List<RecipeSummary> = emptyList(), val facets: Facets? = null, val recipe: List<RecipeDetail> = emptyList(),
        val plans: Map<String, Plan> = emptyMap(), val batches: List<PlanEntry>? = null, val prepStock: List<PrepStock>? = null,
    )

    private val file = File(dir, "store.json")
    /** The whole recipe list as last loaded, to search without a connection. */
    private val all = MutableStateFlow<List<RecipeSummary>>(emptyList())
    private val _recipes = MutableStateFlow<Map<String, List<RecipeSummary>>>(emptyMap())
    val recipes: StateFlow<Map<String, List<RecipeSummary>>> = _recipes
    private val _facets = MutableStateFlow<Facets?>(null)
    val facets: StateFlow<Facets?> = _facets
    private val _filterFacets = MutableStateFlow<Map<String, Facets>>(emptyMap())
    /** Facets with counts, by recipesKey() of the filter they count for. */
    val filterFacets: StateFlow<Map<String, Facets>> = _filterFacets
    private val _recipe = MutableStateFlow<Map<Int, RecipeDetail>>(emptyMap())
    val recipe: StateFlow<Map<Int, RecipeDetail>> = _recipe
    private val _plans = MutableStateFlow<Map<String, Plan>>(emptyMap())
    val plans: StateFlow<Map<String, Plan>> = _plans
    private val _batches = MutableStateFlow<List<PlanEntry>?>(null)
    val batches: StateFlow<List<PlanEntry>?> = _batches
    private val _prepStock = MutableStateFlow<List<PrepStock>?>(null)
    val prepStock: StateFlow<List<PrepStock>?> = _prepStock

    fun recipesKey(f: RecipeFilter) = f.toString()

    suspend fun loadRecipes(f: RecipeFilter) {
        val list = try {
            api.recipes(f).also { if (f == RecipeFilter()) all.value = it }
        } catch (e: IOException) {
            // Without a connection: search the list on the phone. Filters need the server.
            if (e is ApiException || e is SignedOutException || f.count > 0 || all.value.isEmpty()) throw e
            search(f.q)
        }
        _recipes.update { it + (recipesKey(f) to list) }
    }

    /** By title, in the list on the phone. */
    fun search(q: String) = all.value.filter { it.title.contains(q.trim(), ignoreCase = true) }

    /** A recipe was created, changed or deleted: every cached list may be stale. */
    fun recipesChanged() { _recipes.update { emptyMap() }; _filterFacets.update { emptyMap() } }

    fun forgetRecipe(id: Int) = _recipe.update { it - id }

    suspend fun loadFacets() { _facets.value = api.facets() }
    suspend fun loadFacets(f: RecipeFilter) {
        val facets = api.facets(f)
        _filterFacets.update { it + (recipesKey(f) to facets) }
    }

    suspend fun loadRecipe(id: Int): RecipeDetail = try {
        outbox.ready() // so it has the heart you gave it offline
        api.recipe(id).also { putRecipe(it) }
    } catch (e: ApiException) {
        if (e.code == 404) forgetRecipe(id) // deleted on another device
        throw e
    }
    fun putRecipe(r: RecipeDetail) = _recipe.update { it - r.id + (r.id to r) } // last seen, last in

    suspend fun loadPlan(week: String) {
        upToDate()
        val plan = api.plan(week)
        _plans.update { it + (week to plan) }
    }

    /** Change a cached plan right away (the screen redraws), before the server has answered. */
    fun editPlan(week: String, change: (Plan) -> Plan) = _plans.update { plans ->
        plans[week]?.let { plans + (week to change(it)) } ?: plans
    }

    /** A plan entry's fields changed: show it everywhere it's cached. */
    fun editEntry(id: Int, change: (PlanEntry) -> PlanEntry) {
        _plans.update { plans ->
            plans.mapValues { (_, p) ->
                Plan(p.days.mapValues { (_, l) -> l.map { if (it.id == id) change(it) else it } }, p.queue.map { if (it.id == id) change(it) else it })
            }
        }
        _batches.update { list -> list?.map { if (it.id == id) change(it) else it } }
    }

    suspend fun loadBatches() { upToDate(); _batches.value = api.batches() }
    suspend fun loadPrepStock() { upToDate(); _prepStock.value = api.prepStock() }

    /** While changes wait to be sent, the server's version lacks them: keep showing ours. */
    private suspend fun upToDate() { if (!outbox.ready()) throw IOException("changes are waiting to be sent") }
    fun editPrepStock(change: (List<PrepStock>) -> List<PrepStock>) = _prepStock.update { it?.let(change) }

    /** The plan changed on the server: every cached week and the fridge may be stale. */
    suspend fun refreshPlans() {
        if (!outbox.ready()) return
        _plans.value.keys.forEach { runCatching { loadPlan(it) } }
        runCatching { loadBatches() }
        runCatching { loadPrepStock() }
    }

    /** The recipes of the coming week, so you can cook from the plan without a connection. */
    suspend fun keepPlanned(today: LocalDate = LocalDate.now()) {
        val days = (0L..6L).map { today.plusDays(it).toString() }.toSet()
        _plans.value.values.flatMap { p -> p.days.filterKeys { it in days }.values.flatten() }.mapNotNull { it.recipeId }.distinct()
            .filter { it !in _recipe.value }.take(20).forEach { runCatching { loadRecipe(it) } }
    }

    // --- changes: kept and sent later without a connection (they return null then), refused with an ApiException

    suspend fun addEntry(body: JsonObject): PlanEntry? {
        val temp = outbox.tempId()
        val entry = sketch(temp, body)
        entry.leftoverOf?.let { batch -> editEntry(batch) { it.copy(portionsLeft = it.portionsLeft?.minus(entry.servings)) } }
        val answer = outbox.submit("POST", "/plan", body, entry.title, temp)
        if (answer == null) place(entry)
        return answer?.let { Api.json.decodeFromString(it) }
    }

    suspend fun updateEntry(id: Int, patch: JsonObject): PlanEntry? =
        outbox.submit("PATCH", "/plan/$id", patch, titleOf(id))?.let { Api.json.decodeFromString(it) }

    suspend fun deleteEntry(id: Int) {
        val title = titleOf(id)
        _batches.update { list -> list?.filter { it.id != id } }
        outbox.submit("DELETE", "/plan/$id", what = title)
    }

    suspend fun setFavorite(recipeId: Int, on: Boolean) {
        outbox.submit(if (on) "PUT" else "DELETE", "/favorites/$recipeId", what = _recipe.value[recipeId]?.title.orEmpty())
    }

    suspend fun setInFolder(folderId: Int, recipeId: Int, on: Boolean) {
        outbox.submit(if (on) "PUT" else "DELETE", "/folders/$folderId/recipes/$recipeId", what = _recipe.value[recipeId]?.title.orEmpty())
    }

    private fun entries() = _plans.value.values.flatMap { it.days.values.flatten() + it.queue } + _batches.value.orEmpty()
    private fun titleOf(id: Int) = entries().firstOrNull { it.id == id }?.title.orEmpty()

    /** What a new entry will look like, from what's on the phone; the server's own replaces it later. */
    private fun sketch(id: Int, body: JsonObject): PlanEntry {
        fun text(key: String) = (body[key] as? JsonPrimitive)?.contentOrNull
        fun number(key: String) = (body[key] as? JsonPrimitive)?.doubleOrNull
        val batch = number("leftover_of")?.toInt()?.let { of -> entries().firstOrNull { it.id == of } }
        val recipeId = number("recipe_id")?.toInt() ?: batch?.recipeId
        val detail = _recipe.value[recipeId]
        val summary = all.value.firstOrNull { it.id == recipeId }
        val prep = batch == null && (detail?.isPrep ?: summary?.isPrep ?: false)
        val servings = if (prep) 0.0 else number("servings") ?: 1.0
        val cook = number("cook_portions")
        val per = if (prep) null else batch?.kcalPerServing ?: detail?.nutrition?.perServing?.kcal ?: summary?.kcalPerServing
        val status = text("status")
        val made = number("made_grams") ?: detail?.yieldGrams
        return PlanEntry(
            id = id, day = text("day"), position = Int.MAX_VALUE, recipeId = recipeId,
            title = batch?.title ?: detail?.title ?: summary?.title ?: text("title") ?: if (status == "out") "Ate out" else "New meal",
            imageUrl = batch?.imageUrl ?: detail?.imageUrl ?: summary?.imageUrl,
            servings = servings, kcalPerServing = per, kcal = per?.times(servings),
            cookPortions = cook, portionsLeft = cook?.minus(servings), leftoverOf = number("leftover_of")?.toInt(),
            isPrep = prep, madeGrams = made.takeIf { prep }, gramsLeft = made.takeIf { prep },
            meal = text("meal") ?: "dinner", status = status, outKcal = number("out_kcal"),
            eatenKcal = if (status == "out") number("out_kcal") else null,
        )
    }

    private fun place(e: PlanEntry) {
        _plans.update { plans ->
            plans.mapValues { (_, p) ->
                if (e.day == null) p.copy(queue = p.queue + e)
                else p.copy(days = p.days.mapValues { (d, l) -> if (d == e.day) l + e else l })
            }
        }
        if (e.isBatch) _batches.update { it.orEmpty() + e }
    }

    // --- the copy on the phone

    /** Moves whenever there's something new to save. */
    val changes: Flow<Unit> = combine(listOf(all, _facets, _recipe, _plans, _batches, _prepStock)) { }

    fun save(today: LocalDate = LocalDate.now()) {
        val since = today.minusDays(14).toString()
        file.writeJson(Saved(all.value, _facets.value, _recipe.value.values.toList().takeLast(150),
            _plans.value.filterKeys { it >= since }, _batches.value, _prepStock.value))
    }

    /** What was on the phone when the app was last open. */
    fun restore() {
        val saved = file.readJson<Saved>() ?: return
        all.value = saved.recipes
        if (saved.recipes.isNotEmpty()) _recipes.value = mapOf(recipesKey(RecipeFilter()) to saved.recipes)
        _facets.value = saved.facets
        _recipe.value = saved.recipe.associateBy { it.id }
        _plans.value = saved.plans
        _batches.value = saved.batches
        _prepStock.value = saved.prepStock
    }

    fun clear() {
        file.delete()
        all.value = emptyList()
        _recipes.value = emptyMap(); _facets.value = null; _filterFacets.value = emptyMap(); _recipe.value = emptyMap()
        _plans.value = emptyMap(); _batches.value = null; _prepStock.value = null
    }
}
