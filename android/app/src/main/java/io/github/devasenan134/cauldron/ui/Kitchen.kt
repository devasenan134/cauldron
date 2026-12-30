package io.github.devasenan134.cauldron.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil3.compose.AsyncImage
import io.github.devasenan134.cauldron.data.CookIdea
import io.github.devasenan134.cauldron.data.KitchenReminders
import kotlinx.coroutines.launch

// What the Fridge and Grocery pages share, as on the website.

/** "Milk 1 L" -> name and amount: a trailing number (and unit) is the amount. */
fun splitAmount(line: String): Pair<String, String> =
    Regex("""^(.*?)\s+(\d[\d.,/]*\s*\p{L}{0,6})$""").find(line.trim())?.let { it.groupValues[1] to it.groupValues[2] } ?: (line.trim() to "")

/** Fridge | Grocery: two lists that feed each other, one tap apart. */
@Composable
fun KitchenTabs(grocery: Boolean, onSelect: (grocery: Boolean) -> Unit) {
    val toBuy = app().grocery.items.collectAsState().value.count { !it.checked }
    Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(50)).background(C.surface)
        .border(1.dp, C.line, RoundedCornerShape(50)).padding(4.dp)) {
        listOf(false to "Fridge", true to if (toBuy > 0) "Grocery  $toBuy" else "Grocery").forEach { (value, label) ->
            val on = value == grocery
            Box(
                Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(50)).background(if (on) C.ink else Color.Transparent)
                    .pressable({ if (!on) onSelect(value) }, 0.97f).semantics { role = Role.Tab; selected = on },
                contentAlignment = Alignment.Center,
            ) { Text(label, color = if (on) C.bg else C.muted, fontWeight = FontWeight.SemiBold) }
        }
    }
}

private const val FEW_NEEDS = 4

/** What to buy for the meals planned in the next three days, after what's in the fridge and the cart. */
@Composable
fun ShoppingAlertCard(modifier: Modifier = Modifier) {
    val app = app()
    val scope = rememberCoroutineScope()
    val alerts = app.kitchen.alerts.collectAsState().value ?: return
    if (alerts.total == 0) return
    var all by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val fold = alerts.total > FEW_NEEDS + 1 && !all
    val needs = if (fold) alerts.needs.take(FEW_NEEDS) else alerts.needs
    val low = if (fold) alerts.low.take(FEW_NEEDS - needs.size) else alerts.low
    Surface(color = C.pinkBg, shape = RoundedCornerShape(24.dp), modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp)) {
            Text("🛎️ ${alerts.title}", style = MaterialTheme.typography.titleLarge)
            Text("${alerts.body} ${alertStatus(alerts.waiting, alerts.total)}", color = C.muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
            if (alerts.waiting > 0) Button(
                enabled = !busy,
                onClick = {
                    busy = true; error = null
                    scope.launch { try { app.kitchen.addNeeded() } catch (e: Exception) { error = e.friendly() } finally { busy = false } }
                },
                colors = ButtonDefaults.buttonColors(containerColor = C.ink, contentColor = C.bg), modifier = Modifier.padding(top = 10.dp),
            ) { Text(if (alerts.waiting == 1) "Add it to grocery" else "Add all ${alerts.waiting} to grocery", fontWeight = FontWeight.Bold) }
            error?.let { Text(it, color = C.danger, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp)) }
            Column(Modifier.padding(top = 8.dp)) {
                needs.forEach { n ->
                    NeedRow(n.name, n.meals.joinToString(" · "), n.amount,
                        listOfNotNull(n.inFridge.takeIf { it.isNotEmpty() }?.let { "$it in the fridge" }, if (n.onList) "on the list" else null).joinToString(" · "))
                }
                low.forEach { NeedRow(it, "", "running low", "") }
            }
            if (!fold && alerts.cupboard.isNotEmpty()) Text("Check the cupboard for ${alerts.cupboard.joinToString(", ")}.", color = C.muted,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
            if (alerts.total > FEW_NEEDS + 1) Text(if (fold) "Show all ${alerts.total}" else "Show fewer", color = C.goText, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.pressable({ all = !all }).padding(top = 10.dp, bottom = 2.dp))
        }
    }
}

private fun alertStatus(waiting: Int, total: Int) = when (waiting) {
    0 -> "All on your grocery list."
    total -> "Not on your grocery list yet."
    else -> "$waiting not on your grocery list yet."
}

@Composable
private fun NeedRow(name: String, meals: String, amount: String, note: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (meals.isNotEmpty()) Text(meals, color = C.muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(amount, textAlign = TextAlign.End)
            if (note.isNotEmpty()) Text(note, color = C.muted, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End)
        }
    }
}

/** The same alert in one row, for Home. */
@Composable
fun ShoppingAlertRow(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val alerts = app().kitchen.alerts.collectAsState().value ?: return
    if (alerts.total == 0) return
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(C.pinkBg).pressable(onClick, 0.98f).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.NotificationsActive, null, tint = C.pinkFg, modifier = Modifier.size(26.dp))
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(alerts.title, style = MaterialTheme.typography.titleMedium)
            Text("${alerts.body} ${alertStatus(alerts.waiting, alerts.total)}", color = C.muted, style = MaterialTheme.typography.bodySmall)
        }
        Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = C.ink)
    }
}

private const val FEW_IDEAS = 5

/** Recipes to make with what's in the fridge: the ones with everything in first. */
@Composable
fun CookIdeas(openRecipe: (Int) -> Unit, modifier: Modifier = Modifier) {
    val ideas by app().kitchen.ideas.collectAsState()
    if (ideas.isEmpty()) return
    var all by rememberSaveable { mutableStateOf(false) }
    val ready = ideas.count { it.ready }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column {
            SectionLabel("What you can cook") {
                if (ideas.size > FEW_IDEAS) TextButton(onClick = { all = !all }) { Text(if (all) "Show fewer" else "Show all ${ideas.size}", color = C.goText, fontWeight = FontWeight.SemiBold) }
            }
            Text((if (ready > 0) "You have everything for ${plural(ready.toDouble(), "recipe")}. " else "") +
                "For the servings each recipe is written for. Salt, pepper, oil, sugar and water aren't counted, and spices are listed to check.",
                color = C.muted, style = MaterialTheme.typography.bodySmall)
        }
        (if (all) ideas else ideas.take(FEW_IDEAS)).forEach { IdeaCard(it) { openRecipe(it.id) } }
    }
}

@Composable
private fun IdeaCard(idea: CookIdea, open: () -> Unit) {
    val app = app()
    val scope = rememberCoroutineScope()
    var added by remember(idea.id) { mutableStateOf(false) }
    Surface(color = C.surface, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(Modifier.fillMaxWidth().pressable(open, 0.98f), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(C.surfaceAlt), contentAlignment = Alignment.Center) {
                    if (idea.imageUrl == null) Text("🍲", fontSize = 22.sp)
                    else AsyncImage(thumb(idea.imageUrl, 160), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(idea.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text((if (idea.ready) "You have everything" else if (idea.missing.isEmpty()) "Not enough of everything" else "${idea.have.size} of ${idea.have.size + idea.missing.size} ingredients") +
                        (idea.totalMinutes?.takeIf { it > 0 }?.let { " · $it min" } ?: ""),
                        color = if (idea.ready) C.goText else C.muted, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (idea.useSoon.isNotEmpty()) Text("Uses up ${idea.useSoon.joinToString(", ")}", color = C.pinkFg, fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            if (idea.cupboard.isNotEmpty()) Text("Check the cupboard for ${idea.cupboard.joinToString(", ")}", color = C.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
            if (!idea.ready) Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(listOfNotNull(
                    idea.missing.takeIf { it.isNotEmpty() }?.let { "Missing ${it.joinToString(", ")}." },
                    idea.short.takeIf { it.isNotEmpty() }?.let { l -> "Not enough ${l.joinToString(", ") { "${it.name} (${it.have} of ${it.need})" }}." },
                ).joinToString(" "), color = C.muted, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f).padding(end = 10.dp))
                OutlinedButton(enabled = !added, onClick = { added = true; scope.launch { app.kitchen.toGrocery(idea) } }) {
                    Text(if (added) "Added" else "Add missing", color = if (added) C.muted else C.ink)
                }
            }
        }
    }
}

/** Turns kitchen notifications on (asking Android for permission first) or off. */
@Composable
fun ReminderToggle(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var on by remember { mutableStateOf(KitchenReminders.enabled(context)) }
    var refused by remember { mutableStateOf(false) }
    fun set(value: Boolean) { KitchenReminders.setEnabled(context, value); on = value }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> refused = !granted; if (granted) set(true) }
    Column(modifier) {
        OutlinedButton(onClick = {
            if (on) set(false)
            else if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            else set(true)
        }) { Text(if (on) "Turn off notifications" else "Notify me about shopping and expiry", color = C.ink) }
        if (refused) Text("Android is blocking notifications for Cauldron. Allow them in the phone's settings.", color = C.danger, style = MaterialTheme.typography.bodySmall)
    }
}
