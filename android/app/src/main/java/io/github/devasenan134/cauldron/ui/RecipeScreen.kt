package io.github.devasenan134.cauldron.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.border
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.devasenan134.cauldron.data.Food
import io.github.devasenan134.cauldron.data.Ingredient
import io.github.devasenan134.cauldron.data.MEALS
import io.github.devasenan134.cauldron.data.MEAL_LABEL
import io.github.devasenan134.cauldron.data.ImageCredit
import io.github.devasenan134.cauldron.data.RecipeDetail
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.roundToInt

private val SOURCE_NOTE = mapOf(
    "given" to "Weight from the recipe",
    "parts" to "Weight worked out from parts",
    "portion" to "Weight from a USDA portion",
    "estimate" to "Estimated",
    "manual" to "Set by hand",
)

private val HERO = 380.dp

@Composable
fun RecipeScreen(id: Int, back: () -> Unit, openPlan: () -> Unit, edit: () -> Unit, openRecipe: (Int) -> Unit = {}, editNew: (Int) -> Unit = {},
                 openFood: (Int) -> Unit = {}) {
    val app = app()
    val store = app.store
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val recipe = store.recipe.collectAsState().value[id]
    val synced = app.sync.areas.collectAsState().value.let { a -> listOf(a["recipes"], a["foods"], a["catalog"]) }
    val (load, retry) = cached(recipe, id, synced) { store.loadRecipe(id) }
    var editing by remember { mutableStateOf<Ingredient?>(null) }
    var pickingFood by remember { mutableStateOf<Ingredient?>(null) }
    var adding by remember { mutableStateOf(false) }
    var cooking by remember { mutableStateOf(false) }
    var foldering by remember { mutableStateOf(false) }
    fun toggleFavorite(r: RecipeDetail) {
        store.putRecipe(r.copy(favorite = !r.favorite)) // at once
        scope.launch { runCatching { app.store.setFavorite(r.id, !r.favorite) }.onFailure { store.putRecipe(r); snackbar.showSnackbar(it.friendly()) } }
    }
    var sharing by remember { mutableStateOf(false) }
    fun toggleShared(r: RecipeDetail) {
        sharing = true
        scope.launch {
            runCatching { app.api.setHouseholdRecipe(r.id, !r.householdShared); store.loadRecipe(r.id) }
                .onFailure { snackbar.showSnackbar(it.friendly()) }
            sharing = false
        }
    }
    fun makeVersion(r: RecipeDetail) {
        // The editor opens on a copy; the copy is only made when you save it.
        editNew(r.id)
    }
    var photo by remember { mutableStateOf<String?>(null) } // what it's doing while it finds a photo of the food
    fun foodPhoto(r: RecipeDetail) {
        photo = "Starting"
        scope.launch {
            try {
                var job = app.api.startFoodPhoto(r.id)
                var fails = 0
                while (job.status != "done" && job.status != "failed") {
                    photo = job.message.ifBlank { "Starting" }
                    delay(1500)
                    // A dropped connection or two is no reason to give up.
                    try { job = app.api.importJob(job.id); fails = 0 } catch (e: java.io.IOException) { if (++fails >= 4) throw e }
                }
                if (job.status == "failed") snackbar.showSnackbar(job.message) else { store.loadRecipe(r.id); store.recipesChanged(); store.refreshPlans() }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { snackbar.showSnackbar(e.friendly()) } finally { photo = null }
        }
    }
    val list = rememberLazyListState()

    fun patch(ing: Ingredient, body: JsonObject) = scope.launch {
        try { store.putRecipe(app.api.patchIngredient(ing.id, body)); store.recipesChanged() } catch (e: Exception) { snackbar.showSnackbar(e.friendly()) }
    }
    fun setPrep(r: RecipeDetail, body: JsonObject) = scope.launch {
        try { store.putRecipe(app.api.setPrep(r.id, body)); store.recipesChanged(); store.refreshPlans() } catch (e: Exception) { snackbar.showSnackbar(e.friendly()) }
    }
    var weighing by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        Loaded(load, retry, loading = { RecipeSkeleton() }) { r ->
            val groups = r.ingredients.groupBy { it.group.orEmpty() }
            LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
                item {
                    // No photo (a recipe of your own, say): a short tinted header instead of a big blank.
                    if (r.imageUrl == null) Box(Modifier.fillMaxWidth().height(200.dp).background(C.goSoft), contentAlignment = Alignment.Center) {
                        Text("🍳", fontSize = 64.sp)
                    } else Box(Modifier.fillMaxWidth().height(HERO).clip(RoundedCornerShape(0.dp))) {
                        AsyncImage(
                            thumb(r.imageUrl, 1000, 1000), null, contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().graphicsLayer {
                                // Parallax: the photo scrolls at half speed.
                                if (list.firstVisibleItemIndex == 0) translationY = list.firstVisibleItemScrollOffset * 0.5f
                            },
                        )
                        Box(Modifier.fillMaxWidth().height(120.dp).background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent))))
                    }
                }
                item {
                    Column(
                        Modifier.offset(y = (-32).dp).clip(RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)).background(C.bg).padding(horizontal = 20.dp, vertical = 24.dp),
                    ) {
                        if (r.imageUrl != null) r.imageCredit?.let { PhotoCredit(it) }
                        if (r.videoCover) OutlinedButton(enabled = photo == null, onClick = { foodPhoto(r) }, modifier = Modifier.padding(bottom = 10.dp)) {
                            Text(photo?.let { "$it…" } ?: "📷  Use a photo of the food", color = if (photo == null) C.ink else C.muted)
                        }
                        Text(r.title, style = MaterialTheme.typography.headlineMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 12.dp)) {
                            if (r.isPrep) Pill("🫙 Prepped ingredient", color = C.onGo, background = C.go)
                            r.totalMinutes?.let { Meta(Icons.Default.Schedule, "$it min") }
                            (r.yieldText ?: r.servings?.let { plural(it, "serving") })?.let { Meta(Icons.Default.Restaurant, it) }
                            r.cuisine?.let { Pill(it, background = C.surface) }
                            r.category?.let { Pill(it, background = C.surface) }
                        }
                        if (r.description.isNotBlank()) Text(r.description, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 14.dp))
                        if (r.notes.isNotBlank()) Text("📝  ${r.notes}", style = MaterialTheme.typography.bodyMedium, color = C.muted,
                            modifier = Modifier.padding(top = 10.dp).fillMaxWidth().background(C.surfaceAlt, RoundedCornerShape(14.dp)).padding(12.dp))
                        Links(r)
                        if (r.steps.isNotEmpty()) OutlinedButton(onClick = { cooking = true }, modifier = Modifier.padding(top = 12.dp)) {
                            Text("Cooking mode")
                        }
                        // Variations: where this came from, your versions of it, and a button to make one.
                        r.parentTitle?.let { t ->
                            Text("↳ Your version of $t", color = C.purpleFg, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(top = 12.dp).clip(RoundedCornerShape(50)).background(C.purpleBg)
                                    .pressable({ r.parentId?.let(openRecipe) }, 0.97f).padding(horizontal = 12.dp, vertical = 6.dp))
                        }
                        if (r.variations.isNotEmpty()) FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            r.variations.forEach { v -> Chip("✎ ${v.title}", false) { openRecipe(v.id) } }
                        }
                        OutlinedButton(onClick = { makeVersion(r) }, modifier = Modifier.padding(top = 12.dp)) {
                            Icon(Icons.Outlined.ContentCopy, null, tint = C.ink, modifier = Modifier.size(18.dp))
                            Text("  Make my version", color = C.ink, fontWeight = FontWeight.SemiBold)
                        }
                        r.sharedBy?.let { Text("🏠 Shared by $it", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp)) }
                        if (r.canShare) OutlinedButton(onClick = { toggleShared(r) }, enabled = !sharing, modifier = Modifier.padding(top = 4.dp)) {
                            Text(if (r.householdShared) "🏠 Stop sharing" else "🏠 Share with household", color = C.ink, fontWeight = FontWeight.SemiBold)
                        }
                        NutritionCard(r)
                        PrepCard(r, onToggle = { setPrep(r, buildJsonObject { put("is_prep", !r.isPrep) }) }, onWeigh = { weighing = true }, openRecipe = openRecipe)
                    }
                }
                item {
                    Column(Modifier.offset(y = (-32).dp).padding(horizontal = 20.dp)) {
                        SectionLabel("Ingredients") { Text("${r.ingredients.size}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(end = 12.dp)) }
                        if (r.canEdit) Text("Tap a weight to correct it, or ⇄ to change what it's counted as (a food, or one of your preps). Tap a food to see or edit its macros.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
                        groups.forEach { (group, ings) ->
                            if (group.isNotEmpty()) Text(group.uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                                color = C.goText, letterSpacing = 1.sp, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp, start = 4.dp))
                            Surface(color = C.surface, shape = RoundedCornerShape(20.dp)) {
                                Column {
                                    ings.forEachIndexed { i, ing ->
                                        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(horizontal = 14.dp))
                                        IngredientRow(ing, r.canEdit, onGrams = { editing = ing }, onFood = { pickingFood = ing },
                                            openFood = openFood, openPrep = openRecipe)
                                    }
                                }
                            }
                        }
                        SectionLabel("Steps")
                    }
                }
                itemsIndexed(r.steps, key = { _, s -> s.id }) { i, s ->
                    Row(Modifier.offset(y = (-32).dp).padding(horizontal = 20.dp, vertical = 6.dp)) {
                        Box(Modifier.size(34.dp).clip(CircleShape).background(C.ink), contentAlignment = Alignment.Center) {
                            Text("${i + 1}", color = C.bg, fontFamily = Display, fontWeight = FontWeight.Bold)
                        }
                        Surface(color = C.surface, shape = RoundedCornerShape(20.dp), modifier = Modifier.padding(start = 12.dp).fillMaxWidth()) {
                            Column(Modifier.padding(16.dp)) {
                                if (s.title.isNotBlank()) Text(s.title, style = MaterialTheme.typography.titleMedium)
                                Text(s.text, style = MaterialTheme.typography.bodyMedium, lineHeight = 22.sp, modifier = Modifier.padding(top = if (s.title.isNotBlank()) 6.dp else 0.dp))
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(120.dp)) }
            }
            if (cooking) CookingMode(r.title, r.steps) { cooking = false }
            // Sticky "Add to plan"
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, C.bg, C.bg)))
                .windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 20.dp, vertical = 14.dp)) {
                Button(
                    onClick = { adding = true }, colors = ButtonDefaults.buttonColors(containerColor = C.go, contentColor = C.onGo),
                    modifier = Modifier.fillMaxWidth().height(58.dp).shadow(12.dp, RoundedCornerShape(50), spotColor = C.ink),
                ) { Text(if (r.isPrep) "Make it" else "Add to plan", fontSize = 17.sp, fontWeight = FontWeight.Bold) }
            }
            if (adding && r.isPrep) MakePrepSheet(r, onDismiss = { adding = false }) { msg, ok ->
                adding = false
                scope.launch { snackbar.showSnackbar(msg) }
            } else if (adding) AddToPlanSheet(r, onDismiss = { adding = false }) { msg, ok ->
                adding = false
                scope.launch {
                    val res = snackbar.showSnackbar(msg, actionLabel = if (ok) "Open plan" else null)
                    if (res == SnackbarResult.ActionPerformed) openPlan()
                }
            }
        }
        // Over the photo: just a round back button. Scrolled past it: a solid bar with the title.
        val solid by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 600 } }
        val barAlpha by animateFloatAsState(if (solid) 1f else 0f, label = "bar")
        Row(
            Modifier.fillMaxWidth().background(C.bg.copy(alpha = barAlpha)).statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FloatingCircle(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = C.ink) }
            Text(recipe?.title.orEmpty(), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 12.dp).graphicsLayer { alpha = barAlpha })
            // Your own recipes can be rewritten.
            recipe?.let { r ->
                FloatingCircle({ toggleFavorite(r) }) {
                    Icon(if (r.favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, if (r.favorite) "Unfavorite" else "Favorite",
                        tint = if (r.favorite) C.pinkFg else C.ink)
                }
                Spacer(Modifier.width(8.dp))
                FloatingCircle({ foldering = true }) {
                    Icon(if (r.folderIds.isNotEmpty()) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder, "Save to a folder", tint = C.ink)
                }
                // Your own recipes can be rewritten.
                // Your recipes; the owner also rewrites the libraries' (only the owner can edit those).
                if (r.canEdit) { Spacer(Modifier.width(8.dp)); FloatingCircle(edit) { Icon(Icons.Default.Edit, "Edit recipe", tint = C.ink) } }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 80.dp))
    }

    editing?.let { ing ->
        GramsDialog(ing, onDismiss = { editing = null }) { grams ->
            editing = null
            patch(ing, buildJsonObject { put("grams", grams?.let { JsonPrimitive(it) } ?: JsonNull) })
        }
    }
    pickingFood?.let { ing ->
        FoodSheet(ing.name, onDismiss = { pickingFood = null }, recipeId = id, isPrep = ing.prepId != null,
            onPickPrep = { prepId -> pickingFood = null; patch(ing, buildJsonObject { put("prep_id", prepId?.let { JsonPrimitive(it) } ?: JsonNull) }) }) { food ->
            pickingFood = null
            patch(ing, buildJsonObject { put("food_id", food.id) })
        }
    }
    if (weighing) recipe?.let { r ->
        WeightDialog("Weighs when done", "Left empty, it's what the ingredients weigh (${r.nutrition.grams.roundToInt()} g). Rice and pasta gain water, sauces lose it: weigh it once for better numbers.",
            r.yieldGrams, onDismiss = { weighing = false }) { g ->
            weighing = false
            setPrep(r, buildJsonObject { put("yield_grams", g?.let { JsonPrimitive(it) } ?: JsonNull) })
        }
    }
    if (foldering) recipe?.let { r -> FolderSheet(r, onDismiss = { foldering = false }) { store.putRecipe(it) } }
}

/** Save a recipe to your folders (tick them), or make a new folder for it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FolderSheet(r: RecipeDetail, onDismiss: () -> Unit, changed: (RecipeDetail) -> Unit) {
    val app = app()
    val scope = rememberCoroutineScope()
    var folders by remember { mutableStateOf<List<io.github.devasenan134.cauldron.data.FolderSummary>?>(null) }
    var inIds by remember { mutableStateOf(r.folderIds.toSet()) }
    var creating by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { folders = runCatching { app.api.catalog().folders }.getOrDefault(emptyList()) }
    fun set(folderId: Int, on: Boolean) {
        inIds = if (on) inIds + folderId else inIds - folderId
        changed(r.copy(folderIds = inIds.toList()))
        scope.launch { runCatching { app.store.setInFolder(folderId, r.id, on) } }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = C.bg) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            Text("Save to a folder", style = MaterialTheme.typography.headlineSmall)
            Text(r.title, color = C.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            folders?.forEach { f ->
                val on = f.id in inIds
                Row(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(16.dp)).background(C.surface).pressable({ set(f.id, !on) }, 0.98f).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("📁  ${f.name}", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Box(Modifier.size(24.dp).clip(CircleShape).background(if (on) C.ink else Color.Transparent).border(1.5.dp, if (on) C.ink else C.faint, CircleShape),
                        contentAlignment = Alignment.Center) { if (on) Icon(Icons.Default.Check, null, tint = C.bg, modifier = Modifier.size(16.dp)) }
                }
            }
            TextButton(onClick = { creating = true }, modifier = Modifier.padding(top = 8.dp)) {
                Icon(Icons.Default.Add, null, tint = C.ink); Text(" New folder", color = C.ink, fontWeight = FontWeight.SemiBold)
            }
        }
    }
    if (creating) NameDialog("New folder", "e.g. Weeknight", "", onDismiss = { creating = false }) { name ->
        creating = false
        scope.launch {
            runCatching { app.api.createFolder(name) }.onSuccess { f -> folders = folders.orEmpty() + f; set(f.id, true) }
        }
    }
}

@Composable
private fun Meta(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(Modifier.background(C.surface, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = C.goText, modifier = Modifier.size(15.dp))
        Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 5.dp))
    }
}

/** "Photo: Jane Doe, CC BY-SA 4.0", small under the photo; tapping it opens the photo's page. */
@Composable
private fun PhotoCredit(credit: ImageCredit) {
    val context = LocalContext.current
    val url = credit.sourceUrl ?: credit.licenseUrl
    Text("Photo: ${credit.author}, ${credit.license}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(bottom = 10.dp).then(if (url != null) Modifier.clickable { openUrl(context, url) } else Modifier))
}

@Composable
private fun Links(r: RecipeDetail) {
    val context = LocalContext.current
    Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        r.videoUrl?.let { url ->
            Row(Modifier.clip(RoundedCornerShape(50)).background(C.goSoft).pressable({ openUrl(context, url) }).padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.PlayArrow, null, tint = C.goText, modifier = Modifier.size(20.dp))
                Text("Watch video", color = C.goText, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))
            }
        }
        r.sourceUrl?.let { url ->
            Text("Original" + (r.author?.let { " by $it" } ?: ""), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 12.dp).clickable { openUrl(context, url) })
        }
    }
}

@Composable
private fun NutritionCard(r: RecipeDetail) {
    val n = r.nutrition
    // A prep is used by weight, so it's shown per 100 g.
    val per100 = n.per100g.takeIf { r.isPrep }
    val m = per100 ?: n.perServing ?: n.total
    Surface(color = C.surface, shape = RoundedCornerShape(24.dp), border = BorderStroke(1.dp, C.line), modifier = Modifier.fillMaxWidth().padding(top = 20.dp)) {
        Column(Modifier.padding(20.dp)) {
            Text((if (per100 != null) "Per 100 g · makes about ${(n.yieldGrams ?: 0.0).roundToInt()} g"
                else if (n.perServing != null) "Per serving · recipe makes ${num(r.servings ?: 1.0)}" else "Whole recipe").uppercase(),
                color = C.muted, style = MaterialTheme.typography.labelMedium, letterSpacing = 0.6.sp)
            Row(verticalAlignment = Alignment.Bottom) {
                Text("${m.kcal.roundToInt()}", color = C.ink, style = MaterialTheme.typography.displaySmall)
                Text(" kcal", color = C.muted, modifier = Modifier.padding(bottom = 8.dp))
            }
            // Where the calories come from: protein and carbs 4 kcal/g, fat 9.
            val p = m.protein * 4; val c = m.carbs * 4; val f = m.fat * 9
            val total = (p + c + f).takeIf { it > 0 } ?: 1.0
            if (p + c + f == 0.0) {
                Text(if (r.ingredients.isEmpty()) "Add ingredients to see calories." else "No ingredient has a weight yet: tap one to add it.",
                    color = C.muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
            } else Row(Modifier.padding(top = 12.dp).fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50))) {
                Box(Modifier.weight((p / total).toFloat().coerceAtLeast(0.01f)).fillMaxHeight().background(ProteinColor))
                Box(Modifier.weight((c / total).toFloat().coerceAtLeast(0.01f)).fillMaxHeight().background(CarbsColor))
                Box(Modifier.weight((f / total).toFloat().coerceAtLeast(0.01f)).fillMaxHeight().background(FatColor))
            }
            if (p + c + f > 0) Row(Modifier.padding(top = 14.dp)) {
                Macro("Protein", m.protein, ProteinColor, Modifier.weight(1f))
                Macro("Carbs", m.carbs, CarbsColor, Modifier.weight(1f))
                Macro("Fat", m.fat, FatColor, Modifier.weight(1f))
            }
            val small = MaterialTheme.typography.bodySmall
            if (n.perServing != null || per100 != null) Text("Whole recipe: ${kcal(n.total.kcal)}" + (if (per100 != null && n.perServing != null) " · ${kcal(n.perServing.kcal)} per serving" else ""), style = small, color = C.muted, modifier = Modifier.padding(top = 14.dp))
            if (n.leftOut.isNotEmpty()) Text("Not counted (no amount): ${n.leftOut.joinToString()}", style = small, color = C.pinkFg, modifier = Modifier.padding(top = 4.dp))
            if (n.estimated.isNotEmpty()) Text("Estimated: ${n.estimated.joinToString()}", style = small, color = C.faint, modifier = Modifier.padding(top = 4.dp))
            // What the video's creator says, next to our own count.
            r.sourceNutrition?.takeIf { it.from == "creator" }?.let { c ->
                val parts = listOfNotNull(c.calories?.let { "${it.roundToInt()} kcal" }, c.protein?.let { "${it.roundToInt()} g protein" },
                    c.carbohydrates?.let { "${it.roundToInt()} g carbs" }, c.fat?.let { "${it.roundToInt()} g fat" })
                Text("The creator says: ${parts.joinToString(" · ")} ${if (c.per == "recipe") "for the whole recipe" else "per serving"}",
                    style = small, color = C.goText, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 10.dp).fillMaxWidth().background(C.goSoft, RoundedCornerShape(12.dp)).padding(10.dp))
            }
        }
    }
}

@Composable
private fun Macro(label: String, grams: Double, color: Color, modifier: Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Column(Modifier.padding(start = 8.dp)) {
            Text("${grams.roundToInt()} g", color = C.ink, fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text(label, color = C.muted, fontSize = 12.sp)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddToPlanSheet(r: RecipeDetail, onDismiss: () -> Unit, done: (String, Boolean) -> Unit) {
    val app = app()
    val scope = rememberCoroutineScope()
    val tick = rememberTick()
    var day by remember { mutableStateOf<String?>(today()) }
    var meal by remember { mutableStateOf(mealNow()) }
    var cook by remember(r.id) { mutableStateOf(r.servings ?: 1.0) }
    var eat by remember { mutableStateOf(1.0) }
    var busy by remember { mutableStateOf(false) }
    val extra = cook - eat

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = C.bg) {
        Column(Modifier.padding(bottom = 24.dp)) {
            Text("Add to plan", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 20.dp))
            Text(r.title, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 20.dp))
            Text("When", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 8.dp))
            DayChips(day, { tick(); day = it }, wrap = true, days = 10)
            if (day != null) Row(Modifier.padding(start = 20.dp, top = 12.dp)) {
                Segmented(MEALS.map { it to MEAL_LABEL.getValue(it) }, meal) { tick(); meal = it }
            }
            Row(Modifier.padding(horizontal = 20.dp, vertical = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StepperCard("Cook", "portions", cook, { cook = it; if (eat > it) eat = it }, Modifier.weight(1f))
                StepperCard("Eat now", "portions", eat, { eat = it; if (cook < it) cook = it }, Modifier.weight(1f), step = 0.5, min = 0.5)
            }
            Surface(color = if (extra > 0) C.purpleBg else C.surface, shape = RoundedCornerShape(16.dp), modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth()) {
                Text(
                    if (extra > 0) "🥡  Batch cook: ${plural(extra, "portion")} go${if (extra == 1.0) "es" else ""} in the fridge for later."
                    else "Cook more than you eat to batch cook, and the rest goes in the fridge.",
                    color = if (extra > 0) C.purpleFg else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (extra > 0) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.padding(14.dp),
                )
            }
            Button(
                enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = C.ink),
                modifier = Modifier.padding(20.dp).fillMaxWidth().height(56.dp),
                onClick = {
                    busy = true
                    scope.launch {
                        try {
                            app.store.addEntry(buildJsonObject {
                                put("day", day?.let { JsonPrimitive(it) } ?: JsonNull)
                                put("recipe_id", r.id)
                                put("meal", meal)
                                put("servings", eat)
                                // Cooking more than you eat makes a batch; the rest goes in the fridge.
                                put("cook_portions", if (extra > 0) JsonPrimitive(cook) else JsonNull)
                            })
                            app.store.refreshPlans()
                            done("Added to ${if (day == null) "the queue" else dayChipLabel(day).lowercase()}", true)
                        } catch (e: Exception) {
                            done(e.friendly(), false)
                        } finally { busy = false }
                    }
                },
            ) { Text(if (day == null) "Add to queue" else "Add to ${dayChipLabel(day)}", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
fun StepperCard(label: String, unit: String, value: Double, onChange: (Double) -> Unit, modifier: Modifier, step: Double = 1.0, min: Double = step) {
    Surface(color = C.surface, shape = RoundedCornerShape(20.dp), modifier = modifier) {
        Column(Modifier.padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Stepper(value, onChange, step = step, min = min, big = true, label = label.lowercase())
            Text(unit, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun IngredientRow(ing: Ingredient, editable: Boolean, onGrams: () -> Unit, onFood: () -> Unit, openFood: (Int) -> Unit, openPrep: (Int) -> Unit) {
    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(buildString { append(ing.name); if (ing.note.isNotBlank()) append(", ${ing.note}") }, fontWeight = FontWeight.SemiBold)
            if (ing.label.isNotBlank()) Text(ing.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                val small = MaterialTheme.typography.labelSmall
                when {
                    ing.prepId != null -> Text("🫙 ${ing.prepTitle}", style = small, color = C.goText, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f, fill = false).clickable { openPrep(ing.prepId) })
                    ing.foodId != null -> Text(ing.foodName.orEmpty() + if (ing.foodEdited) " · yours" else "", style = small,
                        color = if (ing.foodEdited) C.goText else C.muted.copy(alpha = 0.7f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false).clickable { openFood(ing.foodId) })
                    else -> Text("no food linked", style = small, color = C.purpleFg)
                }
                if (editable) Text("⇄", color = C.muted, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(CircleShape).clickable(onClick = onFood).padding(horizontal = 8.dp, vertical = 2.dp))
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                ing.grams?.let { "${it.roundToInt()} g" } ?: if (editable) "+ g" else "—",
                color = when { ing.grams == null -> C.purpleFg; ing.gramsSource == "estimate" -> C.muted; else -> C.ink },
                fontWeight = FontWeight.SemiBold,
                fontStyle = if (ing.gramsSource == "estimate") FontStyle.Italic else FontStyle.Normal,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (editable) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                    .then(if (editable) Modifier.clickable(onClick = onGrams) else Modifier).padding(horizontal = 8.dp, vertical = 3.dp),
            )
            Text(ing.nutrition?.kcal?.roundToInt()?.let { "$it kcal" } ?: "", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
private fun RecipeSkeleton() = Column {
    Shimmer(Modifier.fillMaxWidth().height(HERO), RoundedCornerShape(0.dp))
    Column(Modifier.padding(20.dp)) {
        Shimmer(Modifier.fillMaxWidth(0.85f).height(30.dp), RoundedCornerShape(8.dp))
        Shimmer(Modifier.padding(top = 12.dp).fillMaxWidth(0.5f).height(20.dp), RoundedCornerShape(8.dp))
        Shimmer(Modifier.padding(top = 24.dp).fillMaxWidth().height(160.dp), RoundedCornerShape(24.dp))
    }
}

@Composable
private fun GramsDialog(ing: Ingredient, onDismiss: () -> Unit, onSave: (Double?) -> Unit) {
    var text by remember { mutableStateOf(ing.grams?.let { num(Math.round(it * 10) / 10.0) } ?: "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(ing.name) },
        text = {
            Column {
                ing.gramsSource?.let { Text(SOURCE_NOTE[it] ?: it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (ing.label.isNotBlank()) Text("Recipe says: ${ing.label}", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, label = { Text("Grams (empty = don't count)") }, singleLine = true, suffix = { Text("g") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val v = text.trim().replace(',', '.')
                if (v.isEmpty()) onSave(null) else v.toDoubleOrNull()?.let(onSave)
            }) { Text("Save", color = C.goText) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Pick what an ingredient is counted as: a food, or (with [onPickPrep]) one of your prepped ingredients. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FoodSheet(initial: String, onDismiss: () -> Unit, recipeId: Int? = null, isPrep: Boolean = false,
              onPickPrep: ((Int?) -> Unit)? = null, onPick: (Food) -> Unit) {
    val app = app()
    var q by remember { mutableStateOf(initial) }
    var foods by remember { mutableStateOf<List<Food>?>(null) }
    var tab by remember { mutableStateOf(if (isPrep) "preps" else "foods") }
    var preps by remember { mutableStateOf<List<io.github.devasenan134.cauldron.data.RecipeSummary>?>(null) }
    LaunchedEffect(q) {
        delay(250)
        foods = if (q.isBlank()) emptyList() else runCatching { app.api.foods(q) }.getOrNull()
    }
    LaunchedEffect(tab) { if (tab == "preps" && preps == null) preps = runCatching { app.api.preps() }.getOrDefault(emptyList()).filter { it.id != recipeId } }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = C.bg) {
        Text("What is it counted as?", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp))
        if (onPickPrep != null) Row(Modifier.padding(start = 20.dp, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Foods", tab == "foods") { tab = "foods" }
            Chip("🫙 Prepped", tab == "preps") { tab = "preps" }
        }
        if (tab == "preps" && onPickPrep != null) LazyColumn(Modifier.height(460.dp).padding(top = 12.dp)) {
            items(preps.orEmpty(), key = { it.id }) { p ->
                Text("🫙  ${p.title}", fontWeight = FontWeight.SemiBold, modifier = Modifier.fillMaxWidth().clickable { onPickPrep(p.id) }.padding(horizontal = 20.dp, vertical = 14.dp))
            }
            if (preps?.isEmpty() == true) item {
                Text("No prepped ingredients yet. Open a recipe like cooked rice and switch on “Prepped ingredient”.", color = C.muted, modifier = Modifier.padding(20.dp))
            }
            if (isPrep) item {
                Text("Not a prep: count it as a food", color = C.muted, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.fillMaxWidth().clickable { onPickPrep(null) }.padding(horizontal = 20.dp, vertical = 14.dp))
            }
            item { Spacer(Modifier.height(32.dp)) }
        } else {
        SearchPill(q, { q = it }, Modifier.padding(20.dp), placeholder = "Search foods")
        LazyColumn(Modifier.height(460.dp)) {
            items(foods.orEmpty(), key = { it.id }) { f ->
                Row(Modifier.fillMaxWidth().clickable { onPick(f) }.padding(horizontal = 20.dp, vertical = 12.dp)) {
                    Text(f.name + if (f.edited || f.own) " · yours" else "", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text("${f.kcal.roundToInt()} kcal/100 g", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp))
                }
            }
            if (foods?.isEmpty() == true && q.isNotBlank()) item {
                Text("No match. Try fewer words, or add it as your own food under Profile → Ingredients.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp))
            }
            item { Spacer(Modifier.height(32.dp)) }
        }
        }
    }
}

/** Prepped ingredient: switch it on (compact) or, once on, what it weighs when done and what uses it. */
@Composable
private fun PrepCard(r: RecipeDetail, onToggle: () -> Unit, onWeigh: () -> Unit, openRecipe: (Int) -> Unit) {
    if (!r.canEdit && !r.isPrep) return
    if (!r.isPrep) {
        Row(Modifier.padding(top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(C.surface).pressable(onToggle, 0.98f).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("🫙", fontSize = 22.sp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("Use as a prepped ingredient", fontWeight = FontWeight.SemiBold)
                Text("Cooked rice, pickles, a sauce: other recipes use it by weight, and you track it in the fridge.", style = MaterialTheme.typography.bodySmall, color = C.muted)
            }
            androidx.compose.material3.Switch(checked = false, onCheckedChange = { onToggle() })
        }
        return
    }
    Surface(color = C.goSoft, contentColor = C.ink, shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth().padding(top = 14.dp)) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("🫙 Prepped ingredient", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                if (r.canEdit) androidx.compose.material3.Switch(checked = true, onCheckedChange = { onToggle() },
                    colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = C.go, checkedThumbColor = C.onGo))
            }
            Text("Other recipes can use this by weight (write e.g. “150 g ${r.title.lowercase()}”). What you make goes in the fridge, and meals that use it take from there.",
                style = MaterialTheme.typography.bodySmall, color = C.muted, modifier = Modifier.padding(top = 4.dp))
            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Weighs when done", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text("${(r.nutrition.yieldGrams ?: 0.0).roundToInt()} g" + if (r.yieldGrams == null) " (auto)" else "", fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(C.surface).then(if (r.canEdit) Modifier.clickable(onClick = onWeigh) else Modifier)
                        .padding(horizontal = 12.dp, vertical = 6.dp))
            }
            if (r.usedIn.isNotEmpty()) {
                Text("USED IN", style = MaterialTheme.typography.labelMedium, color = C.muted, letterSpacing = 0.6.sp, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    r.usedIn.forEach { u -> Chip(u.title, false) { openRecipe(u.id) } }
                }
            }
        }
    }
}

/** A weight in grams, or empty for "work it out". */
@Composable
fun WeightDialog(title: String, note: String, initial: Double?, onDismiss: () -> Unit, onSave: (Double?) -> Unit) {
    var text by remember { mutableStateOf(initial?.let { num(it) } ?: "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(note, style = MaterialTheme.typography.bodySmall, color = C.muted)
                OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, suffix = { Text("g") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val v = text.trim().replace(',', '.')
                if (v.isEmpty()) onSave(null) else v.toDoubleOrNull()?.takeIf { it > 0 }?.let(onSave)
            }) { Text("Save", color = C.goText) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Plan a prep session: make some (by weight); it goes in the fridge for the meals that use it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MakePrepSheet(r: RecipeDetail, onDismiss: () -> Unit, done: (String, Boolean) -> Unit) {
    val app = app()
    val scope = rememberCoroutineScope()
    val tick = rememberTick()
    val full = (r.nutrition.yieldGrams ?: 0.0).roundToInt()
    var day by remember { mutableStateOf<String?>(today()) }
    var grams by remember { mutableStateOf(if (full > 0) full.toString() else "") }
    var busy by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = C.bg) {
        Column(Modifier.padding(bottom = 24.dp)) {
            Text("Make it", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 20.dp))
            Text("It goes in the fridge; meals that use it take what they need, oldest first. The grocery list buys for it.",
                color = C.muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            Text("When", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 8.dp))
            DayChips(day, { tick(); day = it }, wrap = true, days = 10)
            Row(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = grams, onValueChange = { grams = it.filter { c -> c.isDigit() || c == '.' } }, label = { Text("How much") },
                    singleLine = true, suffix = { Text("g") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                if (full > 0 && grams != full.toString()) TextButton(onClick = { grams = full.toString() }) { Text("Whole ($full g)", color = C.goText) }
            }
            Button(
                enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = C.ink),
                modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(56.dp),
                onClick = {
                    busy = true
                    scope.launch {
                        try {
                            app.store.addEntry(buildJsonObject {
                                put("day", day?.let { JsonPrimitive(it) } ?: JsonNull)
                                put("recipe_id", r.id)
                                grams.toDoubleOrNull()?.takeIf { it > 0 }?.let { put("made_grams", it) }
                            })
                            app.store.refreshPlans()
                            done("Planned: making ${r.title.lowercase()} ${if (day == null) "(queue)" else dayChipLabel(day).lowercase()}", true)
                        } catch (e: Exception) { done(e.friendly(), false) } finally { busy = false }
                    }
                },
            ) {
                val label = dayChipLabel(day)
                Text(if (day == null) "Add to queue" else if (label == "Today" || label == "Tomorrow") "Make ${label.lowercase()}" else "Make on $label",
                    fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
