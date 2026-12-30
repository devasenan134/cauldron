package io.github.devasenan134.cauldron.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.outlined.ShoppingBasket
import androidx.compose.material.icons.Icons
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.devasenan134.cauldron.data.MEALS
import io.github.devasenan134.cauldron.data.MEAL_EMOJI
import io.github.devasenan134.cauldron.data.MEAL_LABEL
import io.github.devasenan134.cauldron.data.PlanEntry
import io.github.devasenan134.cauldron.data.Session
import java.time.LocalTime
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun HomeScreen(openRecipe: (Int) -> Unit, openTab: (String) -> Unit, openGrocery: () -> Unit) {
    val app = app()
    val store = app.store
    val week = weekStart(today())
    val plan = store.plans.collectAsState().value[week]
    val batches by store.batches.collectAsState()
    val grocery by app.grocery.items.collectAsState()
    val goal = (app.session.state.collectAsState().value as? Session.State.SignedIn)?.me?.kcalGoal ?: 2200
    val me = (app.session.state.collectAsState().value as? Session.State.SignedIn)?.me
    var editingGoal by remember { mutableStateOf(false) }
    val log = rememberMealLog()

    LaunchedEffect(LocalRefresh.current) {
        runCatching { store.loadPlan(week) }
        runCatching { store.loadBatches() }
    }
    // Tomorrow may be next week.
    val tomorrow = addDays(today(), 1)
    val nextWeek = weekStart(tomorrow)
    val nextPlan = store.plans.collectAsState().value[nextWeek]
    LaunchedEffect(nextWeek) { if (nextWeek != week) runCatching { store.loadPlan(nextWeek) } }

    val todayAll = plan?.days?.get(today()).orEmpty()
    val todays = todayAll.filter { !it.isNote }
    val tomorrows = (if (nextWeek == week) plan else nextPlan)?.days?.get(tomorrow).orEmpty().filter { !it.isNote }
    // Calories count what you've logged; the rest of today's plan shows as still to come.
    val eaten = todayAll.sumOf { it.eatenKcal ?: 0.0 }
    val planned = todays.filter { it.status == null }.sumOf { it.kcal ?: 0.0 }
    val upNext = todays.filter { it.status == null && !it.isPrep }
    val oldBatches = batches.orEmpty().filter { b -> b.day != null && b.day <= today() }
    val firstName = me?.name?.substringBefore(' ')?.ifBlank { null }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = screenPadding(horizontal = 0.dp)) {
        item { ScreenHeader(greeting() + (firstName?.let { ", $it" } ?: ""), subtitle = "${weekdayLong(today())}, ${monthDay(today())}") }

        item {
            Box(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                when {
                    plan == null -> Shimmer(Modifier.fillMaxWidth().height(260.dp), RoundedCornerShape(28.dp))
                    upNext.isNotEmpty() -> Hero(upNext.first(), MEAL_LABEL[upNext.first().meal]?.uppercase() ?: "TODAY", more = upNext.size - 1) { upNext.first().recipeId?.let(openRecipe) }
                    tomorrows.isNotEmpty() -> Hero(tomorrows.first(), "TOMORROW", more = tomorrows.size - 1) { tomorrows.first().recipeId?.let(openRecipe) }
                    else -> EmptyHero { openTab("recipes") }
                }
            }
        }

        item { CaloriesCard(eaten, planned, goal, Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) { editingGoal = true } }
        item { ShoppingAlertRow(openGrocery, Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
        item {
            // The grocery list lives here now (Profile took its tab).
            val toBuy = grocery.count { !it.checked }
            Row(
                Modifier.padding(horizontal = 20.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(C.ink)
                    .pressable(openGrocery, 0.98f).padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.ShoppingBasket, null, tint = C.bg, modifier = Modifier.size(26.dp))
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text("Grocery list", color = C.bg, style = MaterialTheme.typography.titleMedium)
                    Text(if (grocery.isEmpty()) "Empty: build it from your plan" else if (toBuy == 0) "All bought" else "${plural(toBuy.toDouble(), "item")} to buy",
                        color = C.bg.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
                }
                Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = C.bg)
            }
        }

        if (plan != null) item {
            Column(Modifier.padding(horizontal = 20.dp)) {
                SectionLabel("Log today") { TextButton(onClick = { openTab("plan") }) { Text("Plan", color = C.goText) } }
                MEALS.forEach { m -> LogPanel(m, todayAll.filter { it.meal == m && !it.isPrep }, log, openRecipe) }
            }
        }

        if (oldBatches.isNotEmpty()) item {
            Column(Modifier.padding(horizontal = 20.dp)) {
                SectionLabel("In the fridge") { TextButton(onClick = { openTab("fridge") }) { Text("See all", color = C.goText) } }
                oldBatches.take(3).forEach { b -> FridgeAlert(b) { openTab("fridge") } }
            }
        }

        item {
            Row(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val fridge = batches.orEmpty().filter { b -> b.day != null && b.day <= today() }.sumOf { it.portionsLeft ?: 0.0 }
                Tile("🥡", plural(fridge, "portion"), "in the fridge", Modifier.weight(1f)) { openTab("fridge") }
                val weekKcal = plan?.days?.values?.flatten()?.sumOf { it.kcal ?: 0.0 } ?: 0.0
                val meals = plan?.days?.values?.sumOf { it.size } ?: 0
                Tile("📅", "$meals meals", "${"%,d".format(weekKcal.roundToInt())} kcal this week", Modifier.weight(1f)) { openTab("plan") }
            }
        }

        if (tomorrows.isNotEmpty()) item {
            Column(Modifier.padding(horizontal = 20.dp)) {
                SectionLabel("Tomorrow")
                Surface(color = C.surface, shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(vertical = 6.dp)) { tomorrows.forEach { MealRow(it) { it.recipeId?.let(openRecipe) } } }
                }
            }
        }
    }

    log.Dialogs()
    if (editingGoal) GoalDialog(goal, onDismiss = { editingGoal = false }) { kcal -> editingGoal = false; app.scope.launch { runCatching { app.setKcalGoal(kcal) } } }
}

private fun greeting(): String = when (LocalTime.now().hour) {
    in 5..11 -> "Good morning"
    in 12..16 -> "Good afternoon"
    else -> "Good evening"
}

@Composable
private fun Hero(e: PlanEntry, label: String, more: Int, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(280.dp).clip(RoundedCornerShape(28.dp)).background(C.surfaceAlt).pressable(onClick, 0.98f)) {
        AsyncImage(thumb(e.imageUrl, 900, 700), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.85f))))
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill(label, color = Color.White, background = Color.Black.copy(alpha = 0.55f))
            if (e.isLeftover) Pill("LEFTOVERS", color = Color.Black, background = Color.White)
            if (e.isBatch) Pill("BATCH · ${num(e.cookPortions ?: 0.0)}", color = Color.Black, background = Color.White)
        }
        Column(Modifier.align(Alignment.BottomStart).padding(20.dp)) {
            Text(e.title, color = Color.White, style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                e.kcal?.let { Text(kcal(it), color = Color.White.copy(alpha = 0.9f), fontWeight = FontWeight.SemiBold) }
                if (e.servings != 1.0) Text("  ·  ${plural(e.servings, "serving")}", color = Color.White.copy(alpha = 0.8f))
                if (more > 0) Text("  ·  +$more more", color = Color.White.copy(alpha = 0.8f))
            }
        }
    }
}

@Composable
private fun EmptyHero(onFind: () -> Unit) {
    Surface(color = C.ink, shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(24.dp)) {
            Text("🍲", fontSize = 40.sp)
            Text("Nothing planned today", color = C.bg, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 8.dp))
            Text("Pick something tasty and put it on the plan.", color = C.bg.copy(alpha = 0.7f), modifier = Modifier.padding(top = 4.dp))
            Button(onClick = onFind, colors = ButtonDefaults.buttonColors(containerColor = C.go, contentColor = C.onGo), modifier = Modifier.padding(top = 16.dp)) {
                Text("Find a recipe", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun CaloriesCard(eaten: Double, planned: Double, goal: Int, modifier: Modifier, onEditGoal: () -> Unit) {
    val shown by animateIntAsState(eaten.roundToInt(), tween(700), label = "kcal")
    val fraction by animateFloatAsState((eaten / goal).toFloat().coerceIn(0f, 1f), tween(900), label = "bar")
    val over = eaten > goal
    Surface(color = C.surface, shape = RoundedCornerShape(24.dp), modifier = modifier.fillMaxWidth().pressable(onEditGoal, 0.98f)) {
        Column(Modifier.padding(20.dp)) {
            Text("Today's calories", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Row(verticalAlignment = Alignment.Bottom) {
                Text("%,d".format(shown), style = MaterialTheme.typography.displaySmall, color = if (over) C.danger else C.ink)
                Text("  / ${"%,d".format(goal)} kcal", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 6.dp))
            }
            val soon by animateFloatAsState(((eaten + planned) / goal).toFloat().coerceIn(0f, 1f), tween(900), label = "planned")
            Box(Modifier.padding(top = 12.dp).fillMaxWidth().height(12.dp).clip(RoundedCornerShape(50)).background(C.line)) {
                // Still to come: the meals planned today that you haven't logged yet.
                if (!over && planned > 0) Box(Modifier.fillMaxHeight().fillMaxWidth(soon).clip(RoundedCornerShape(50)).background(C.go.copy(alpha = 0.3f)))
                Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).clip(RoundedCornerShape(50))
                    .background(if (over) C.danger else C.go))
            }
            val left = goal - eaten
            Text(
                (if (left >= 0) "${"%,d".format(left.roundToInt())} kcal left" else "${"%,d".format((-left).roundToInt())} kcal over your goal") +
                    (if (planned > 0) " · ${"%,d".format(planned.roundToInt())} still planned" else ""),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/** One meal of today: what's planned, with buttons to log it (or log eating out when nothing is). */
@Composable
private fun LogPanel(meal: String, entries: List<PlanEntry>, log: MealLog, openRecipe: (Int) -> Unit) {
    Surface(color = C.surface, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        Column(Modifier.padding(vertical = 8.dp)) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${MEAL_EMOJI[meal]} ${MEAL_LABEL[meal]?.uppercase()}", color = C.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp, modifier = Modifier.weight(1f))
                val logged = entries.sumOf { it.eatenKcal ?: 0.0 }
                if (logged > 0) Text("${logged.roundToInt()} kcal logged", color = C.goText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            entries.forEach { e ->
                val out = e.isOut
                Column(Modifier.fillMaxWidth().then(if (out) Modifier.background(C.danger.copy(alpha = 0.08f)) else Modifier)
                    .pressable({ e.recipeId?.let(openRecipe) }, 0.98f).padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (e.imageUrl != null) AsyncImage(thumb(e.imageUrl, 120), null, contentScale = ContentScale.Crop,
                            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)))
                        else Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(C.surfaceAlt), contentAlignment = Alignment.Center) {
                            Text(if (out) "🍽" else "📝", fontSize = 20.sp)
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(e.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (out && e.isNote) C.danger else C.ink)
                            Text(
                                when {
                                    out -> if (e.isNote) "Logged" else "Went to the fridge"
                                    e.isLeftover -> "Leftovers"
                                    else -> plural(e.servings, "serving")
                                } + (if (!out) e.kcal?.let { " · ${it.roundToInt()} kcal" } ?: "" else ""),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    LogButtons(e, log, Modifier.padding(top = 8.dp, start = 60.dp))
                }
            }
            if (entries.isEmpty()) Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Nothing planned", color = C.faint, modifier = Modifier.weight(1f))
                LogPill("Ate out", C.danger, Color.Transparent, border = true) { log.outEmpty(today(), meal) }
            }
        }
    }
}

/** A meal's photo, or a pot where it has none. */
@Composable
private fun MealPhoto(url: String?) =
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(C.surfaceAlt), contentAlignment = Alignment.Center) {
        if (url == null) Text("🍲", fontSize = 20.sp)
        else AsyncImage(thumb(url, 120), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }

@Composable
private fun MealRow(e: PlanEntry, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().pressable(onClick, 0.98f).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        MealPhoto(e.imageUrl)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(e.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(when { e.isLeftover -> "Leftovers"; e.isBatch -> "Batch · cook ${num(e.cookPortions ?: 0.0)}"; else -> plural(e.servings, "serving") },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        e.kcal?.let { Text("${it.roundToInt()}", fontFamily = Display, fontWeight = FontWeight.Bold, color = C.goText) }
    }
}

@Composable
private fun FridgeAlert(b: PlanEntry, onClick: () -> Unit) {
    val age = daysAgo(b.day!!)
    val soon = age >= 3
    Surface(color = if (soon) C.pinkBg else C.surface, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).pressable(onClick, 0.98f)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            MealPhoto(b.imageUrl)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(b.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (soon) "Cooked $age days ago · eat soon" else if (age == 0L) "Cooked today" else "Cooked ${plural(age.toDouble(), "day")} ago",
                    style = MaterialTheme.typography.bodySmall, color = if (soon) C.pinkFg else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (soon) FontWeight.SemiBold else FontWeight.Normal)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(num(b.portionsLeft ?: 0.0), style = MaterialTheme.typography.headlineSmall, color = C.ink)
                Text("left", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Tile(emoji: String, title: String, sub: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(color = C.surface, shape = RoundedCornerShape(22.dp), modifier = modifier.pressable(onClick)) {
        Column(Modifier.padding(16.dp)) {
            Text(emoji, fontSize = 26.sp)
            Spacer(Modifier.height(8.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun GoalDialog(goal: Int, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    var text by remember { mutableStateOf(goal.toString()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Daily calorie goal") },
        text = {
            OutlinedTextField(text, { text = it.filter(Char::isDigit).take(5) }, singleLine = true, suffix = { Text("kcal") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        },
        confirmButton = { TextButton(onClick = { text.toIntOrNull()?.takeIf { it in 500..10000 }?.let(onSave) }) { Text("Save", color = C.goText) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
